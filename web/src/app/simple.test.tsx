// @vitest-environment jsdom
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { NAV_WIDE, resetNavChoiceForTests } from '../layout/navLayout';
import { alarm, backend, errorBody, leftTo, renderApp, tokens, USER_ID } from '../test/backend';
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
  it('top bar “켜기” (off): the devices page with the setup’s first step already open; the address forgets how it got there', async () => {
    installNotification('default', () => 'granted');
    media.set(NAV_WIDE, true);
    open('/schedules');
    fireEvent.click(within(await screen.findByRole('note', { name: '이 브라우저의 울림' })).getByRole('button', { name: '켜기' }));
    expect(await screen.findByRole('alertdialog', { name: '보조 알람이에요' })).toBeTruthy();
    expect(window.location.pathname).toBe('/devices');
    expect(window.location.search).toBe('');
  });

  it('top bar “고치는 법” (on, notifications blocked): how to allow them, at once', async () => {
    installNotification('denied', () => 'denied');
    localStorage.setItem('larmu.ring.on.' + USER_ID, ME);
    media.set(NAV_WIDE, true);
    open('/groups');
    const note = await screen.findByRole('note', { name: '이 브라우저의 울림' });
    await waitFor(() => expect(note.dataset.state).toBe('denied'));
    fireEvent.click(within(note).getByRole('button', { name: '고치는 법' }));
    expect(await screen.findByRole('alertdialog', { name: '알림이 차단돼 있어요' })).toBeTruthy();
  });
});

describe('a session that ends goes to the landing', () => {
  it('“나중에” on “sign in again”: the landing, not the sign-in page', async () => {
    media.set(NAV_WIDE, true);
    let expired = false;
    const b = backend({ handle: (s) => (expired && s.path === '/devices' ? { status: 401, body: errorBody('UNAUTHENTICATED') } : undefined) });
    window.history.replaceState(null, '', '/groups');
    renderApp({ fetcher: b.fetcher, tokenSource: tokens() });
    await screen.findByRole('navigation', { name: '관리 메뉴' });
    expired = true;
    fireEvent.click(screen.getByRole('link', { name: '기기' }));
    const ask = await screen.findByRole('dialog', { name: '다시 로그인해 주세요' });
    await act(async () => { fireEvent.click(within(ask).getByRole('button', { name: '나중에 할게요' })); });
    await waitFor(() => expect(leftTo).toEqual(['/']));
  });

  it('in English, the English landing', async () => {
    const b = backend();
    window.history.replaceState(null, '', '/groups');
    renderApp({ fetcher: b.fetcher, tokenSource: tokens(), lang: 'en' });
    await screen.findByRole('navigation', { name: /^(관리 메뉴|Admin menu)$/ });
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'Sign out' })); });
    await waitFor(() => expect(leftTo).toEqual(['/en/']));
  });
});
