// @vitest-environment jsdom
import { act, cleanup, fireEvent, screen } from '@testing-library/react';
import { beforeEach, describe, expect, it } from 'vitest';
import { forgetInviteToken } from '../groups/inviteToken';
import { backend, renderApp, tokens, USER_ID, type BackendOptions } from '../test/backend';
import '../test/dom';
import { googleFedCm } from './fedcm';
import { firebaseIdTokenSource, SignInError, type GoogleAccount, type IdTokenSource } from './googleSignIn';
import { resetSignInReturn } from './signInReturn';
import { handOverSignIn, resetLandingSignIn } from './webSignIn';

/*
 * “Google로 계속하기” asks the browser's own Google account chooser first (FedCM, user decision 2026-12-09), inside the press:
 * the account picked signs in on this page (no leaving); closed (or not shown, aborted) → one line, no Google page, and the next
 * press in this tab goes to Google's page (sessionStorage: a new tab asks the chooser again; operations 2026-12-09, Chrome 158);
 * certainly broken (fedcm.ts) → Google's page at once. The button keeps its look.
 */
const ACCOUNT: GoogleAccount = { idToken: 'chooser-firebase-token', displayName: '김지민' };

function google(chooser: () => Promise<GoogleAccount>, o: { can?: boolean; redirect?: boolean } = {}) {
  const source = Object.assign(tokens(), {
    asked: 0,
    left: 0,
    canFedCm: () => o.can ?? true,
    fedCm() { source.asked++; return chooser(); },
    canRedirect: () => o.redirect ?? true,
    async redirect() { source.left++; await new Promise(() => {}); },
    async redirectResult() { return null; },
  });
  return source;
}

/** A page load; `sameTab` keeps this tab's sessionStorage (a reload), else it is a new tab's. */
function load(path: string, source: IdTokenSource, o: Partial<BackendOptions> & { sameTab?: boolean } = {}) {
  cleanup();
  if (!o.sameTab) sessionStorage.removeItem('larmu:fedcmSkip');
  resetSignInReturn();
  resetLandingSignIn();
  window.history.replaceState(null, '', path);
  const b = backend({ signedIn: false, ...o });
  renderApp({ fetcher: b.fetcher, tokenSource: source });
  return b;
}
const sessions = (b: ReturnType<typeof backend>) => b.seen.filter((r) => r.path === '/sessions/web');
const button = () => screen.findByRole('button', { name: 'Google로 계속하기' });
const press = async () => {
  const google_ = await button();
  await act(async () => { fireEvent.click(google_); });
};

beforeEach(() => {
  sessionStorage.clear();
  forgetInviteToken();
});

