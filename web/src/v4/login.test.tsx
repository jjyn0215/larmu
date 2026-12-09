// @vitest-environment jsdom
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import '../ds/testMatchers';
import { forgetInviteToken } from '../groups/inviteToken';
import { TOUCH_ONLY } from '../platform/media';
import { PRIVACY_VERSION, TERMS_VERSION } from '../session/policy';
import { backend, errorBody, leftTo, renderApp, tokens } from '../test/backend';
import { media, renderUi } from '../test/dom';
import { SessionDialogsV4 } from './SessionDialogs';

/*
 * Web v4 V7 (docs/web-v4-plan.md 3.2): before signing in, on the old page's hooks (session/useSignIn, useQrSignIn,
 * useInAppNotice) — what login.test.tsx, qrLogin.test.tsx, signup.test.tsx and inApp.test.tsx check on the old pages, here
 * through the v4 card; the session's dialogs in B2; the invite page signed out.
 */
const KAKAO = 'Mozilla/5.0 (Linux; Android 14; SM-S926N Build/UP1A.231005.007; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.6778.39 Mobile Safari/537.36;KAKAOTALK 2411150';
const TOKEN = 'tok_ABCDEFGHIJKLMNOPQRSTUV';
const CHROME_ANDROID = 'Mozilla/5.0 (Linux; Android 14; SM-S926N) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36';
const realUa = navigator.userAgent;
afterEach(() => {
  document.documentElement.classList.remove('v4');
  document.documentElement.removeAttribute('data-scheme');
  Object.defineProperty(navigator, 'userAgent', { value: realUa, configurable: true });
});

function open(path: string, o: Parameters<typeof backend>[0] = {}, source = tokens()) {
  forgetInviteToken();
  window.history.replaceState(null, '', path);
  const b = backend({ signedIn: false, ...o });
  renderApp({ fetcher: b.fetcher, tokenSource: source, v4: true });
  return b;
}
const card = async () => (await screen.findByRole('heading', { level: 1, name: 'Larmu 로그인' })).closest('main')!;
const google = () => screen.getByRole('button', { name: 'Google로 계속하기' });

