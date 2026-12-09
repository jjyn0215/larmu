// @vitest-environment jsdom
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { NAV_WIDE, resetNavChoiceForTests } from '../layout/navLayout';
import { alarm, backend, leftTo, pressSignOut, profile, renderApp, tokens, USER_ID } from '../test/backend';
import { media } from '../test/dom';
import { installNotification, ME, testEnv } from '../test/ringing';

/*
 * web-simple (user 2026-12-01): a session that ends goes to the landing, not the sign-in page; the ways to a setting open the
 * setting itself.
 */
afterEach(() => { resetNavChoiceForTests(); delete (globalThis as { Notification?: unknown }).Notification; });
beforeEach(() => { Object.defineProperty(navigator, 'locks', { value: {}, configurable: true }); });

function open(path: string, ring = testEnv()) {
  const b = backend({ alarms: [alarm('a1111111-1111-4111-8111-111111111111', { title: '출근' })] });
  window.history.replaceState(null, '', path);
  renderApp({ fetcher: b.fetcher, tokenSource: tokens(), ringingEnv: ring.env });
  return b;
}

describe('the ways to the ringing setting open it', () => {
  it('“켜기” where ringing is off (the peek’s, which opens /devices?ring=setup): the setup’s first step already open; the address forgets how it got there', async () => {
    installNotification('default', () => 'granted');
    media.set(NAV_WIDE, true);
    open('/devices?ring=setup');
    expect(await screen.findByRole('alertdialog', { name: '보조 알람이에요' })).toBeTruthy();
    expect(window.location.pathname).toBe('/devices');
    expect(window.location.search).toBe('');
  });

  it('“고치는 법” on the band at the top (on, notifications blocked): how to allow them, at once', async () => {
    installNotification('denied', () => 'denied');
    localStorage.setItem('larmu.ring.on.' + USER_ID, ME);
    media.set(NAV_WIDE, true);
    open('/groups');
    const note = await waitFor(() => {
      const found = screen.getByRole('note', { name: '이 브라우저의 울림' });
      expect(found.dataset.state).toBe('denied');
      return found;
    });
    fireEvent.click(within(note).getByRole('button', { name: '고치는 법' }));
    expect(await screen.findByRole('alertdialog', { name: '알림이 차단돼 있어요' })).toBeTruthy();
  });
});

describe('a session that ends goes to the landing', () => {
  it('“나중에” on “sign in again”: the landing, not the sign-in page', async () => {
    media.set(NAV_WIDE, true);
    const b = backend();
    window.history.replaceState(null, '', '/groups');
    renderApp({ fetcher: b.fetcher, tokenSource: tokens() });
    await screen.findByRole('navigation', { name: '관리 메뉴' });
    b.state.signedIn = false; // the session ran out: 401 from here on, the cookie's own answer too
    fireEvent.click(screen.getByRole('link', { name: '기기' }));
    const ask = await screen.findByRole('dialog', { name: '다시 로그인해 주세요' });
    await act(async () => { fireEvent.click(within(ask).getByRole('button', { name: '나중에 할게요' })); });
    await waitFor(() => expect(leftTo).toEqual(['/']));
  });

  it('signed in, the account’s language for the session only (PRD 개정 16): this browser’s saved ja stays, and signing out goes to the ja landing', async () => {
    localStorage.setItem('larmu.lang', 'ja');
    const b = backend({ handle: (s) => (s.path === '/account/profile' ? { body: { ...profile(), uiLanguage: 'en' } } : undefined) });
    window.history.replaceState(null, '', '/groups');
    renderApp({ fetcher: b.fetcher, tokenSource: tokens(), lang: null }); // the page's own language, as in the app
    await screen.findByRole('navigation', { name: 'Admin menu' });
    expect(document.documentElement.lang).toBe('en');
    expect(localStorage.getItem('larmu.lang')).toBe('ja');
    await pressSignOut(document.body, 'Sign out');
    await waitFor(() => expect(leftTo).toEqual(['/ja/']));
    expect(localStorage.getItem('larmu.lang')).toBe('ja');
  });

  it('in English, the English landing', async () => {
    const b = backend();
    window.history.replaceState(null, '', '/groups');
    renderApp({ fetcher: b.fetcher, tokenSource: tokens(), lang: 'en' });
    await screen.findByRole('navigation', { name: /^(관리 메뉴|Admin menu)$/ });
    await pressSignOut();
    await waitFor(() => expect(leftTo).toEqual(['/en/']));
  });
});
