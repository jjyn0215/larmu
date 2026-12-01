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
function fakeGis(o: { start?: boolean; nonce?: boolean } = {}) {
  const calls = { rendered: [] as GisButtonOptions[], prompts: 0, cancels: 0, taken: [] as string[] };
  let callback: ((c: string) => void) | null = null;
  const port: GisPort = {
    async start(onCredential) { callback = onCredential; return o.start ?? true; },
    renderButton(el, options) {
      calls.rendered.push(options);
      el.replaceChildren(Object.assign(document.createElement('span'), { textContent: 'google-button' }));
    },
    prompt() { calls.prompts++; },
    cancel() { calls.cancels++; },
    async takeNonce(credential) { calls.taken.push(credential); return o.nonce ?? true; },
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
    const gis = googleIdentityServices('client-id')!;
    await gis.start(() => {});
    const el = document.createElement('div');
    gis.renderButton(el, { theme: 'dark', locale: 'en', width: 900 });
    expect(api.renderButton).toHaveBeenLastCalledWith(el, expect.objectContaining({ type: 'standard', size: 'large', theme: 'filled_black', locale: 'en', width: 400 }));
    gis.renderButton(el, { theme: 'light', locale: 'ko', width: 120 });
    expect(api.renderButton).toHaveBeenLastCalledWith(el, expect.objectContaining({ theme: 'outline', locale: 'ko', width: 200 }));
    gis.prompt();
    expect(api.prompt).toHaveBeenCalledTimes(1);
  });

  it('nonceOf reads the claim of a JWT and nothing else; sha256Hex is the hex digest', async () => {
    expect(nonceOf(jwt({ nonce: 'abc', sub: '1' }))).toBe('abc');
    expect(nonceOf('not-a-jwt')).toBeNull();
    expect(nonceOf(jwt({ sub: '1' }))).toBeNull();
    expect(await sha256Hex('abc')).toBe('ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad');
  });
});
