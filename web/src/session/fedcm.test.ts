// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import '../test/dom';
import { writePref } from '../platform/prefs';
import { BROKEN_FOR_MS, chromiumMajor, FEDCM_ACTIVE_CONFIG, fedCmBroken, fedCmFailureOf, fedCmOffUntil, googleFedCm, idTokenOf } from './fedcm';

/*
 * The browser's own Google account chooser behind our button (user decision 2026-12-09): asked the way GIS's own FedCM button
 * flow asks (gsi/client, 2026-12-09), inside the press. Whatever does not sign in — no chooser, closed, refused, an answer this
 * page cannot read: the browser does not tell these apart — sends the caller to Google's page and stops the asking for a week;
 * only an abort and being offline do not.
 */
const b64 = (o: unknown) => btoa(JSON.stringify(o)).replace(/=+$/, '').replace(/\+/g, '-').replace(/\//g, '_');
const jwt = (claims: Record<string, unknown>) => `${b64({ alg: 'RS256' })}.${b64(claims)}.sig`;

type Asked = { identity: { context: string; mode: string; providers: Record<string, unknown>[] }; mediation: string };

function browser(o: { answer?: (asked: Asked) => unknown; reject?: unknown; chromium?: string | null; secure?: boolean;
  identity?: boolean; ua?: string; offline?: boolean } = {}) {
  const asked: Asked[] = [];
  const nav = {
    userAgent: o.ua ?? 'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36',
    userAgentData: o.chromium === null ? undefined : { brands: [{ brand: 'Not)A;Brand', version: '99' }, { brand: 'Chromium', version: o.chromium ?? '140' }] },
    onLine: !o.offline,
    credentials: {
      get: (options: unknown) => {
        asked.push(options as Asked);
        if (o.reject !== undefined) return Promise.reject(o.reject);
        return Promise.resolve(o.answer ? o.answer(options as Asked) : null);
      },
    },
  };
  const win = { isSecureContext: o.secure ?? true, IdentityCredential: o.identity === false ? undefined : function IdentityCredential() {}, location: { origin: 'https://larmu.app' } };
  const port = googleFedCm('client-1.apps.googleusercontent.com', { win, nav })!;
  return { port, asked };
}
/** Google's answer as GIS reads it: `{"id_token": …}` with the request's nonce (or another). */
const googleAnswer = (nonce?: string) => (asked: Asked) =>
  ({ token: JSON.stringify({ id_token: jwt({ aud: 'client-1', nonce: nonce ?? (asked.identity.providers[0].params as { nonce: string }).nonce }) }) });

beforeEach(() => localStorage.clear());
afterEach(() => localStorage.clear());

describe('FedCM with Google, as GIS asks', () => {
  it('asks once, at once (no await before the browser), in active mode with GIS’s config, params, fields and a fresh nonce', async () => {
    const { port, asked } = browser({ answer: googleAnswer() });
    const pending = port.request();
    expect(asked).toHaveLength(1); // the press's user activation is still there
    const token = await pending;
    const [{ identity, mediation }] = asked;
    expect(mediation).toBe('required');
    expect(identity).toMatchObject({ context: 'signin', mode: 'active' });
    const [provider] = identity.providers;
    expect(provider).toMatchObject({ configURL: FEDCM_ACTIVE_CONFIG, clientId: 'client-1.apps.googleusercontent.com', fields: ['name', 'email', 'picture'],
      params: { response_type: 'id_token', scope: 'email profile openid', ss_domain: 'https://larmu.app' } });
    expect(FEDCM_ACTIVE_CONFIG).toBe('https://accounts.google.com/gsi/fedcm/config/active.json');
    const nonce = provider.nonce as string;
    expect(nonce).toMatch(/^[0-9a-f]{64}$/);
    expect((provider.params as { nonce: string }).nonce).toBe(nonce);
    expect(token.split('.')).toHaveLength(3);
    // Each request its own nonce.
    await port.request();
    expect(asked[1].identity.providers[0].nonce).not.toBe(nonce);
  });

  it('takes a bare token too (GIS falls back to it), never a token without this request’s nonce — and then stops asking for a week', async () => {
    const bare = browser({ answer: (asked) => ({ token: jwt({ nonce: asked.identity.providers[0].nonce }) }) });
    expect(await bare.port.request()).toMatch(/\./);
    const other = browser({ answer: googleAnswer('someone-elses') });
    await expect(other.port.request()).rejects.toMatchObject({ reason: 'broken' });
    expect(fedCmOffUntil()).toBeGreaterThan(Date.now() + BROKEN_FOR_MS - 60_000);
    expect(other.port.available()).toBe(false);
  });

  it.each([
    ['resolved with null (no credential at all)', () => null],
    ['no token', () => ({})],
    ['JSON without an ID token', () => ({ token: '{"code":"x"}' })],
    ['not a token', () => ({ token: 'hello' })],
  ])('an answer this page cannot read, %s: broken, a week without the chooser', async (_name, answer) => {
    const { port } = browser({ answer });
    await expect(port.request()).rejects.toMatchObject({ reason: 'broken' });
    expect(fedCmOffUntil()).toBeGreaterThan(Date.now() + BROKEN_FOR_MS - 60_000);
    expect(port.available()).toBe(false);
  });

  it.each([
    // Chrome rejects a closed chooser and one it could not show (settings, embargo, Google's config or accounts failing) alike.
    ['NetworkError (closed, or no chooser)', new DOMException('Error retrieving a token.', 'NetworkError')],
    ['IdentityCredentialError (Google’s own error in the chooser)', Object.assign(new Error('access_denied'), { name: 'IdentityCredentialError' })],
    ['NotAllowedError (a policy or no activation)', new DOMException('not allowed', 'NotAllowedError')],
    ['TypeError (the request no longer fits the browser)', new TypeError('bad dictionary')],
  ])('refused, %s: broken, a week without the chooser — whenever it comes', async (_name, error) => {
    const { port } = browser({ reject: error });
    await expect(port.request()).rejects.toMatchObject({ reason: 'broken', cause: error });
    expect(fedCmOffUntil()).toBeGreaterThan(Date.now() + BROKEN_FOR_MS - 60_000);
  });

  it('aborted: cancelled; offline when refused: network — neither stops the asking', async () => {
    await expect(browser({ reject: new DOMException('aborted', 'AbortError') }).port.request()).rejects.toMatchObject({ reason: 'cancelled' });
    await expect(browser({ reject: new DOMException('Error retrieving a token.', 'NetworkError'), offline: true }).port.request())
      .rejects.toMatchObject({ reason: 'network' });
    expect(fedCmOffUntil()).toBe(0);
    expect(browser().port.available()).toBe(true);
  });

  it('what a refusal means, by its kind alone (no timing)', () => {
    expect(fedCmFailureOf(new DOMException('x', 'NetworkError'), true)).toBe('broken');
    expect(fedCmFailureOf(new DOMException('x', 'AbortError'), true)).toBe('cancelled');
    expect(fedCmFailureOf(new DOMException('x', 'AbortError'), false)).toBe('cancelled');
    expect(fedCmFailureOf(new DOMException('x', 'NetworkError'), false)).toBe('network');
    expect(fedCmFailureOf(null, true)).toBe('broken');
  });
});

describe('where the chooser is asked for', () => {
  it('Chromium 131+ with FedCM, in a secure context, until this browser gave up on it', () => {
    expect(browser().port.available()).toBe(true);
    expect(browser({ chromium: '130' }).port.available()).toBe(false);
    expect(browser({ secure: false }).port.available()).toBe(false); // the Tailscale HTTP address
    expect(browser({ identity: false }).port.available()).toBe(false); // Brave's default, Firefox, Safari
    fedCmBroken(Date.now() - BROKEN_FOR_MS - 1); // a week ago: over
    expect(browser().port.available()).toBe(true);
    fedCmBroken();
    expect(browser().port.available()).toBe(false);
  });

  it('a week at most from now: a mark further out (a clock set back, an edited value) or not a mark is not believed', () => {
    const now = Date.now();
    writePref('fedcm', `off:${now + BROKEN_FOR_MS}`);
    expect(fedCmOffUntil(now)).toBe(now + BROKEN_FOR_MS);
    writePref('fedcm', `off:${now + BROKEN_FOR_MS + 1}`);
    expect(fedCmOffUntil(now)).toBe(0);
    expect(browser().port.available()).toBe(true);
    writePref('fedcm', `off:${now + 400 * 24 * 60 * 60_000}`);
    expect(fedCmOffUntil(now)).toBe(0);
    writePref('fedcm', 'off:soon');
    expect(fedCmOffUntil(now)).toBe(0);
  });

  it('the Chromium version from client hints, else the user agent; none for Firefox and Safari', () => {
    expect(chromiumMajor({ userAgent: '', userAgentData: { brands: [{ brand: 'Chromium', version: '133' }] } })).toBe(133);
    expect(chromiumMajor({ userAgent: 'Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36' })).toBe(131);
    expect(chromiumMajor({ userAgent: 'Mozilla/5.0 (X11; Linux x86_64; rv:133.0) Gecko/20100101 Firefox/133.0' })).toBeNull();
    expect(chromiumMajor({ userAgent: 'Mozilla/5.0 (Macintosh) AppleWebKit/605.1.15 Version/18.1 Safari/605.1.15' })).toBeNull();
  });

  it('without a client ID there is no chooser', () => {
    expect(googleFedCm('')).toBeNull();
    expect(googleFedCm(undefined)).toBeNull();
  });

  it('reads Google’s answer as GIS does', () => {
    expect(idTokenOf({ token: '{"id_token":"a.b.c"}' })).toBe('a.b.c');
    expect(idTokenOf({ token: 'a.b.c' })).toBe('a.b.c');
    expect(idTokenOf({ token: 7 })).toBeNull();
    expect(idTokenOf(null)).toBeNull();
  });
});