describe('the browser’s account chooser behind our button', () => {
  it('asked inside the press (before anything is awaited); the account signs in here with one session request', async () => {
    const source = google(async () => ACCOUNT);
    const b = load('/login', source);
    const google_ = await button();
    act(() => { fireEvent.click(google_); });
    expect(source.asked).toBe(1); // still inside the click
    await screen.findByRole('navigation', { name: '관리 메뉴' });
    expect(sessions(b)).toHaveLength(1);
    expect(sessions(b)[0].body).toMatchObject({ idToken: 'chooser-firebase-token' });
    expect(source.left).toBe(0);
    expect(source.calls).toBe(0); // no popup
  });

  it('closed (or aborted): one line, no Google page, no week; the next press in this tab goes to Google’s page', async () => {
    const source = google(async () => { throw new SignInError('cancelled'); });
    const b = load('/login', source);
    await press();
    expect(await screen.findByText('로그인을 마치지 않았어요.')).toBeTruthy();
    expect(source.left).toBe(0);
    expect(sessions(b)).toHaveLength(0);
    expect(localStorage.getItem('larmu.fedcm')).toBeNull();
    await press();
    expect(source.asked).toBe(1);
    expect(source.left).toBe(1);
  });

  it('closed: this tab only — reloaded, the next press goes to Google’s page; a new tab asks the chooser again', async () => {
    const source = google(async () => { throw new SignInError('cancelled'); });
    load('/login', source);
    await press();
    await screen.findByText('로그인을 마치지 않았어요.');
    load('/login', source, { sameTab: true });
    await press();
    expect(source.asked).toBe(1);
    expect(source.left).toBe(1);
    load('/login', source);
    await press();
    expect(source.asked).toBe(2);
    expect(source.left).toBe(1);
  });

  it('the skip is for the next press only: gone once a session is made in this tab', async () => {
    const source = google(async () => { throw new SignInError('cancelled'); }, { redirect: false });
    load('/login', source);
    await press();
    await screen.findByText('로그인을 마치지 않았어요.');
    expect(sessionStorage.getItem('larmu:fedcmSkip')).toBe('1');
    await press(); // the chooser skipped; here the popup (the page cannot leave) signs in
    await screen.findByRole('navigation', { name: '관리 메뉴' });
    expect(source.asked).toBe(1);
    expect(source.calls).toBe(1);
    expect(sessionStorage.getItem('larmu:fedcmSkip')).toBeNull();
  });

  it('certainly broken: Google’s page in the same press, without a word', async () => {
    const source = google(async () => { throw new SignInError('noChooser'); });
    load('/login', source);
    await press();
    expect(source.asked).toBe(1);
    expect(source.left).toBe(1);
    expect(screen.queryByText('로그인을 마치지 않았어요.')).toBeNull();
  });

  it('another failure: said, and Google’s page next; a network failure keeps the chooser', async () => {
    const failed = google(async () => { throw new SignInError('failed'); });
    load('/login', failed);
    await press();
    expect(await screen.findByText('로그인하지 못했어요. 잠시 뒤 다시 시도하세요.')).toBeTruthy();
    await press();
    expect(failed.left).toBe(1);
    const offline = google(async () => { throw new SignInError('network'); });
    load('/login', offline);
    await press();
    expect(await screen.findByText('로그인하려면 연결이 필요해요')).toBeTruthy();
    await press();
    expect(offline.asked).toBe(2);
    expect(offline.left).toBe(0);
  });

  it('where the browser has no chooser: Google’s page as before', async () => {
    const source = google(async () => ACCOUNT, { can: false });
    load('/login', source);
    await press();
    expect(source.asked).toBe(0);
    expect(source.left).toBe(1);
  });

  it('a Google account without Larmu: the sign-up step, as after Google’s page', async () => {
    const source = google(async () => ACCOUNT);
    const b = load('/login', source, { enrolled: false });
    await press();
    expect(await screen.findByRole('heading', { name: '계정 만들기' })).toBeTruthy();
    expect(sessions(b)).toHaveLength(1);
  });
});

/*
 * The same through the real pieces: googleFedCm (fedcm.ts) under firebaseIdTokenSource (googleSignIn.ts), only the browser's
 * `navigator.credentials.get` and the way to Google's page faked. Chrome 158 answers a closing and a chooser not shown alike
 * (`NetworkError`); the clocks tell them apart, and only a desktop counts the ones not shown.
 */
