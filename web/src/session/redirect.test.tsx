// @vitest-environment jsdom
import { act, cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it } from 'vitest';
import { forgetInviteToken } from '../groups/inviteToken';
import { backend, renderApp, tokens, type BackendOptions } from '../test/backend';
import '../test/dom';
import { SignInError, type GoogleAccount } from './googleSignIn';
import { MAX_AGE_MS, resetSignInReturn } from './signInReturn';

/*
 * Signing in by leaving the page for Google and coming back (user decision 2026-12-02): the press only leaves (the way back
 * kept in this tab's sessionStorage); the next page load reads Google's answer once and makes the session once. A new page
 * load is a new render after the old one is gone, with memory (the invite token) lost and the module's “taken” reset.
 */
const KEY = 'larmu:signInReturn';
const TOKEN = 'tok_ABCDEFGHIJKLMNOPQRSTUV';
const ACCOUNT: GoogleAccount = { idToken: 'id-token', displayName: '김지민' };

function google(o: { back?: () => Promise<GoogleAccount | null>; can?: boolean; leave?: () => Promise<void> } = {}) {
  const source = Object.assign(tokens(), {
    left: 0,
    read: 0,
    canRedirect: () => o.can ?? true,
    async redirect() { source.left++; await (o.leave?.() ?? Promise.resolve()); },
    async redirectResult() { source.read++; return o.back ? o.back() : ACCOUNT; },
  });
  return source;
}

/** A page load at [path] (a fresh module state for the way back; memory as a new page has it). */
function load(path: string, o: Partial<BackendOptions> & { source?: ReturnType<typeof google>; strict?: boolean } = {}) {
  cleanup();
  resetSignInReturn();
  window.history.replaceState(null, '', path);
  const b = backend({ signedIn: false, ...o });
  const source = o.source ?? google();
  renderApp({ fetcher: b.fetcher, tokenSource: source, strict: o.strict });
  return { b, source };
}
const sessions = (b: ReturnType<typeof backend>) => b.seen.filter((r) => r.path === '/sessions/web');
const kept = () => JSON.parse(sessionStorage.getItem(KEY) ?? 'null') as { path: string; invite: string | null; at: number } | null;
const press = async () => {
  const button = await screen.findByRole('button', { name: 'Google로 계속하기' });
  await act(async () => { fireEvent.click(button); });
};
/** What a press leaves behind, as the way back finds it. */
const leftFrom = (path: string, invite: string | null = null, at = Date.now()) => sessionStorage.setItem(KEY, JSON.stringify({ path, invite, at }));

beforeEach(() => {
  sessionStorage.clear();
  forgetInviteToken();
});

