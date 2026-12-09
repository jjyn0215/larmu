// @vitest-environment jsdom
import { act, cleanup, fireEvent, screen } from '@testing-library/react';
import { beforeEach, describe, expect, it } from 'vitest';
import { forgetInviteToken } from '../groups/inviteToken';
import { backend, renderApp, tokens, USER_ID, type BackendOptions } from '../test/backend';
import '../test/dom';
import { SignInError, type GoogleAccount } from './googleSignIn';
import { resetSignInReturn } from './signInReturn';
import { handOverSignIn, resetLandingSignIn } from './webSignIn';

/*
 * “Google로 계속하기” asks the browser's own Google account chooser first (FedCM, user decision 2026-12-09), inside the press:
 * the account picked signs in on this page (no leaving); closed (or not shown, aborted) → one line, no Google page, and the next
 * press in this tab goes to Google's page (sessionStorage: a new tab asks the chooser again; operations 2026-12-09, Chrome 158);
 * certainly broken (fedcm.ts) → Google's page at once. The button keeps its look.
 */
const ACCOUNT: GoogleAccount = { idToken: 'chooser-firebase-token', displayName: '김지민' };

function google(chooser: () => Promise<GoogleAccount>, o: { can?: boolean } = {}) {
  const source = Object.assign(tokens(), {
    asked: 0,
    left: 0,
    canFedCm: () => o.can ?? true,
    fedCm() { source.asked++; return chooser(); },
    canRedirect: () => true,
    async redirect() { source.left++; await new Promise(() => {}); },
    async redirectResult() { return null; },
  });
  return source;
}

/** A page load; `sameTab` keeps this tab's sessionStorage (a reload), else it is a new tab's. */
function load(path: string, source: ReturnType<typeof google>, o: Partial<BackendOptions> & { sameTab?: boolean } = {}) {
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