describe('the real chooser under the real sign-in source', () => {
  const clock = { t: Date.now(), m: 0 };
  function real(o: { after: number; desktop?: boolean }) {
    const asked = { n: 0 };
    const nav = {
      userAgent: 'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/158.0.0.0 Safari/537.36',
      userAgentData: { brands: [{ brand: 'Chromium', version: '158' }], mobile: false },
      onLine: true,
      credentials: {
        async get() {
          asked.n++;
          await Promise.resolve();
          clock.t += o.after;
          clock.m += o.after;
          throw new DOMException('Error retrieving a token.', 'NetworkError');
        },
      },
    };
    const win = { isSecureContext: true, IdentityCredential: function IdentityCredential() {}, location: { origin: 'https://larmu.app' },
      addEventListener() {}, removeEventListener() {},
      matchMedia: (query: string) => ({ matches: (o.desktop ?? true) && query === '(hover: hover) and (pointer: fine)' }) };
    const fedcm = googleFedCm('client-1.apps.googleusercontent.com', { win, nav, now: () => clock.t, elapsed: () => clock.m });
    const source = Object.assign(firebaseIdTokenSource({ apiKey: 'k', authDomain: 'larmu.app', projectId: 'p', appId: 'a' }, fedcm), {
      asked, left: 0,
      prepare() {},
      canRedirect: () => true,
      async redirect() { source.left++; await new Promise(() => {}); },
      async redirectResult() { return null; },
      async googleAccount(): Promise<GoogleAccount> { throw new SignInError('failed'); },
    });
    return source;
  }
  beforeEach(() => { localStorage.removeItem('larmu.fedcm'); clock.m = 0; });

  it('closed once (4 s, a person): one line, no Google page, no mark; this tab’s next press goes to Google’s page', async () => {
    const source = real({ after: 4_000 });
    load('/login', source);
    await press();
    expect(await screen.findByText('로그인을 마치지 않았어요.')).toBeTruthy();
    expect(source.asked.n).toBe(1);
    expect(source.left).toBe(0);
    expect(localStorage.getItem('larmu.fedcm')).toBeNull();
    await press();
    expect(source.asked.n).toBe(1);
    expect(source.left).toBe(1);
  });

  it('on a desktop, not shown twice (quick, no focus lost): the first a line, the second Google’s page in that press and a week', async () => {
    const first = real({ after: 10 });
    load('/login', first);
    await press();
    expect(await screen.findByText('로그인을 마치지 않았어요.')).toBeTruthy();
    expect(first.left).toBe(0);
    expect(localStorage.getItem('larmu.fedcm')).toMatch(/^miss2:/);
    const second = real({ after: 10 });
    load('/login', second); // another tab
    await press();
    expect(second.asked.n).toBe(1);
    expect(second.left).toBe(1);
    expect(screen.queryByText('로그인을 마치지 않았어요.')).toBeNull();
    expect(localStorage.getItem('larmu.fedcm')).toBe(`off2:${clock.t + 7 * 24 * 60 * 60_000}`);
    const third = real({ after: 10 });
    load('/login', third); // a week without the chooser in this browser, any tab
    await press();
    expect(third.asked.n).toBe(0);
    expect(third.left).toBe(1);
  });

  it('on a phone, the same twice: a line each time, never a week', async () => {
    for (let tab = 0; tab < 2; tab++) {
      const source = real({ after: 10, desktop: false });
      load('/login', source);
      await press();
      expect(await screen.findByText('로그인을 마치지 않았어요.')).toBeTruthy();
      expect(source.asked.n).toBe(1);
      expect(source.left).toBe(0);
    }
    expect(localStorage.getItem('larmu.fedcm')).toBeNull();
  });
});

describe('a sign-in made on the landing (its Google button)', () => {
  it('the app says what that sign-in did: the browser it signed out, the account it made', async () => {
    handOverSignIn({ userId: USER_ID, replaced: { names: ['Chrome · Windows'], count: 1, ringing: false }, signedUp: true });
    load('/schedules', google(async () => ACCOUNT), { signedIn: true });
    await screen.findByRole('navigation', { name: '관리 메뉴' });
    expect(await screen.findByText(/Chrome · Windows/)).toBeTruthy();
    expect(await screen.findByText('계정을 만들었어요')).toBeTruthy();
    expect(sessionStorage.getItem('larmu:landingSignIn')).toBeNull();
  });

  it('nothing for another account or an old record', async () => {
    handOverSignIn({ userId: 'someone-else', replaced: { names: ['Chrome · Windows'], count: 1, ringing: false }, signedUp: true });
    load('/schedules', google(async () => ACCOUNT), { signedIn: true });
    await screen.findByRole('navigation', { name: '관리 메뉴' });
    expect(screen.queryByText(/Chrome · Windows/)).toBeNull();
    handOverSignIn({ userId: USER_ID, replaced: { names: ['Edge · Windows'], count: 1, ringing: false }, signedUp: false }, Date.now() - 120_000);
    load('/schedules', google(async () => ACCOUNT), { signedIn: true });
    await screen.findByRole('navigation', { name: '관리 메뉴' });
    expect(screen.queryByText(/Edge · Windows/)).toBeNull();
  });
});