describe('v4 sign-in', () => {
  it('one card on the sky: Larmu, the title, Google’s button with the limit, or the QR; the language and the theme at its foot', async () => {
    open('/login');
    const c = await card();
    expect(c.id).toBe('main');
    expect(c.closest('.pub4')!.querySelector('.sky')).toBeTruthy();
    expect(document.querySelector('.web-login')).toBeNull(); // not the old page
    expect(document.title).toBe('Larmu 로그인');
    expect(within(c).getByRole('link', { name: 'Larmu' }).getAttribute('href')).toBe('/');
    expect(google().querySelector('svg.gmark')).toBeTruthy();
    expect(c.querySelector('.limit')!.textContent).toBe('무료 플랜은 웹 로그인이 1곳까지라 넘으면 먼저 로그인한 브라우저가 로그아웃돼요');
    const qr = await within(c).findByRole('heading', { name: '휴대폰으로 로그인' });
    expect(google().compareDocumentPosition(qr) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(await within(c).findByText('37')).toBeInTheDocument();
    expect(await within(c).findByText('휴대폰 Larmu에서 스캔하세요')).toBeInTheDocument();
    expect(c.querySelector('.qr-img path')?.getAttribute('d')).toMatch(/^M\d+ \d+h\d+v1h-\d+z/);
    expect(within(c).getByRole('button', { name: /^언어/ })).toBeInTheDocument();
    expect(within(c).getByRole('button', { name: /^(어두운|밝은) 화면으로$/ })).toBeInTheDocument();
    expect(within(c).getByRole('link', { name: '이용약관' }).getAttribute('href')).toBe('/terms/');
    expect(screen.queryByRole('checkbox')).toBeNull(); // no age check (PRD rev 9)
  });

  it('signing in from it goes to the schedules (the v4 frame)', async () => {
    open('/login');
    await card();
    await act(async () => { fireEvent.click(google()); });
    await waitFor(() => expect(window.location.pathname).toBe('/schedules'));
    expect((await screen.findAllByRole('navigation', { name: '관리 메뉴' })).length).toBeGreaterThan(0);
  });

  it('QR approved on the phone: signed in with one completion, no Google', async () => {
    const b = open('/login', { pairing: () => 'APPROVED' });
    await waitFor(() => expect(window.location.pathname).toBe('/schedules'), { timeout: 3000 });
    expect(b.seen.filter((r) => r.path === '/pairings/p-1/complete')).toHaveLength(1);
    expect(b.seen.some((r) => r.path === '/sessions/web')).toBe(false);
  });

  it('a phone’s own browser: no QR (it cannot scan its own screen), one column', async () => {
    media.set(TOUCH_ONLY, true);
    open('/login');
    const c = await card();
    expect(google()).toBeInTheDocument();
    expect(within(c).queryByRole('heading', { name: '휴대폰으로 로그인' })).toBeNull();
    expect(c.classList.contains('one')).toBe(true);
  });

  it('the language from the foot: the page in it at once, kept for this browser', async () => {
    open('/login');
    const c = await card();
    fireEvent.click(within(c).getByRole('button', { name: /^언어/ }));
    fireEvent.click(await screen.findByRole('option', { name: 'English' }));
    expect(await screen.findByRole('heading', { level: 1, name: 'Sign in to Larmu' })).toBeInTheDocument();
    expect(localStorage.getItem('larmu.lang')).toBe('en');
  });

  it('the theme from the foot: this browser’s, at once', async () => {
    open('/login');
    const c = await card();
    fireEvent.click(within(c).getByRole('button', { name: '어두운 화면으로' }));
    expect(document.documentElement.getAttribute('data-scheme')).toBe('dark');
    expect(within(c).getByRole('button', { name: '밝은 화면으로' })).toBeInTheDocument();
  });
});

describe('v4 sign-up', () => {
  const signUp = async (b: ReturnType<typeof backend>, name = '김지민') => {
    await card();
    await act(async () => { fireEvent.click(google()); });
    const c = (await screen.findByRole('heading', { level: 1, name: '계정 만들기' })).closest('main')!;
    return { c, b, field: within(c).getByRole('textbox', { name: '표시 이름' }) as HTMLInputElement, name };
  };

  it('a Google account without Larmu: the card asks for the name (Google’s), the terms in a new tab, then the account and the session', async () => {
    const b = open('/schedules', { enrolled: false }, tokens(() => 'id-token', '  김지민\n '));
    const { c, field } = await signUp(b);
    await waitFor(() => expect(document.activeElement).toBe(within(c).getByRole('heading', { level: 1 })));
    expect(field.value).toBe('김지민');
    for (const name of ['이용약관', '개인정보처리방침']) {
      const link = within(c).getByRole('link', { name });
      expect(link.getAttribute('target')).toBe('_blank');
      expect(link.getAttribute('rel')?.split(' ').sort()).toEqual(['noopener', 'noreferrer']);
    }
    expect(b.seen.some((r) => r.path === '/account/enroll')).toBe(false);
    await act(async () => { fireEvent.click(within(c).getByRole('button', { name: '계정 만들기' })); });
    await screen.findAllByRole('navigation', { name: '관리 메뉴' });
    expect(b.seen.find((r) => r.path === '/account/enroll')!.body).toMatchObject({ idToken: 'id-token', termsVersion: TERMS_VERSION, privacyVersion: PRIVACY_VERSION, displayName: '김지민' });
  });

  it('the rule first (empty, control characters), nothing sent; cancel goes back to the sign-in card', async () => {
    const b = open('/login', { enrolled: false }, tokens(() => 'id-token', null));
    const { c, field } = await signUp(b);
    const create = within(c).getByRole('button', { name: '계정 만들기' });
    fireEvent.click(create);
    expect((await within(c).findByRole('alert')).textContent).toBe('표시 이름을 입력해 주세요');
    expect(field.getAttribute('aria-invalid')).toBe('true');
    fireEvent.change(field, { target: { value: 'a\u0007b' } });
    fireEvent.click(create);
    expect((await within(c).findByRole('alert')).textContent).toBe('1~40자로, 줄바꿈 같은 제어 문자 없이 입력해 주세요.');
    expect(b.seen.some((r) => r.path === '/account/enroll')).toBe(false);
    fireEvent.click(within(c).getByRole('button', { name: '취소' }));
    expect(await screen.findByRole('button', { name: 'Google로 계속하기' })).toBeInTheDocument();
  });

  it('the Google token got old meanwhile (401): the sign-in card with why', async () => {
    const b = open('/login', { enrolled: false, handle: (s) => (s.path === '/account/enroll' ? { status: 401, body: errorBody('INVALID_ID_TOKEN') } : undefined) });
    const { c } = await signUp(b);
    await act(async () => { fireEvent.click(within(c).getByRole('button', { name: '계정 만들기' })); });
    expect((await screen.findByRole('alert')).textContent).toBe('Google 확인이 오래됐어요. 다시 로그인해 주세요.');
    expect(google()).toBeInTheDocument();
  });
});

describe('v4 sign-in inside an app', () => {
  it('KakaoTalk: why not here, no Google button and no QR, a link that hands the page to the browser', async () => {
    Object.defineProperty(navigator, 'userAgent', { value: KAKAO, configurable: true });
    const source = Object.assign(tokens(), { prepared: 0, prepare() { source.prepared++; } });
    open('/login', {}, source);
    const c = await card();
    expect((await within(c).findByRole('alert')).textContent).toBe('Google 로그인은 이 앱 안에서 안 돼요');
    expect(screen.queryByRole('button', { name: 'Google로 계속하기' })).toBeNull();
    expect(within(c).queryByRole('heading', { name: '휴대폰으로 로그인' })).toBeNull();
    expect(within(c).getByRole('link', { name: '브라우저로 열기' }).getAttribute('href'))
      .toBe(`kakaotalk://web/openExternal?url=${encodeURIComponent(`${location.origin}/login`)}`);
    expect(source.prepared).toBe(0); // Firebase is not even loaded
  });
});

describe('v4 invite, signed out', () => {
  it('the token leaves the address at once; the sign-in card under the invite’s title; signed in, the invite', async () => {
    open(`/invite#${TOKEN}`, { invitePreview: { groupName: '우리 가족', inviterDisplayName: '민아', memberCount: 3, expiresAt: '2030-01-08T00:00:00Z', alreadyMember: false } });
    const c = (await screen.findByRole('heading', { level: 1, name: '초대' })).closest('main')!;
    expect(window.location.hash).toBe('');
    expect(c.classList.contains('lcard')).toBe(true);
    await act(async () => { fireEvent.click(within(c).getByRole('button', { name: 'Google로 계속하기' })); });
    expect(await screen.findByRole('button', { name: '가입하기' })).toBeInTheDocument();
  });

  it('[V7 review] Android, a Google account without Larmu: the sign-up step keeps the invite’s title and 앱에서 열기 above the form', async () => {
    Object.defineProperty(navigator, 'userAgent', { value: CHROME_ANDROID, configurable: true });
    const b = open(`/invite#${TOKEN}`, { enrolled: false });
    await screen.findByRole('heading', { level: 1, name: '초대' });
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'Google로 계속하기' })); });
    const step = await screen.findByRole('heading', { level: 2, name: '계정 만들기' });
    const c = step.closest('main')!;
    expect(within(c).getByRole('heading', { level: 1, name: '초대' })).toBeInTheDocument();
    expect(within(c).getByRole('link', { name: '앱에서 열기' }).getAttribute('href')).toContain(`intent://larmu.app/invite#${TOKEN}`);
    expect(within(c).getByRole('textbox', { name: '표시 이름' })).toBeInTheDocument();
    await waitFor(() => expect(document.activeElement).toBe(step));
    expect(within(c).getByRole('heading', { level: 1, name: '초대' }).compareDocumentPosition(step) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(b.seen.some((r) => r.path === '/account/enroll')).toBe(false);
  });

  it('a link that is no invite: why, on the card', async () => {
    open('/invite#not-a-token');
    const c = (await screen.findByRole('heading', { level: 1, name: '초대' })).closest('main')!;
    expect(within(c).getByRole('heading', { name: '이 초대 링크를 쓸 수 없어요' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Google로 계속하기' })).toBeNull();
  });
});

describe('v4 session dialogs', () => {
  it('the session ended in another browser: one B2 dialog says why, then the landing', async () => {
    let replaced = false;
    const b = backend({ handle: (s) => (replaced && s.path !== '/sessions/csrf' ? { status: 401, body: errorBody('SESSION_REVOKED', { reason: 'REPLACED_BY_NEW_WEB_SESSION' }) } : undefined) });
    window.history.replaceState(null, '', '/groups');
    renderApp({ fetcher: b.fetcher, v4: true });
    await screen.findAllByRole('navigation', { name: '관리 메뉴' });
    replaced = true;
    fireEvent.click(screen.getAllByRole('link', { name: '기기' })[0]!);
    const said = await screen.findByRole('alertdialog', { name: '다른 브라우저에서 로그인해 로그아웃됐어요' });
    expect(said.classList.contains('dlg')).toBe(true); // B2's
    expect(said.textContent).toContain('여기서 다시 로그인하면 그 브라우저가 로그아웃돼요.');
    expect(screen.queryByRole('dialog', { name: '다시 로그인해 주세요' })).toBeNull();
    fireEvent.keyDown(said, { key: 'Escape' });
    expect(screen.getByRole('alertdialog', { name: '다른 브라우저에서 로그인해 로그아웃됐어요' })).toBe(said);
    await act(async () => { fireEvent.click(within(said).getByRole('button', { name: '확인' })); });
    await waitFor(() => expect(leftTo).toEqual(['/']));
  });

  it('sign in again: the limit before the button, later or again (Google made ready as it gets focus)', () => {
    const reauth = { open: true, busy: false, notice: null, later: vi.fn(), again: vi.fn(), prepare: vi.fn() };
    renderUi(<SessionDialogsV4 reauth={reauth} ended={null} maybeDeleted={{ open: false, close: vi.fn(), signOut: vi.fn() }} />);
    const dlg = screen.getByRole('dialog', { name: '다시 로그인해 주세요' });
    expect(dlg.classList.contains('dlg')).toBe(true);
    expect(dlg.textContent).toContain('무료 플랜은 웹 로그인이 1곳까지라');
    const again = within(dlg).getByRole('button', { name: 'Google로 다시 로그인' });
    fireEvent.focus(again);
    expect(reauth.prepare).toHaveBeenCalled();
    fireEvent.click(again);
    expect(reauth.again).toHaveBeenCalledTimes(1);
    fireEvent.click(within(dlg).getByRole('button', { name: '나중에 할게요' }));
    expect(reauth.later).toHaveBeenCalledTimes(1);
  });
});
