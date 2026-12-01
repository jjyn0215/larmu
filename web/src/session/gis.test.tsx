// @vitest-environment jsdom
import { act, screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { backend, renderApp, tokens } from '../test/backend';
import '../test/dom';
import { googleIdentityServices, nonceOf, sha256Hex, type GisButtonOptions, type GisPort } from './gis';

/*
 * Google Identity Services on the sign-in page (user decision 2026-12-02): Google's button and One Tap instead of Firebase's
 * popup; its credential becomes a Firebase ID token and the same `POST /sessions/web`. The popup stays as the fallback.
 */
function fakeGis(o: { start?: boolean; nonce?: boolean; shows?: boolean } = {}) {
  const calls = { rendered: [] as GisButtonOptions[], prompts: 0, cancels: 0, taken: [] as string[], starts: 0, signedOut: 0 };
  let callback: ((c: string) => void) | null = null;
  const port: GisPort = {
    async start(onCredential) { calls.starts++; callback = onCredential; return o.start ?? true; },
    renderButton(el, options) {
      calls.rendered.push(options);
      el.replaceChildren(Object.assign(document.createElement('span'), { textContent: 'google-button' }));
      return Promise.resolve(o.shows ?? true);
    },
    prompt() { calls.prompts++; },
    cancel() { calls.cancels++; },
    async takeNonce(credential) { calls.taken.push(credential); return o.nonce ?? true; },
    disableAutoSelect() { calls.signedOut++; },
  };
  return { port, calls, credential: (c: string) => act(async () => { callback?.(c); }) };
}

function signedOut(gis: GisPort, lang: 'ko' | 'en' = 'ko') {
  window.history.replaceState(null, '', '/login');
  const b = backend({ signedIn: false });
  const fromGoogle = vi.fn(async () => ({ idToken: 'id-token', displayName: '김지민' }));
  const source = Object.assign(tokens(), { gis, fromGoogle }); // the same object: its popup counter stays live
  renderApp({ fetcher: b.fetcher, tokenSource: source, lang });
  return { b, source, fromGoogle };
}

afterEach(() => { delete (window as { google?: unknown }).google; });

describe('the sign-in page with Google Identity Services', () => {
  it('Google’s button in the page (light, Korean) and One Tap; its credential signs in through Firebase and the same session call', async () => {
    const gis = fakeGis();
    const { b, fromGoogle, source } = signedOut(gis.port);
    expect(await screen.findByText('google-button')).toBeTruthy();
    expect(gis.calls.rendered.at(-1)).toMatchObject({ theme: 'light', locale: 'ko' });
    expect(gis.calls.prompts).toBe(1); // One Tap, once
    expect(screen.queryByRole('button', { name: 'Google로 로그인' })).toBeNull(); // no popup button beside it
    await gis.credential('google-credential');
    await screen.findByRole('navigation', { name: '관리 메뉴' });
    expect(gis.calls.taken).toEqual(['google-credential']);
    expect(fromGoogle).toHaveBeenCalledWith('google-credential');
    expect(b.seen.filter((r) => r.path === '/sessions/web')).toHaveLength(1);
    expect(source.calls).toBe(0); // the popup never opened
  });

  it('a credential not made for this page (its nonce): no sign-in, said so', async () => {
    const gis = fakeGis({ nonce: false });
    const { b, fromGoogle } = signedOut(gis.port);
    await screen.findByText('google-button');
    await gis.credential('someone-elses-credential');
    expect((await screen.findByRole('alert')).textContent).toBe('로그인하지 못했어요. 잠시 뒤 다시 시도하세요.');
    expect(fromGoogle).not.toHaveBeenCalled();
    expect(b.seen.some((r) => r.path === '/sessions/web')).toBe(false);
  });

  it('GIS cannot run (script blocked, no client ID): the popup button as before', async () => {
    const gis = fakeGis({ start: false });
    const { source } = signedOut(gis.port);
    const button = await screen.findByRole('button', { name: 'Google로 로그인' });
    expect(gis.calls.prompts).toBe(0);
    await act(async () => { button.click(); });
    await screen.findByRole('navigation', { name: '관리 메뉴' });
    expect(source.calls).toBe(1);
  });

  it('dark and English: the button follows the page', async () => {
    document.documentElement.setAttribute('data-scheme', 'dark');
    const gis = fakeGis();
    signedOut(gis.port, 'en');
    await screen.findByText('google-button');
    expect(gis.calls.rendered.at(-1)).toMatchObject({ theme: 'dark', locale: 'en' });
    act(() => { document.documentElement.setAttribute('data-scheme', 'light'); });
    await waitFor(() => expect(gis.calls.rendered.at(-1)).toMatchObject({ theme: 'light' }));
  });
});

describe('Gemini review of GIS', () => {
  it('Google never draws its button (origin refused, frame blocked): the popup button instead, One Tap cancelled', async () => {
    const gis = fakeGis({ shows: false });
    const { source } = signedOut(gis.port);
    const button = await screen.findByRole('button', { name: 'Google로 로그인' });
    expect(gis.calls.cancels).toBeGreaterThan(0);
    await act(async () => { button.click(); });
    await screen.findByRole('navigation', { name: '관리 메뉴' });
    expect(source.calls).toBe(1);
  });

  it('two credentials at once (One Tap and the button): one session request, no error said', async () => {
    const gis = fakeGis();
    let release: () => void = () => {};
    const slow = new Promise<void>((r) => { release = r; });
    const fromGoogle = vi.fn(async () => { await slow; return { idToken: 'id-token', displayName: '김지민' }; });
    window.history.replaceState(null, '', '/login');
    const b = backend({ signedIn: false });
    renderApp({ fetcher: b.fetcher, tokenSource: Object.assign(tokens(), { gis: gis.port, fromGoogle }) });
    await screen.findByText('google-button');
    await gis.credential('first');
    await gis.credential('second');
    expect(screen.queryByRole('alert')).toBeNull();
    await act(async () => { release(); });
    await screen.findByRole('navigation', { name: '관리 메뉴' });
    expect(gis.calls.taken).toEqual(['first']); // the second never reached the nonce
    expect(fromGoogle).toHaveBeenCalledTimes(1);
    expect(b.seen.filter((r) => r.path === '/sessions/web')).toHaveLength(1);
  });

  it('while the cookie session is being checked (the invite page shows first): no GIS and no One Tap', async () => {
    const gis = fakeGis();
    let answer: () => void = () => {};
    const held = new Promise<void>((r) => { answer = r; });
    const b = backend({ signedIn: false });
    const fetcher: typeof fetch = async (input, init) => {
      if (String(input).includes('/sessions/csrf')) await held;
      return b.fetcher(input, init);
    };
    window.history.replaceState(null, '', '/invite#tok_ABCDEFGHIJKLMNOPQRSTUV');
    renderApp({ fetcher, tokenSource: Object.assign(tokens(), { gis: gis.port, fromGoogle: async () => ({ idToken: 'id-token', displayName: null }) }) });
    expect(await screen.findByText('로그인 상태를 확인하는 중…')).toBeTruthy();
    expect(gis.calls.starts).toBe(0);
    expect(gis.calls.prompts).toBe(0);
    await act(async () => { answer(); });
    await screen.findByText('google-button'); // signed out after all: now Google's button and One Tap
    expect(gis.calls.prompts).toBe(1);
  });

  it('signing out tells GIS not to sign this browser straight back in', async () => {
    const gis = fakeGis();
    const b = backend();
    renderApp({ fetcher: b.fetcher, tokenSource: Object.assign(tokens(), { gis: gis.port }) });
    await screen.findByRole('navigation', { name: '관리 메뉴' });
    await act(async () => { screen.getByRole('button', { name: '로그아웃' }).click(); });
    expect(gis.calls.signedOut).toBe(1);
  });
});

describe('gis.ts against Google’s API', () => {
  const jwt = (payload: object) => `h.${btoa(JSON.stringify(payload)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')}.s`;
  function google() {
    const api = { initialize: vi.fn(), renderButton: vi.fn(), prompt: vi.fn(), cancel: vi.fn() };
    (window as { google?: unknown }).google = { accounts: { id: api } };
    return api;
  }

  it('no client ID: no GIS (the popup)', () => {
    expect(googleIdentityServices('')).toBeNull();
    expect(googleIdentityServices(undefined)).toBeNull();
  });

  it('starts with the client ID, FedCM for One Tap and a SHA-256 nonce; a credential is taken once, with that nonce only', async () => {
    const api = google();
    const gis = googleIdentityServices('client-id.apps.googleusercontent.com')!;
    const got: string[] = [];
    expect(await gis.start((c) => got.push(c))).toBe(true);
    const config = api.initialize.mock.calls[0][0] as Record<string, unknown>;
    expect(config).toMatchObject({ client_id: 'client-id.apps.googleusercontent.com', use_fedcm_for_prompt: true, auto_select: false, ux_mode: 'popup' });
    expect(config.nonce).toMatch(/^[0-9a-f]{64}$/);
    (config.callback as (r: { credential: string }) => void)({ credential: 'c1' });
    expect(got).toEqual(['c1']);
    const current = () => (api.initialize.mock.calls.at(-1)![0] as { nonce: string }).nonce;
    const first = jwt({ nonce: current() });
    expect(await gis.takeNonce(jwt({ nonce: 'f'.repeat(64) }))).toBe(false); // another page's
    expect(current()).not.toBe(config.nonce); // every try spends the nonce
    expect(await gis.takeNonce(first)).toBe(false); // spent by the try before
    const now = jwt({ nonce: current() });
    expect(await gis.takeNonce(now)).toBe(true);
    expect(await gis.takeNonce(now)).toBe(false); // once
  });

  it('the button: Google’s large standard one, outline or black, in the page’s language, 200–400px wide', async () => {
    const api = google();
    const gis = googleIdentityServices('client-id', { renderTimeoutMs: 20 })!;
    await gis.start(() => {});
    const el = document.body.appendChild(document.createElement('div'));
    void gis.renderButton(el, { theme: 'dark', locale: 'en', width: 900 });
    expect(api.renderButton).toHaveBeenLastCalledWith(el, expect.objectContaining({ type: 'standard', size: 'large', theme: 'filled_black', locale: 'en', width: 400 }));
    void gis.renderButton(el, { theme: 'light', locale: 'ko', width: 120 });
    expect(api.renderButton).toHaveBeenLastCalledWith(el, expect.objectContaining({ theme: 'outline', locale: 'ko', width: 200 }));
    gis.prompt();
    expect(api.prompt).toHaveBeenCalledTimes(1);
  });

  it('the button counts as shown only once Google sizes its frame; none in time, or the slot gone: not shown', async () => {
    const api = google();
    const gis = googleIdentityServices('client-id', { renderTimeoutMs: 300 })!;
    await gis.start(() => {});
    const empty = document.body.appendChild(document.createElement('div'));
    expect(await gis.renderButton(empty, { theme: 'light', locale: 'ko', width: 400 })).toBe(false); // refused: nothing drawn
    api.renderButton.mockImplementation((el: HTMLElement) => {
      const frame = el.appendChild(document.createElement('iframe'));
      setTimeout(() => {
        Object.defineProperty(frame, 'offsetHeight', { value: 40 });
        Object.defineProperty(frame, 'offsetWidth', { value: 300 });
      }, 50);
    });
    const slot = document.body.appendChild(document.createElement('div'));
    expect(await gis.renderButton(slot, { theme: 'light', locale: 'ko', width: 400 })).toBe(true);
    slot.remove();
    api.renderButton.mockClear();
    await gis.takeNonce('x'); // a new nonce redraws, but not into a slot that left the page
    expect(api.renderButton).not.toHaveBeenCalled();
  });

  it('two credentials checked at once with this page’s nonce: only one passes (spent before any await)', async () => {
    const api = google();
    const gis = googleIdentityServices('client-id')!;
    await gis.start(() => {});
    const nonce = (api.initialize.mock.calls.at(-1)![0] as { nonce: string }).nonce;
    const credential = jwt({ nonce });
    const answers = await Promise.all([gis.takeNonce(credential), gis.takeNonce(credential)]);
    expect(answers.filter(Boolean)).toHaveLength(1);
  });

  it('signing out: disableAutoSelect when Google’s script is on the page', async () => {
    const api = Object.assign(google(), { disableAutoSelect: vi.fn() });
    const gis = googleIdentityServices('client-id')!;
    gis.disableAutoSelect(); // not started here: Google's script is the page's anyway
    expect(api.disableAutoSelect).toHaveBeenCalledTimes(1);
  });

  it('nonceOf reads the claim of a JWT and nothing else; sha256Hex is the hex digest', async () => {
    expect(nonceOf(jwt({ nonce: 'abc', sub: '1' }))).toBe('abc');
    expect(nonceOf('not-a-jwt')).toBeNull();
    expect(nonceOf(jwt({ sub: '1' }))).toBeNull();
    expect(await sha256Hex('abc')).toBe('ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad');
  });
});
