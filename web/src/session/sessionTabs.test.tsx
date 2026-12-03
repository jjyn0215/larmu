// @vitest-environment jsdom
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { newIdempotencyKey } from '../api';
import { heldInviteToken, holdInviteToken } from '../groups/inviteToken';
import { translate } from '../i18n/strings';
import type { ChannelLike } from '../ringing/leader';
import { emitRing, lastRingEvents } from '../ringing/ringBus';
import { backend, leftTo, OTHER_USER, pressSignOut, renderApp, tokens, USER_ID } from '../test/backend';
import '../test/dom';
import { useSession, type SessionMessage } from './SessionProvider';

const T = (key: Parameters<typeof translate>[1]) => translate('ko', key);

/**
 * This tab's channel and a way to speak as another tab of the same browser. Like a BroadcastChannel, a closed one throws on
 * `postMessage` and hears nothing more.
 */
function tabs() {
  const sent: SessionMessage[] = [];
  let mine: (ChannelLike & { closed: boolean }) | null = null;
  const factory = () => {
    const channel: ChannelLike & { closed: boolean } = {
      closed: false,
      onmessage: null,
      postMessage: (m: unknown) => {
        if (channel.closed) throw new DOMException("Failed to execute 'postMessage' on 'BroadcastChannel': Channel is closed", 'InvalidStateError');
        sent.push(m as SessionMessage);
      },
      close() { channel.closed = true; },
    };
    mine = channel;
    return channel;
  };
  const fromOther = (m: SessionMessage) => act(async () => {
    if (mine && !mine.closed) mine.onmessage?.({ data: m } as MessageEvent);
    await new Promise((r) => setTimeout(r, 0));
  });
  return { factory, sent, fromOther };
}

/** One write through the session's client (as a page would). */
function Writer({ onDone }: { onDone(ok: boolean): void }) {
  const { api, state } = useSession();
  if (state.status !== 'signedIn') return null;
  return <button type="button" onClick={async () => onDone((await api.revokeConsent('7c9e6679-7425-40de-944b-e07fc1f90ae7', { type: 'DISMISS' }, key)).ok)}>write</button>;
}
const key = newIdempotencyKey();
const participation = {
  alarmId: '7c9e6679-7425-40de-944b-e07fc1f90ae7', userId: USER_ID, optedIn: true, revision: '2', snoozeMinutes: 9, dismissScope: 'SELF_DEVICES',
  snoozeScope: 'SELF_DEVICES', allowRemoteDismiss: false, allowRemoteSnooze: false, dismissConsentEpoch: '2', snoozeConsentEpoch: '1',
};

