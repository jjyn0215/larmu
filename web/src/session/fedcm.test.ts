// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import '../test/dom';
import { readPref, writePref } from '../platform/prefs';
import { BROKEN_FOR_MS, chooserSkippedHere, chromiumMajor, FEDCM_ACTIVE_CONFIG, fedCmBroken, fedCmFailureOf, fedCmMissed, fedCmMissedRecently,
  fedCmOffUntil, forgetChooserSkip, googleFedCm, idTokenOf, MISS_WINDOW_MS, missesCounted, QUICK_MS, skipChooserHere } from './fedcm';

/*
 * The browser's own Google account chooser behind our button (user decision 2026-12-09): asked the way GIS's own FedCM button
 * flow asks (gsi/client, 2026-12-09), inside the press. Closed (or not shown: `NetworkError`, `NotAllowedError`, the browser does
 * not tell them apart) is a sign-in not finished — no week (operations 2026-12-09, Chrome 158). The week (and Google's page at
 * once) only when certainly broken: an answer this page cannot read, a request the browser no longer takes, or not shown twice in
 * a row in this browser (refused sooner than [QUICK_MS] without the page losing focus, within [MISS_WINDOW_MS]) — counted on a
 * desktop only, where the page's focus tells of the chooser (orchestrator decision 2026-12-09).
 */