describe('sign-in by leaving for Google', () => {
  it('a press leaves (nothing sent yet), the button rests and says so, the address is kept for the way back', async () => {
    const { b, source } = load('/login');
    await press();
    expect(source.left).toBe(1);
    expect(source.calls).toBe(0); // no popup
    const button = screen.getByRole('button', { name: '로그인하는 중…' });
    expect(button.hasAttribute('disabled')).toBe(true);
    expect(kept()).toMatchObject({ path: '/login', invite: null });
    expect(sessions(b)).toEqual([]);
  });

  it('back from Google: “로그인하는 중…” until the session is made, one POST /sessions/web, signed in, nothing left kept', async () => {
    leftFrom('/schedules');
    let answer!: (a: GoogleAccount) => void;
    const source = google({ back: () => new Promise((r) => { answer = r; }) });
    const { b } = load('/schedules', { source });
    expect(await screen.findByText('로그인하는 중…')).toBeTruthy();
    expect(screen.queryByText('로그인 상태를 확인하는 중…')).toBeNull();
    expect(sessionStorage.getItem(KEY)).toBeNull(); // taken at once
    await waitFor(() => expect(source.read).toBe(1));
    expect(screen.getByText('로그인하는 중…')).toBeTruthy();
    await act(async () => { answer(ACCOUNT); });
    await screen.findByRole('navigation', { name: '관리 메뉴' });
    expect(sessions(b)).toHaveLength(1);
    expect(sessions(b)[0].body).toMatchObject({ idToken: 'id-token' });
    expect(source.read).toBe(1);
    expect(window.location.pathname).toBe('/schedules');
  });

  it('back, the first frame while the cookie is still asked about: “로그인하는 중…”, never “checking” (Gemini review)', async () => {
    leftFrom('/schedules');
    let answer!: () => void;
    const gate = new Promise<void>((r) => { answer = r; });
    cleanup();
    resetSignInReturn();
    window.history.replaceState(null, '', '/schedules');
    const b = backend({ signedIn: false });
    const slow = (async (input: RequestInfo | URL, init?: RequestInit) => {
      if (String(input).includes('/sessions/csrf')) await gate;
      return b.fetcher(input, init);
    }) as typeof fetch;
    renderApp({ fetcher: slow, tokenSource: google() });
    expect(screen.getByText('로그인하는 중…')).toBeTruthy();
    expect(screen.queryByText('로그인 상태를 확인하는 중…')).toBeNull();
    await act(async () => { answer(); });
    await screen.findByRole('navigation', { name: '관리 메뉴' });
    expect(sessions(b)).toHaveLength(1);
  });

  it('another tab signs in while the page comes back: that session, no second one (it would sign the other out)', async () => {
    leftFrom('/schedules');
    let answer!: (a: GoogleAccount) => void;
    const source = google({ back: () => new Promise((r) => { answer = r; }) });
    const { b } = load('/schedules', { source });
    await screen.findByText('로그인하는 중…');
    await waitFor(() => expect(source.read).toBe(1));
    b.state.signedIn = true; // the other tab's session: this browser's cookie now
    localStorage.setItem('larmu.session', 'in'); // and its hint (sessionHint.ts), written as it signed in
    await act(async () => { answer(ACCOUNT); });
    await screen.findByRole('navigation', { name: '관리 메뉴' });
    expect(sessions(b)).toEqual([]);
  });

  it('back somewhere else than it left from: the address is put right', async () => {
    leftFrom('/groups');
    load('/schedules');
    await screen.findByRole('navigation', { name: '관리 메뉴' });
    expect(window.location.pathname).toBe('/groups');
  });

  it('a way back to another site is not one: the sign-in page as usual, nothing read or sent', async () => {
    leftFrom('/\\evil.example');
    const { b, source } = load('/login');
    expect(await screen.findByRole('button', { name: 'Google로 계속하기' })).toBeTruthy();
    expect(source.read).toBe(0);
    expect(sessions(b)).toEqual([]);
    expect(window.location.pathname).toBe('/login');
  });

  it('in StrictMode (development mounts every effect twice) still one read and one session request', async () => {
    leftFrom('/schedules');
    const { b, source } = load('/schedules', { strict: true });
    await screen.findByRole('navigation', { name: '관리 메뉴' });
    expect(source.read).toBe(1);
    expect(sessions(b)).toHaveLength(1);
  });

  it('a reload after coming back is not a second way back: no second session request', async () => {
    leftFrom('/schedules');
    const first = load('/schedules');
    await screen.findByRole('navigation', { name: '관리 메뉴' });
    expect(sessions(first.b)).toHaveLength(1);
    const again = load('/schedules'); // signed out on this backend: the plain sign-in page
    expect(await screen.findByRole('button', { name: 'Google로 계속하기' })).toBeTruthy();
    expect(again.source.read).toBe(0);
    expect(sessions(again.b)).toEqual([]);
  });

  it('the invite token goes along in this tab only: back on /invite, the preview gets it (never the address)', async () => {
    const { source } = load(`/invite#${TOKEN}`);
    await press();
    expect(source.left).toBe(1);
    expect(window.location.hash).toBe(''); // Firebase sends the address to its handler: no token in it
    expect(kept()).toMatchObject({ path: '/invite', invite: TOKEN });
    forgetInviteToken(); // the page is gone, and its memory
    const { b } = load('/invite');
    await screen.findByRole('button', { name: '가입하기' });
    expect(sessions(b)).toHaveLength(1);
    expect(b.seen.find((r) => r.path === '/invites/preview')!.body).toEqual({ token: TOKEN });
    expect(b.seen.some((r) => r.method === 'GET' && JSON.stringify(r).includes(TOKEN))).toBe(false);
  });

  it('back without an account (the person went back or said no): the sign-in page again, one line, nothing sent', async () => {
    leftFrom('/login');
    const { b } = load('/login', { source: google({ back: async () => null }) });
    expect(await screen.findByText('로그인을 마치지 않았어요.')).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Google로 계속하기' }).hasAttribute('disabled')).toBe(false);
    expect(sessions(b)).toEqual([]);
  });

  it('back with Firebase’s error: the sign-in page with the usual line', async () => {
    leftFrom('/login');
    load('/login', { source: google({ back: async () => { throw new SignInError('failed'); } }) });
    expect((await screen.findByRole('alert')).textContent).toBe('로그인하지 못했어요. 잠시 뒤 다시 시도하세요.');
  });

  it('back while this browser is signed in already (another tab meanwhile): nothing sent, Google’s answer dropped', async () => {
    leftFrom('/schedules');
    const { b, source } = load('/schedules', { signedIn: true });
    await screen.findByRole('navigation', { name: '관리 메뉴' });
    await waitFor(() => expect(source.read).toBe(1));
    expect(sessions(b)).toEqual([]);
  });

  it('a press when another tab has signed in meanwhile: no leaving, signed in here', async () => {
    const { b, source } = load('/login');
    await screen.findByRole('button', { name: 'Google로 계속하기' });
    b.state.signedIn = true;
    localStorage.setItem('larmu.session', 'in'); // the other tab's hint (sessionHint.ts)
    await press();
    await screen.findByRole('navigation', { name: '관리 메뉴' });
    expect(source.left).toBe(0);
    expect(kept()).toBeNull();
    expect(sessions(b)).toEqual([]);
  });

  it('a new Google account comes back to the sign-up step (the token waits in memory as before)', async () => {
    leftFrom('/login');
    const { b } = load('/login', { enrolled: false });
    expect(await screen.findByRole('heading', { name: '계정 만들기' })).toBeTruthy();
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '계정 만들기' })); });
    await screen.findByRole('navigation', { name: '관리 메뉴' });
    expect(b.seen.map((r) => r.path).filter((p) => p === '/sessions/web' || p === '/account/enroll')).toEqual(['/sessions/web', '/account/enroll', '/sessions/web']);
  });

  it('a record left long ago (a tab left at Google’s page) is not a way back', async () => {
    leftFrom('/login', null, Date.now() - MAX_AGE_MS - 1000);
    const { b, source } = load('/login');
    expect(await screen.findByRole('button', { name: 'Google로 계속하기' })).toBeTruthy();
    expect(source.read).toBe(0);
    expect(sessions(b)).toEqual([]);
  });
});