describe('W13 the browser\'s tabs share one session', () => {
  it('signing out tells the other tabs and forgets the account here: ringing intent, per-alarm list, invite token, last ring decisions', async () => {
    localStorage.setItem('larmu.ring.on.' + USER_ID, 'row-1');
    localStorage.setItem('larmu.ring.off.' + USER_ID, JSON.stringify(['a1']));
    holdInviteToken('tok-0123456789abcdef');
    emitRing([{ occurrenceId: 'o1' } as never], true);
    const t = tabs();
    const b = backend();
    renderApp({ fetcher: b.fetcher, sessionChannel: t.factory });
    await screen.findByRole('navigation', { name: /^(관리 메뉴|Admin menu)$/ });
    await pressSignOut();
    // This browser rang: one dialog says it stopped (Gemini review), then the landing once the account is forgotten here.
    const said = await screen.findByRole('alertdialog', { name: T('web.end.generic') });
    await act(async () => { fireEvent.click(within(said).getByRole('button', { name: '확인' })); });
    await waitFor(() => expect(leftTo).toEqual(['/']));
    expect(t.sent).toEqual([{ type: 'signedOut', userId: USER_ID, notice: null }]);
    expect(localStorage.getItem('larmu.ring.on.' + USER_ID)).toBeNull();
    expect(localStorage.getItem('larmu.ring.off.' + USER_ID)).toBeNull();
    expect(heldInviteToken()).toBeNull();
    expect(lastRingEvents().ring).toEqual([]);
  });

  it('[StrictMode] the channel outlives React\'s trial unmount (development): signing out still tells the other tabs, theirs still arrive', async () => {
    const t = tabs();
    const b = backend();
    renderApp({ fetcher: b.fetcher, sessionChannel: t.factory, strict: true });
    await screen.findByRole('navigation', { name: /^(관리 메뉴|Admin menu)$/ });
    const csrf = () => b.seen.filter((r) => r.path === '/sessions/csrf').length;
    const before = csrf();
    await t.fromOther({ type: 'signedIn', userId: USER_ID }); // heard: it takes the new session's CSRF token
    expect(csrf()).toBe(before + 1);
    await pressSignOut();
    await waitFor(() => expect(leftTo).toEqual(['/']));
    expect(t.sent).toEqual([{ type: 'signedOut', userId: USER_ID, notice: null }]);
  });

  it('another tab signed out: this one says why in one dialog, then the landing (no sign-out of its own, no “sign in again”)', async () => {
    const t = tabs();
    const b = backend();
    renderApp({ fetcher: b.fetcher, sessionChannel: t.factory });
    await screen.findByRole('navigation', { name: /^(관리 메뉴|Admin menu)$/ });
    b.state.signedIn = false; // ended: the cookie, asked, says so too
    await t.fromOther({ type: 'signedOut', userId: USER_ID, notice: 'web.sessionReplaced' });
    const said = await screen.findByRole('alertdialog', { name: T('web.end.replaced') });
    expect(screen.queryByRole('navigation', { name: '관리 메뉴' })).toBeNull();
    await act(async () => { fireEvent.click(within(said).getByRole('button', { name: '확인' })); });
    await waitFor(() => expect(leftTo).toEqual(['/']));
    expect(b.seen.some((r) => r.path === '/sessions/revoke')).toBe(false);
    expect(t.sent).toEqual([]); // it does not echo
  });

  it('another tab signed in again as the same account: this tab\'s “sign in again” dialog closes; the write is not sent again — the next press goes out in the new session', async () => {
    const done: { ok?: boolean } = {};
    const t = tabs();
    // Signed out on the server, everything is 401 (the cookie too); signed in, the write is answered.
    const b = backend({ handle: (s) => (s.path.endsWith('/consents/revoke') && b.state.signedIn ? { body: participation } : undefined) });
    const writes = () => b.seen.filter((r) => r.path.endsWith('/consents/revoke'));
    renderApp({ fetcher: b.fetcher, sessionChannel: t.factory, children: <Writer onDone={(ok) => { done.ok = ok; }} /> });
    await screen.findByRole('navigation', { name: /^(관리 메뉴|Admin menu)$/ });
    b.state.signedIn = false; // the session ran out
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'write' })); });
    await screen.findByRole('dialog', { name: '다시 로그인해 주세요' });
    await waitFor(() => expect(done.ok, 'answered at once: not done').toBe(false));
    b.state.signedIn = true; // the other tab's sign-in made a new session (cookie)
    await t.fromOther({ type: 'signedIn', userId: USER_ID });
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
    expect(writes(), 'not sent again in the new session').toHaveLength(1);
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'write' })); });
    await waitFor(() => expect(done.ok).toBe(true));
    expect(writes().map((w) => w.headers['X-CSRF-Token']), 'each in its own session, with that session\'s token').toEqual(['csrf-1', 'csrf-2']);
  });

  it('another tab signed in as another account: this tab follows it (the old account\'s pages go)', async () => {
    const t = tabs();
    let who = USER_ID;
    const b = backend({ handle: (s) => (s.path === '/account/profile' && who === OTHER_USER
      ? { body: { userId: OTHER_USER, displayName: '태오', email: 't@example.com', uiLanguage: 'ko', formatLocale: 'ko-KR', displayZoneId: 'Asia/Seoul',
        hourCycle: 'H23', age16ConfirmedAt: '2026-10-01T00:00:00Z', agePolicyVersion: '1', termsVersion: '1', privacyVersion: '1', profileRevision: '1' } }
      : undefined) });
    renderApp({ fetcher: b.fetcher, sessionChannel: t.factory });
    await screen.findByText('지민');
    who = OTHER_USER;
    await t.fromOther({ type: 'signedIn', userId: OTHER_USER });
    expect(await screen.findByText('태오')).toBeTruthy();
  });

  it('signing in here tells the other tabs, and other accounts\' settings in this browser go', async () => {
    localStorage.setItem('larmu.ring.on.' + OTHER_USER, 'row-9');
    localStorage.setItem('larmu.ring.off.' + OTHER_USER, '["x"]');
    localStorage.setItem('larmu.ring.on.' + USER_ID, 'row-1');
    const t = tabs();
    const b = backend({ signedIn: false });
    renderApp({ fetcher: b.fetcher, tokenSource: tokens(), sessionChannel: t.factory });
    await screen.findByRole('heading', { level: 1, name: 'Larmu 로그인' });
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'Google로 계속하기' })); });
    await screen.findByRole('navigation', { name: '관리 메뉴' });
    expect(t.sent).toEqual([{ type: 'signedIn', userId: USER_ID }]);
    expect(localStorage.getItem('larmu.ring.on.' + OTHER_USER)).toBeNull();
    expect(localStorage.getItem('larmu.ring.off.' + OTHER_USER)).toBeNull();
    expect(localStorage.getItem('larmu.ring.on.' + USER_ID)).toBe('row-1'); // this account's own setting stays
  });

  it('“later” after the session ran out: the other tabs follow; this account\'s settings stay for the next sign-in', async () => {
    localStorage.setItem('larmu.ring.on.' + USER_ID, 'row-1');
    const t = tabs();
    const b = backend();
    renderApp({ fetcher: b.fetcher, sessionChannel: t.factory, children: <Writer onDone={() => {}} /> });
    await screen.findByRole('navigation', { name: /^(관리 메뉴|Admin menu)$/ });
    b.state.signedIn = false; // the session ran out: 401 from here on, the cookie's answer too
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'write' })); });
    const dialog = await screen.findByRole('dialog');
    await act(async () => { fireEvent.click(within(dialog).getByRole('button', { name: '나중에 할게요' })); });
    // This browser rang: the dialog says it stopped (not the sign-in page behind it).
    const said = await screen.findByRole('alertdialog', { name: T('web.end.generic') });
    expect(said.textContent).toContain(T('web.ring.signedOutNoRing'));
    expect(screen.queryByRole('heading', { name: 'Larmu 로그인' })).toBeNull();
    expect(t.sent).toEqual([{ type: 'signedOut', userId: USER_ID, notice: null }]);
    expect(localStorage.getItem('larmu.ring.on.' + USER_ID)).toBe('row-1');
  });
});

