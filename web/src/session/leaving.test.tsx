// @vitest-environment jsdom
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { translate } from '../i18n/strings';
import type { ChannelLike } from '../ringing/leader';
import { backend, errorBody, leftTo, pressSignOut, renderApp, USER_ID } from '../test/backend';
import '../test/dom';
import type { SessionMessage } from './SessionProvider';

/*
 * Gemini review of web v3: a session that ends goes to the landing without showing the sign-in page on the way (its title and
 * focus included); the dialog that ends it says when this browser stopped ringing; a sign-out the server did not take leaves
 * the person signed in (the landing would send them straight back while the cookie lives).
 */
const T = (key: Parameters<typeof translate>[1]) => translate('ko', key);
const loginShown = () => screen.queryByRole('heading', { name: 'Larmu 로그인' }) !== null || document.title === 'Larmu 로그인';
const admin = () => screen.findByRole('navigation', { name: '관리 메뉴' });

function otherTab() {
  let mine: ChannelLike | null = null;
  return {
    factory: () => {
      const channel: ChannelLike = { onmessage: null, postMessage: () => {}, close() {} };
      mine = channel;
      return channel;
    },
    say: async (m: SessionMessage) => { await act(async () => { mine?.onmessage?.({ data: m } as MessageEvent); }); },
  };
}

describe('a session that ends never shows the sign-in page', () => {
  it('signing out with backup ringing on: one dialog says this browser stopped ringing; behind it an empty frame; then the landing', async () => {
    localStorage.setItem('larmu.ring.on.' + USER_ID, 'row-1');
    renderApp({ fetcher: backend().fetcher });
    await admin();
    await pressSignOut();
    const said = await screen.findByRole('alertdialog', { name: T('web.end.generic') });
    expect(said.textContent).toContain(T('web.ring.signedOutNoRing'));
    expect(said.textContent).not.toContain(T('web.end.replacedAgain')); // only when another browser's sign-in ended it
    expect(loginShown()).toBe(false);
    expect(screen.queryByRole('navigation', { name: '관리 메뉴' })).toBeNull();
    expect(leftTo).toEqual([]);
    await act(async () => { fireEvent.click(within(said).getByRole('button', { name: '확인' })); });
    await waitFor(() => expect(leftTo).toEqual(['/']));
    expect(loginShown()).toBe(false);
  });

  it('signing out without ringing: straight to the landing, the sign-in page never in between', async () => {
    renderApp({ fetcher: backend().fetcher });
    await admin();
    await pressSignOut();
    expect(loginShown()).toBe(false);
    await waitFor(() => expect(leftTo).toEqual(['/']));
    expect(loginShown()).toBe(false);
    expect(screen.queryByRole('alertdialog')).toBeNull();
  });

  it('another tab deleted the account, this browser rang: why and that it stopped ringing, over an empty frame', async () => {
    localStorage.setItem('larmu.ring.on.' + USER_ID, 'row-1');
    const tab = otherTab();
    const b = backend();
    renderApp({ fetcher: b.fetcher, sessionChannel: tab.factory });
    await admin();
    b.state.signedIn = false; // the deletion ended every session: the cookie, asked, says so too
    await tab.say({ type: 'signedOut', userId: USER_ID, notice: 'web.delDone' });
    const said = await screen.findByRole('alertdialog', { name: T('web.end.deleted') });
    expect(said.textContent).toContain(T('web.ring.signedOutNoRing'));
    expect(loginShown()).toBe(false);
  });

  it('another tab signs in again while this one is leaving: the dialog goes, the pages come back, no landing', async () => {
    localStorage.setItem('larmu.ring.on.' + USER_ID, 'row-1');
    const tab = otherTab();
    const b = backend();
    renderApp({ fetcher: b.fetcher, sessionChannel: tab.factory });
    await admin();
    b.state.signedIn = false; // ended (the cookie says so too)…
    await tab.say({ type: 'signedOut', userId: USER_ID, notice: 'web.sessionReplaced' });
    await screen.findByRole('alertdialog', { name: T('web.end.replaced') });
    b.state.signedIn = true; // …and signed in again in that tab
    await tab.say({ type: 'signedIn', userId: USER_ID });
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect(await admin()).toBeTruthy();
    await new Promise((r) => setTimeout(r, 50)); // the clean-up's own wait: it must not send this tab away now
    expect(leftTo).toEqual([]);
  });

  it('replaced by a sign-in elsewhere (the server says so): the dialog, not the sign-in page — and that signing in here again signs that browser out (FR-031)', async () => {
    localStorage.setItem('larmu.ring.on.' + USER_ID, 'row-1');
    let replaced = false;
    // Replaced: every request with this browser's cookie is told so, the cookie's own answer included.
    const b = backend({ handle: () => (replaced ? { status: 401, body: errorBody('SESSION_REVOKED', { reason: 'REPLACED_BY_NEW_WEB_SESSION' }) } : undefined) });
    renderApp({ fetcher: b.fetcher });
    await admin();
    replaced = true;
    fireEvent.click(screen.getByRole('link', { name: '그룹' }));
    const said = await screen.findByRole('alertdialog', { name: T('web.end.replaced') });
    expect(said.textContent).toContain(T('web.end.replacedAgain'));
    expect(said.textContent).toContain(T('web.ring.signedOutNoRing'));
    expect(loginShown()).toBe(false);
  });
});

describe('a sign-out the server did not take', () => {
  it('no answer or a server error: still signed in, told to try again; no landing (the cookie would bring the person back)', async () => {
    const b = backend({ handle: (s) => (s.path === '/sessions/revoke' ? { status: 500, body: errorBody('INTERNAL') } : undefined) });
    renderApp({ fetcher: b.fetcher });
    await admin();
    await pressSignOut();
    expect(await screen.findByText(T('web.signOutFailed'))).toBeTruthy();
    expect(screen.getByRole('navigation', { name: '관리 메뉴' })).toBeTruthy();
    expect(leftTo).toEqual([]);
  });

  it('401 (the session was already gone): signed out here, the landing', async () => {
    const b = backend({ handle: (s) => (s.path === '/sessions/revoke' ? { status: 401, body: errorBody('UNAUTHENTICATED') } : undefined) });
    renderApp({ fetcher: b.fetcher });
    await admin();
    await pressSignOut();
    await waitFor(() => expect(leftTo).toEqual(['/']));
    expect(screen.queryByText(T('web.signOutFailed'))).toBeNull();
  });
});
