// @vitest-environment jsdom
import { afterEach, describe, expect, it } from 'vitest';
import '../test/dom';
import { googleIdentityServices, nonceOf } from './gis';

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

afterEach(() => { delete (window as { google?: unknown }).google; document.body.replaceChildren(); });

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

  it('a credential counts once, only with this button’s nonce; a new nonce is drawn (and the button redrawn) at once', async () => {
    const calls = fakeGoogle();
    const gis = googleIdentityServices('client-1', { renderTimeoutMs: 50 })!;
    await gis.start(() => {});
    const el = document.body.appendChild(document.createElement('div'));
    await gis.renderButton(el, { theme: 'outline', lang: 'ko', width: 300 });
    const first = calls.init[0].nonce as string;
    const credential = jwt({ nonce: first });
    expect(nonceOf(credential)).toBe(first);
    expect(gis.takeNonce(credential)).toBe(true);
    expect(calls.init).toHaveLength(2);
    expect(calls.init[1].nonce).not.toBe(first);
    expect(calls.rendered).toHaveLength(2);
    expect(gis.takeNonce(credential)).toBe(false); // the same credential again
    expect(gis.takeNonce(jwt({ nonce: 'other' }))).toBe(false);
    expect(gis.takeNonce('not-a-jwt')).toBe(false);
  });

  it('nothing without a client ID', () => {
    expect(googleIdentityServices('')).toBeNull();
  });
});