describe('W13 a plan about another account', () => {
  it('reading the profile again finds another account (signed in elsewhere in this browser): this tab switches to it', async () => {
    let who = USER_ID;
    const b = backend({ handle: (s) => (s.path === '/account/profile' && who === OTHER_USER
      ? { body: { userId: OTHER_USER, displayName: '태오', email: 't@example.com', uiLanguage: 'ko', formatLocale: 'ko-KR', displayZoneId: 'Asia/Seoul',
        hourCycle: 'H23', age16ConfirmedAt: '2026-10-01T00:00:00Z', agePolicyVersion: '1', termsVersion: '1', privacyVersion: '1', profileRevision: '1' } }
      : undefined) });
    function Reload() {
      const { reloadProfile } = useSession();
      return <button type="button" onClick={() => { void reloadProfile(); }}>reload</button>;
    }
    renderApp({ fetcher: b.fetcher, children: <Reload /> });
    await screen.findByText('지민');
    who = OTHER_USER; // RingRuntime's /ring-plan answered about OTHER_USER → onAccountMismatch → reloadProfile
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'reload' })); });
    expect(await screen.findByText('태오')).toBeTruthy();
  });
});

describe('W1·W2 review R1 — only the sign-in\'s own requests are not news of the session', () => {
  it('a request that gets 401 while the Google popup is open is looked into like any other: its own failure, one dialog, the sign-in goes on — and nothing is sent again', async () => {
    let googleDone: (() => void) | null = null;
    const done: { first?: boolean; second?: boolean } = {};
    const source = { calls: 0, prepare() {}, async googleAccount() { source.calls++; await new Promise<void>((r) => { googleDone = r; }); return { idToken: 'id-token', displayName: '지민' }; } };
    // Signed out on the server, everything is 401 (the cookie too) until the sign-in; signed in, the writes are answered.
    const b = backend({ handle: (s) => (s.path.endsWith('/consents/revoke') && b.state.signedIn ? { body: participation } : undefined) });
    function TwoWriters() {
      const { api, state } = useSession();
      if (state.status !== 'signedIn') return null;
      return (
        <>
          <button type="button" onClick={async () => { done.first = (await api.revokeConsent('7c9e6679-7425-40de-944b-e07fc1f90ae7', { type: 'DISMISS' }, key)).ok; }}>first</button>
          <button type="button" onClick={async () => { done.second = (await api.revokeConsent('7c9e6679-7425-40de-944b-e07fc1f90ae7', { type: 'SNOOZE' }, newIdempotencyKey())).ok; }}>second</button>
        </>
      );
    }
    renderApp({ fetcher: b.fetcher, tokenSource: source, children: <TwoWriters /> });
    await screen.findByRole('navigation', { name: /^(관리 메뉴|Admin menu)$/ });
    b.state.signedIn = false; // the session ran out
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'first' })); });
    const dialog = await screen.findByRole('dialog', { name: '다시 로그인해 주세요' });
    await act(async () => { fireEvent.click(within(dialog).getByRole('button', { name: 'Google로 다시 로그인' })); });
    const writes = () => b.seen.filter((r) => r.path.endsWith('/consents/revoke'));
    expect(done.first, 'not done, and nothing waits on the dialog').toBe(false);
    // The popup is open; meanwhile another request of the old session gets 401 too.
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'second' })); await new Promise((r) => setTimeout(r, 0)); });
    await waitFor(() => expect(done.second).toBe(false));
    expect(screen.getAllByRole('dialog'), 'the one dialog').toHaveLength(1);
    await act(async () => { googleDone?.(); await new Promise((r) => setTimeout(r, 0)); });
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
    expect(writes(), 'neither is sent again in the new session').toHaveLength(2);
    // Pressed again, each is done there.
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'first' })); });
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'second' })); });
    await waitFor(() => expect([done.first, done.second]).toEqual([true, true]));
    expect(writes().map((w) => w.headers['X-CSRF-Token'])).toEqual(['csrf-1', 'csrf-1', 'csrf-2', 'csrf-2']);
  });
});
