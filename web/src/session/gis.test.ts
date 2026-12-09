// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from 'vitest';
import '../test/dom';
import { googleIdentityServices, LOAD_TIMEOUT_MS, nonceOf } from './gis';

/*
 * Google Identity Services on the landing (user decision 2026-12-09): Google's button with the browser's own account chooser
 * (FedCM button flow), personalised where Google can, never signing in without a press; a credential counts once, with this
 * button's nonce.
 */
const b64 = (o: unknown) => btoa(JSON.stringify(o)).replace(/=+$/, '').replace(/\+/g, '-').replace(/\//g, '_');
const jwt = (claims: Record<string, unknown>) => `${b64({ alg: 'RS256' })}.${b64(claims)}.sig`;

function fakeGoogle(o: { sized?: boolean } = {}) {
  const calls = { init: [] as Record<string, unknown>[], rendered: [] as Record<string, unknown>[] };
  const id = {
    initialize(config: Record<string, unknown>) { calls.init.push(config); },
    renderButton(el: HTMLElement, options: Record<string, unknown>) {
      calls.rendered.push(options);
      const frame = document.createElement('iframe');
      // jsdom has no layout: Google's frame "sizes itself" when told to.
      Object.defineProperty(frame, 'offsetHeight', { value: o.sized === false ? 0 : 44 });
      Object.defineProperty(frame, 'offsetWidth', { value: o.sized === false ? 0 : 320 });
      el.append(frame);
    },
  };
  (window as unknown as { google: unknown }).google = { accounts: { id } };
  return calls;
}

afterEach(() => {
  vi.useRealTimers();
  delete (window as { google?: unknown }).google;
  document.body.replaceChildren();
  document.head.querySelectorAll('script').forEach((el) => el.remove());
});

describe('Google’s button on the landing', () => {
  it('starts with the FedCM button flow, a fresh nonce, no automatic sign-in and no One Tap', async () => {
    const calls = fakeGoogle();
    const gis = googleIdentityServices('client-1')!;
    expect(await gis.start(() => {})).toBe(true);
    const [config] = calls.init;
    expect(config).toMatchObject({ client_id: 'client-1', context: 'signin', ux_mode: 'popup', auto_select: false, use_fedcm_for_button: true, button_auto_select: false });
    expect(config.nonce).toMatch(/^[0-9a-f]{64}$/);
    expect(config).not.toHaveProperty('use_fedcm_for_prompt');
  });

  it('draws Google’s white pill, “continue with”, in the page’s language and width (200–400 px); shows only once Google sized it', async () => {
    const calls = fakeGoogle();
    const gis = googleIdentityServices('client-1', { renderTimeoutMs: 50 })!;
    await gis.start(() => {});
    const el = document.body.appendChild(document.createElement('div'));
    expect(await gis.renderButton(el, { theme: 'outline', lang: 'ko', width: 120 })).toBe(true);
    expect(calls.rendered[0]).toMatchObject({ type: 'standard', size: 'large', text: 'continue_with', shape: 'pill', theme: 'outline', locale: 'ko', width: 200 });
    await gis.renderButton(el, { theme: 'outline', lang: 'zh-Hans', width: 999 });
    expect(calls.rendered[1]).toMatchObject({ locale: 'zh_CN', width: 400 });
    fakeGoogle({ sized: false });
    const refused = googleIdentityServices('client-1', { renderTimeoutMs: 50 })!;
    await refused.start(() => {});
    expect(await refused.renderButton(document.body.appendChild(document.createElement('div')), { theme: 'outline', lang: 'en', width: 300 })).toBe(false);
  });

  it('a credential counts once, only with this button’s nonce; taken, the button stays as it is until the sign-in ends here', async () => {
    const calls = fakeGoogle();
    const gis = googleIdentityServices('client-1', { renderTimeoutMs: 50 })!;
    await gis.start(() => {});
    const el = document.body.appendChild(document.createElement('div'));
    await gis.renderButton(el, { theme: 'outline', lang: 'ko', width: 300 });
    const first = calls.init[0].nonce as string;
    const credential = jwt({ nonce: first });
    expect(nonceOf(credential)).toBe(first);
    expect(gis.takeNonce(credential)).toBe(true);
    // On its way to the app or the sign-up step: not redrawn (no new frame, no new request to Google).
    expect(calls.init).toHaveLength(1);
    expect(calls.rendered).toHaveLength(1);
    expect(gis.takeNonce(credential)).toBe(false); // the same credential again: refused, and the button gets a new nonce
    expect(calls.init).toHaveLength(2);
    expect(calls.init[1].nonce).not.toBe(first);
    expect(calls.rendered).toHaveLength(2);
    gis.renew(); // a nonce not taken yet: nothing to renew
    expect(calls.init).toHaveLength(2);
    expect(gis.takeNonce(jwt({ nonce: 'other' }))).toBe(false);
    expect(gis.takeNonce('not-a-jwt')).toBe(false);
    expect(calls.init).toHaveLength(4);
  });

  it('the sign-in ended on this page after a taken credential: a new nonce, the button redrawn; the old credential still refused', async () => {
    const calls = fakeGoogle();
    const gis = googleIdentityServices('client-1', { renderTimeoutMs: 50 })!;
    await gis.start(() => {});
    await gis.renderButton(document.body.appendChild(document.createElement('div')), { theme: 'outline', lang: 'ko', width: 300 });
    const credential = jwt({ nonce: calls.init[0].nonce });
    expect(gis.takeNonce(credential)).toBe(true);
    gis.renew();
    expect(calls.init).toHaveLength(2);
    expect(calls.rendered).toHaveLength(2);
    expect(gis.takeNonce(credential)).toBe(false);
    expect(gis.takeNonce(jwt({ nonce: calls.init[2].nonce }))).toBe(true);
  });

  it('nothing without a client ID', () => {
    expect(googleIdentityServices('')).toBeNull();
  });
});

/*
 * Google's script: added once and shared while it loads; a failure (blocked, offline) or no answer in 8 s gives up for now — the
 * element goes, and a later start adds a fresh one.
 */
describe('loading Google’s script', () => {
  const scripts = () => [...document.head.querySelectorAll<HTMLScriptElement>('script')];
  const settle = () => new Promise((r) => setTimeout(r, 0));

  it('one script from Google, shared by callers meanwhile; GIS starts once it loaded', async () => {
    const a = googleIdentityServices('client-1')!;
    const b = googleIdentityServices('client-1')!;
    const started = [a.start(() => {}), b.start(() => {})];
    await settle();
    expect(scripts().map((el) => [el.src, el.async])).toEqual([['https://accounts.google.com/gsi/client', true]]);
    const calls = fakeGoogle();
    scripts()[0].dispatchEvent(new Event('load'));
    expect(await Promise.all(started)).toEqual([true, true]);
    expect(calls.init).toHaveLength(2);
  });

  it('a script that fails to load: not started, the element gone; the next start tries again and works', async () => {
    const gis = googleIdentityServices('client-1')!;
    const first = gis.start(() => {});
    await settle();
    scripts()[0].dispatchEvent(new Event('error'));
    expect(await first).toBe(false);
    expect(scripts()).toHaveLength(0);
    const again = gis.start(() => {});
    await settle();
    expect(scripts()).toHaveLength(1);
    fakeGoogle();
    scripts()[0].dispatchEvent(new Event('load'));
    expect(await again).toBe(true);
  });

  it('loaded, but no GIS in it: not started, the element gone; the next start tries again', async () => {
    vi.useFakeTimers();
    const gis = googleIdentityServices('client-1')!;
    const first = gis.start(() => {});
    await vi.advanceTimersByTimeAsync(0);
    scripts()[0].dispatchEvent(new Event('load'));
    expect(await first).toBe(false);
    expect(scripts()).toHaveLength(0);
    expect(vi.getTimerCount()).toBe(0); // the 8 s timer cleared too
    const again = gis.start(() => {});
    await vi.advanceTimersByTimeAsync(0);
    expect(scripts()).toHaveLength(1); // a fresh one
    scripts()[0].dispatchEvent(new Event('error'));
    expect(await again).toBe(false);
  });

  it('no answer in 8 s: given up (the element gone); the next start tries again', async () => {
    vi.useFakeTimers();
    const gis = googleIdentityServices('client-1')!;
    const first = gis.start(() => {});
    await vi.advanceTimersByTimeAsync(LOAD_TIMEOUT_MS - 1);
    expect(scripts()).toHaveLength(1);
    await vi.advanceTimersByTimeAsync(1);
    expect(await first).toBe(false);
    expect(scripts()).toHaveLength(0);
    const again = gis.start(() => {});
    await vi.advanceTimersByTimeAsync(0);
    expect(scripts()).toHaveLength(1);
    fakeGoogle();
    scripts()[0].dispatchEvent(new Event('load'));
    expect(await again).toBe(true);
  });
});