describe('where the page does not leave', () => {
  it('the auth domain is another host (or no sessionStorage): Firebase’s popup at once, in the same click', async () => {
    const { b, source } = load('/login', { source: google({ can: false }) });
    await press();
    await screen.findByRole('navigation', { name: '관리 메뉴' });
    expect(source.calls).toBe(1);
    expect(source.left).toBe(0);
    expect(kept()).toBeNull();
    expect(sessions(b)).toHaveLength(1);
  });

  it('leaving fails: the button is back, the line says why, the way back forgotten', async () => {
    load('/login', { source: google({ leave: async () => { throw new SignInError('network'); } }) });
    await press();
    expect((await screen.findByRole('alert')).textContent).toBe('로그인하려면 연결이 필요해요');
    expect(screen.getByRole('button', { name: 'Google로 계속하기' }).hasAttribute('disabled')).toBe(false);
    expect(kept()).toBeNull();
  });

  it('the back button brings this very page back from the browser’s cache: not on the way any more', async () => {
    const { source } = load('/login');
    await press();
    expect(source.left).toBe(1);
    expect(screen.getByRole('button', { name: '로그인하는 중…' })).toBeTruthy();
    await act(async () => { window.dispatchEvent(Object.assign(new Event('pageshow'), { persisted: true })); });
    expect(screen.getByRole('button', { name: 'Google로 계속하기' }).hasAttribute('disabled')).toBe(false);
    expect(screen.getByText('로그인을 마치지 않았어요.')).toBeTruthy();
    expect(kept()).toBeNull();
  });
});