const b64 = (o: unknown) => btoa(JSON.stringify(o)).replace(/=+$/, '').replace(/\+/g, '-').replace(/\//g, '_');
const jwt = (claims: Record<string, unknown>) => `${b64({ alg: 'RS256' })}.${b64(claims)}.sig`;

type Asked = { identity: { context: string; mode: string; providers: Record<string, unknown>[] }; mediation: string };

/**
 * The clocks the browser's answer moves on: `after` ms between asking and the answer (both clocks), `wall` ms more on the wall
 * clock alone (set meanwhile), a blur while asking with `blur`. `t` is the wall clock of the marks, `m` the monotonic one.
 */
const clock = { t: Date.now(), m: 0 };
function browser(o: { answer?: (asked: Asked) => unknown; reject?: unknown; chromium?: string | null; secure?: boolean;
  identity?: boolean; ua?: string; offline?: boolean; after?: number; wall?: number; blur?: boolean; desktop?: boolean; mobile?: boolean } = {}) {
  const asked: Asked[] = [];
  const blurs = new Set<() => void>();
  const nav = {
    userAgent: o.ua ?? 'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36',
    userAgentData: o.chromium === null ? undefined
      : { brands: [{ brand: 'Not)A;Brand', version: '99' }, { brand: 'Chromium', version: o.chromium ?? '140' }], mobile: o.mobile ?? false },
    onLine: !o.offline,
    credentials: {
      get: async (options: unknown) => {
        asked.push(options as Asked);
        await Promise.resolve(); // the page listens before the answer
        clock.t += (o.after ?? 0) + (o.wall ?? 0);
        clock.m += o.after ?? 0;
        if (o.blur) blurs.forEach((f) => f());
        if (o.reject !== undefined) throw o.reject;
        return o.answer ? o.answer(options as Asked) : null;
      },
    },
  };
  const win = { isSecureContext: o.secure ?? true, IdentityCredential: o.identity === false ? undefined : function IdentityCredential() {},
    location: { origin: 'https://larmu.app' },
    addEventListener: (_type: 'blur', f: () => void) => { blurs.add(f); }, removeEventListener: (_type: 'blur', f: () => void) => { blurs.delete(f); },
    matchMedia: (query: string) => ({ matches: (o.desktop ?? true) && query === '(hover: hover) and (pointer: fine)' }) };
  const port = googleFedCm('client-1.apps.googleusercontent.com', { win, nav, now: () => clock.t, elapsed: () => clock.m })!;
  return { port, asked, blurs };
}
/** Google's answer as GIS reads it: `{"id_token": …}` with the request's nonce (or another). */
const googleAnswer = (nonce?: string) => (asked: Asked) =>
  ({ token: JSON.stringify({ id_token: jwt({ aud: 'client-1', nonce: nonce ?? (asked.identity.providers[0].params as { nonce: string }).nonce }) }) });

beforeEach(() => { localStorage.clear(); sessionStorage.clear(); clock.t = Date.now(); clock.m = 0; });
afterEach(() => { localStorage.clear(); sessionStorage.clear(); });
const closedError = () => new DOMException('Error retrieving a token.', 'NetworkError');
/** A week without the chooser from the injected wall clock. */
const offAWeek = (from = clock.t) => expect(fedCmOffUntil(clock.t)).toBe(from + BROKEN_FOR_MS);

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
    offAWeek();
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
    offAWeek();
    expect(port.available()).toBe(false);
  });

  it('closed (Chrome 158: NetworkError “Error retrieving a token.” after a person closes it): closed, no week, no note', async () => {
    const { port, blurs } = browser({ reject: closedError(), after: 4_000 });
    await expect(port.request()).rejects.toMatchObject({ reason: 'closed', cause: { name: 'NetworkError' } });
    expect(fedCmOffUntil(clock.t)).toBe(0);
    expect(fedCmMissedRecently(clock.t)).toBe(false);
    expect(port.available()).toBe(true);
    expect(blurs.size).toBe(0); // the focus listener goes with the request
  });

  it.each([
    ['NetworkError', closedError],
    ['NotAllowedError', () => new DOMException('not allowed', 'NotAllowedError')],
  ])('%s not shown twice in a row (each sooner than QUICK_MS, no blur): the first a note, the second broken — a week', async (_name, error) => {
    const first = browser({ reject: error(), after: QUICK_MS - 1 });
    await expect(first.port.request()).rejects.toMatchObject({ reason: 'closed' });
    expect(fedCmOffUntil(clock.t)).toBe(0);
    expect(readPref('fedcm')).toBe(`miss2:${clock.t}`);
    clock.t += 60 * 60_000; // another tab an hour later
    const second = browser({ reject: error(), after: 10 });
    await expect(second.port.request()).rejects.toMatchObject({ reason: 'broken' });
    offAWeek();
    expect(second.port.available()).toBe(false);
  });

  it('the chain breaks: a refusal seen (blur, or late) or a sign-in between clears the note; a day apart is not in a row', async () => {
    const quick = () => browser({ reject: closedError(), after: 10 });
    await expect(quick().port.request()).rejects.toMatchObject({ reason: 'closed' });
    // The page lost focus while asking (the chooser was shown), then closed quickly: seen.
    await expect(browser({ reject: closedError(), after: 10, blur: true }).port.request()).rejects.toMatchObject({ reason: 'closed' });
    expect(readPref('fedcm')).toBeNull();
    await expect(quick().port.request()).rejects.toMatchObject({ reason: 'closed' });
    // Late (a person closing it): seen.
    await expect(browser({ reject: closedError(), after: QUICK_MS }).port.request()).rejects.toMatchObject({ reason: 'closed' });
    expect(readPref('fedcm')).toBeNull();
    await expect(quick().port.request()).rejects.toMatchObject({ reason: 'closed' });
    // A sign-in through the chooser.
    await browser({ answer: googleAnswer() }).port.request();
    expect(readPref('fedcm')).toBeNull();
    await expect(quick().port.request()).rejects.toMatchObject({ reason: 'closed' });
    clock.t += MISS_WINDOW_MS + 1;
    await expect(quick().port.request()).rejects.toMatchObject({ reason: 'closed' });
    expect(fedCmOffUntil(clock.t)).toBe(0);
    // An abort or being offline neither adds nor breaks the chain.
    await expect(browser({ reject: new DOMException('aborted', 'AbortError'), after: 10 }).port.request()).rejects.toMatchObject({ reason: 'closed' });
    await expect(browser({ reject: closedError(), after: 10, offline: true }).port.request()).rejects.toMatchObject({ reason: 'network' });
    expect(readPref('fedcm')).toBe(`miss2:${clock.t - 20}`);
    expect(fedCmOffUntil(clock.t)).toBe(0);
  });

  it('a chooser seen breaks the chain whatever the refusal: Google’s own error (shown in it), or any refusal while the page lost focus', async () => {
    const quick = () => browser({ reject: closedError(), after: 10 });
    const google = () => Object.assign(new Error('access_denied'), { name: 'IdentityCredentialError' });
    await expect(quick().port.request()).rejects.toMatchObject({ reason: 'closed' });
    await expect(browser({ reject: google(), after: 10 }).port.request()).rejects.toMatchObject({ reason: 'failed' });
    expect(readPref('fedcm')).toBeNull();
    await expect(quick().port.request()).rejects.toMatchObject({ reason: 'closed' });
    await expect(browser({ reject: new Error('odd'), after: 10, blur: true }).port.request()).rejects.toMatchObject({ reason: 'failed' });
    expect(readPref('fedcm')).toBeNull();
    await expect(quick().port.request()).rejects.toMatchObject({ reason: 'closed' });
    await expect(browser({ reject: new DOMException('aborted', 'AbortError'), after: 10, blur: true }).port.request()).rejects.toMatchObject({ reason: 'closed' });
    expect(readPref('fedcm')).toBeNull();
    // Another refusal without focus lost says nothing of the chooser: the note stays.
    await expect(quick().port.request()).rejects.toMatchObject({ reason: 'closed' });
    await expect(browser({ reject: new Error('odd'), after: 10 }).port.request()).rejects.toMatchObject({ reason: 'failed' });
    expect(readPref('fedcm')).toBe(`miss2:${clock.t - 10}`);
  });

  it('“sooner than QUICK_MS” is on the monotonic clock: a wall clock set meanwhile neither hides nor makes a quick refusal', async () => {
    // Quick on the monotonic clock while the wall clock jumps two hours: still not seen, noted at the wall clock's time.
    await expect(browser({ reject: closedError(), after: 10, wall: 2 * 60 * 60_000 }).port.request()).rejects.toMatchObject({ reason: 'closed' });
    expect(readPref('fedcm')).toBe(`miss2:${clock.t}`);
    // Slow on the monotonic clock while the wall clock goes back: seen, the chain breaks.
    await expect(browser({ reject: closedError(), after: QUICK_MS, wall: -QUICK_MS - 60_000 }).port.request()).rejects.toMatchObject({ reason: 'closed' });
    expect(readPref('fedcm')).toBeNull();
  });

  it('a note never overwrites a week already marked (another tab gave up meanwhile)', async () => {
    const from = clock.t;
    fedCmBroken(from);
    const week = readPref('fedcm');
    await expect(browser({ reject: closedError(), after: 10 }).port.request()).rejects.toMatchObject({ reason: 'closed' });
    expect(readPref('fedcm')).toBe(week);
    fedCmMissed(clock.t + 1);
    expect(readPref('fedcm')).toBe(week);
    offAWeek(from);
  });

  it('the week and the asking read the injected clock, not Date.now', async () => {
    clock.t = Date.now() + 30 * 24 * 60 * 60_000; // a month ahead: a mark from Date.now's view would be too far out
    const { port } = browser({ answer: () => null });
    await expect(port.request()).rejects.toMatchObject({ reason: 'broken' });
    expect(readPref('fedcm')).toBe(`off2:${clock.t + BROKEN_FOR_MS}`);
    expect(port.available()).toBe(false);
    expect(fedCmOffUntil()).toBe(0); // Date.now's view: further than a week, not believed
  });

  it('a request the browser no longer takes (TypeError): broken, a week', async () => {
    const { port } = browser({ reject: new TypeError('bad dictionary') });
    await expect(port.request()).rejects.toMatchObject({ reason: 'broken' });
    offAWeek();
  });

  it('Google’s own error in the chooser (IdentityCredentialError) or anything else: failed, no week', async () => {
    const google = Object.assign(new Error('access_denied'), { name: 'IdentityCredentialError' });
    await expect(browser({ reject: google, after: 10 }).port.request()).rejects.toMatchObject({ reason: 'failed', cause: google });
    await expect(browser({ reject: null, after: 10 }).port.request()).rejects.toMatchObject({ reason: 'failed' });
    expect(readPref('fedcm')).toBeNull();
  });

  it('aborted: closed; offline when refused: network — neither stops the asking', async () => {
    await expect(browser({ reject: new DOMException('aborted', 'AbortError') }).port.request()).rejects.toMatchObject({ reason: 'closed' });
    await expect(browser({ reject: closedError(), offline: true }).port.request()).rejects.toMatchObject({ reason: 'network' });
    expect(fedCmOffUntil()).toBe(0);
    expect(browser().port.available()).toBe(true);
  });

  it('what a refusal means, by its kind alone (the two-in-a-row rule is the request’s)', () => {
    expect(fedCmFailureOf(new DOMException('x', 'NetworkError'), true)).toBe('closed');
    expect(fedCmFailureOf(new DOMException('x', 'NotAllowedError'), true)).toBe('closed');
    expect(fedCmFailureOf(new DOMException('x', 'AbortError'), true)).toBe('closed');
    expect(fedCmFailureOf(new DOMException('x', 'AbortError'), false)).toBe('closed');
    expect(fedCmFailureOf(new DOMException('x', 'NetworkError'), false)).toBe('network');
    expect(fedCmFailureOf(new TypeError('x'), true)).toBe('broken');
    expect(fedCmFailureOf(Object.assign(new Error('x'), { name: 'IdentityCredentialError' }), true)).toBe('failed');
    expect(fedCmFailureOf(null, true)).toBe('failed');
  });

  it('this tab only: the skip is sessionStorage, gone once a session is made', () => {
    expect(chooserSkippedHere()).toBe(false);
    skipChooserHere();
    expect(chooserSkippedHere()).toBe(true);
    expect(sessionStorage.getItem('larmu:fedcmSkip')).toBe('1');
    expect(localStorage.length).toBe(0);
    forgetChooserSkip();
    expect(chooserSkippedHere()).toBe(false);
    expect(sessionStorage.getItem('larmu:fedcmSkip')).toBeNull();
  });
});

