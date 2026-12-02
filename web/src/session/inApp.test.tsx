// @vitest-environment jsdom
import { act, fireEvent, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { forgetInviteToken } from '../groups/inviteToken';
import { backend, renderApp, tokens } from '../test/backend';
import '../test/dom';
import { NOT_OPENED_MS, pageUrlToOpen } from './InAppNotice';

/*
 * In-app browsers (user decision 2026-12-02): Google refuses to sign in inside an app's web view, so the sign-in and invite
 * pages offer a real browser instead of the Google button — the invite token going along in the fragment, never in a request.
 */
const KAKAO = 'Mozilla/5.0 (Linux; Android 14; SM-S926N Build/UP1A.231005.007; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.6778.39 Mobile Safari/537.36;KAKAOTALK 2411150';
const NAVER = 'Mozilla/5.0 (Linux; Android 14; SM-S926N Build/UP1A.231005.007; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.6778.39 Mobile Safari/537.36 NAVER(inapp; search; 2000; 12.10.2)';
const LINE_IOS = 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148 Safari Line/14.19.0';
const TOKEN = 'tok_ABCDEFGHIJKLMNOPQRSTUV';
const realUa = navigator.userAgent;

function asApp(ua: string, clipboard?: { writeText(text: string): Promise<void> }) {
  Object.defineProperty(navigator, 'userAgent', { value: ua, configurable: true });
  Object.defineProperty(navigator, 'clipboard', { value: clipboard, configurable: true });
}
function open(path: string) {
  forgetInviteToken();
  window.history.replaceState(null, '', path);
  const b = backend({ signedIn: false });
  const source = Object.assign(tokens(), { prepared: 0, prepare() { source.prepared++; } });
  renderApp({ fetcher: b.fetcher, tokenSource: source });
  return { b, source };
}

afterEach(() => {
  Object.defineProperty(navigator, 'userAgent', { value: realUa, configurable: true });
  Object.defineProperty(navigator, 'clipboard', { value: undefined, configurable: true });
});

describe('sign-in inside an app', () => {
  it('KakaoTalk: says Google sign-in does not work here, no Google button, a link that hands the page to the browser', async () => {
    asApp(KAKAO);
    const { source, b } = open('/login');
    expect((await screen.findByRole('alert')).textContent).toBe('Google 로그인은 이 앱 안에서 안 돼요');
    expect(screen.queryByRole('button', { name: 'Google로 계속하기' })).toBeNull();
    const link = screen.getByRole('link', { name: '브라우저로 열기' });
    expect(link.getAttribute('href')).toBe(`kakaotalk://web/openExternal?url=${encodeURIComponent(`${location.origin}/login`)}`);
    expect(source.prepared).toBe(0); // Firebase is not even loaded
    expect(b.seen.filter((r) => r.path === '/sessions/web')).toEqual([]);
  });

  it('an invite in an Android app: the token goes along in the fragment of the address Chrome opens, never in a request', async () => {
    asApp(NAVER);
    const { b } = open(`/invite#${TOKEN}`);
    const link = await screen.findByRole('link', { name: '브라우저로 열기' });
    expect(window.location.hash).toBe(''); // out of the address bar as ever
    expect(link.getAttribute('href')).toBe(`intent://${location.host}/invite#${TOKEN}#Intent;scheme=http;package=com.android.chrome;end`);
    expect(b.seen.some((r) => JSON.stringify(r).includes(TOKEN))).toBe(false);
  });

  it('nothing opened (the app said no): after a moment the link to copy', async () => {
    asApp(NAVER, { writeText: vi.fn(async () => {}) });
    open('/login');
    const link = await screen.findByRole('link', { name: '브라우저로 열기' });
    expect(screen.queryByRole('button', { name: '링크 복사' })).toBeNull();
    link.addEventListener('click', (e) => e.preventDefault()); // jsdom cannot follow an intent
    fireEvent.click(link);
    expect(await screen.findByText('브라우저가 열리지 않았다면 링크를 복사해 여세요.', {}, { timeout: NOT_OPENED_MS + 1500 })).toBeTruthy();
    expect(screen.getByRole('button', { name: '링크 복사' })).toBeTruthy();
  });

  it('iOS outside KakaoTalk: copy the link (the invite token in it), then Safari', async () => {
    const writeText = vi.fn(async () => {});
    asApp(LINE_IOS, { writeText });
    open(`/invite#${TOKEN}`);
    expect(await screen.findByText('링크를 복사해 Safari에서 여세요.')).toBeTruthy();
    expect(screen.queryByRole('link', { name: '브라우저로 열기' })).toBeNull();
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '링크 복사' })); });
    expect(writeText).toHaveBeenCalledWith(`${location.origin}/invite#${TOKEN}`);
    expect(await screen.findByText('링크를 복사했어요')).toBeTruthy();
  });

  it('no clipboard in the app: says so and shows the address, selected, to copy by hand', async () => {
    asApp(LINE_IOS, { writeText: async () => { throw new Error('NotAllowedError'); } });
    open('/login');
    const copy = await screen.findByRole('button', { name: '링크 복사' });
    await act(async () => { fireEvent.click(copy); });
    expect(screen.getAllByRole('alert').map((a) => a.textContent)).toContain('링크를 복사하지 못했어요. 주소를 직접 선택해 복사하세요.');
    expect((screen.getByRole('textbox', { name: '이 페이지 링크' }) as HTMLInputElement).value).toBe(`${location.origin}/login`);
  });

  it('a browser of its own (Chrome, Safari): the Google button as ever', async () => {
    open('/login');
    expect(await screen.findByRole('button', { name: 'Google로 계속하기' })).toBeTruthy();
    expect(screen.queryByRole('link', { name: '브라우저로 열기' })).toBeNull();
  });
});

describe('the address for another browser', () => {
  const loc = { origin: 'https://larmu.app', search: '', hash: '' };
  it('the invite page puts its token (memory only) back in the fragment; other pages keep theirs', () => {
    expect(pageUrlToOpen({ ...loc, pathname: '/invite' }, TOKEN)).toBe(`https://larmu.app/invite#${TOKEN}`);
    expect(pageUrlToOpen({ ...loc, pathname: '/invite' }, null)).toBe('https://larmu.app/invite');
    expect(pageUrlToOpen({ ...loc, pathname: '/login', search: '?a=1', hash: '#x' }, TOKEN)).toBe('https://larmu.app/login?a=1#x');
  });
});

describe('copying that never answers', () => {
  it('after a moment the address to copy by hand', async () => {
    Object.defineProperty(navigator, 'userAgent', { value: LINE_IOS, configurable: true });
    Object.defineProperty(navigator, 'clipboard', { value: { writeText: () => new Promise<void>(() => {}) }, configurable: true });
    open('/login');
    const copy = await screen.findByRole('button', { name: '링크 복사' });
    await act(async () => { fireEvent.click(copy); });
    expect(await screen.findByRole('textbox', { name: '이 페이지 링크' }, { timeout: 3500 })).toBeTruthy();
  });
});