describe('refusals not seen are counted on a desktop only', () => {
  it('a phone or tablet (no fine hovering pointer, or a mobile client hint): never a note, never a week — a line each time', async () => {
    for (const o of [{ desktop: false }, { mobile: true }]) {
      for (let i = 0; i < 3; i++) {
        await expect(browser({ ...o, reject: closedError(), after: 10 }).port.request()).rejects.toMatchObject({ reason: 'closed' });
      }
      expect(readPref('fedcm')).toBeNull();
      expect(fedCmOffUntil(clock.t)).toBe(0);
      expect(browser(o).port.available()).toBe(true);
    }
  });

  it('a phone still breaks a desktop’s note when the chooser was seen', async () => {
    await expect(browser({ reject: closedError(), after: 10 }).port.request()).rejects.toMatchObject({ reason: 'closed' });
    expect(readPref('fedcm')).toMatch(/^miss2:/);
    await expect(browser({ desktop: false, reject: closedError(), after: QUICK_MS }).port.request()).rejects.toMatchObject({ reason: 'closed' });
    expect(readPref('fedcm')).toBeNull();
  });

  it('what tells a desktop: no mobile hint, and the primary pointer fine and hovering; without matchMedia, not', () => {
    const nav = { userAgent: '' };
    const media = (matches: boolean) => ({ isSecureContext: true, location: { origin: 'x' }, matchMedia: (q: string) => ({ matches: matches && q === '(hover: hover) and (pointer: fine)' }) });
    expect(missesCounted(media(true), nav)).toBe(true);
    expect(missesCounted(media(false), nav)).toBe(false);
    expect(missesCounted(media(true), { userAgent: '', userAgentData: { mobile: true } })).toBe(false);
    expect(missesCounted({ isSecureContext: true, location: { origin: 'x' } }, nav)).toBe(false);
    expect(missesCounted({ isSecureContext: true, location: { origin: 'x' }, matchMedia: () => { throw new Error('no'); } }, nav)).toBe(false);
  });
});

describe('where the chooser is asked for', () => {
  it('Chromium 131+ with FedCM, in a secure context, until this browser gave up on it', () => {
    expect(browser().port.available()).toBe(true);
    expect(browser({ chromium: '130' }).port.available()).toBe(false);
    expect(browser({ secure: false }).port.available()).toBe(false); // the Tailscale HTTP address
    expect(browser({ identity: false }).port.available()).toBe(false); // Brave's default, Firefox, Safari
    fedCmBroken(clock.t - BROKEN_FOR_MS - 1); // a week ago: over
    expect(browser().port.available()).toBe(true);
    fedCmBroken(clock.t);
    expect(browser().port.available()).toBe(false);
  });

  it('a week at most from now: a mark further out (a clock set back, an edited value) or not a mark is not believed', () => {
    const now = clock.t;
    writePref('fedcm', `off2:${now + BROKEN_FOR_MS}`);
    expect(fedCmOffUntil(now)).toBe(now + BROKEN_FOR_MS);
    writePref('fedcm', `off2:${now + BROKEN_FOR_MS + 1}`);
    expect(fedCmOffUntil(now)).toBe(0);
    expect(browser().port.available()).toBe(true);
    writePref('fedcm', `off2:${now + 400 * 24 * 60 * 60_000}`);
    expect(fedCmOffUntil(now)).toBe(0);
    writePref('fedcm', 'off2:soon');
    expect(fedCmOffUntil(now)).toBe(0);
    // A note from the future (a clock set back) is not believed either.
    writePref('fedcm', `miss2:${now + 1}`);
    expect(fedCmMissedRecently(now)).toBe(false);
  });

  it('the first release’s mark (`off:<ms>`, written for a closed chooser too) is not read: the chooser is asked again', () => {
    const now = clock.t;
    writePref('fedcm', `off:${now + BROKEN_FOR_MS - 60_000}`);
    expect(fedCmOffUntil(now)).toBe(0);
    expect(browser().port.available()).toBe(true);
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
