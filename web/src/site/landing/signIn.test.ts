// @vitest-environment jsdom
import { act } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { execFileSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import type { GisButtonOptions, GisPort } from '../../session/gis';
import { SignInError, type GoogleAccount } from '../../session/googleSignIn';
import { sessionHint } from '../../session/sessionHint';
import { resetLandingSignIn, takeLandingSignIn } from '../../session/webSignIn';
import { backend, USER_ID, type BackendOptions } from '../../test/backend';
import '../../test/dom';
import { APP_HOME, startGoogleButton, WELCOME_WAIT_MS, type LandingSignInDeps } from './signIn';

/*
 * The landing's Google button (user decision 2026-12-09): Google's credential → Firebase → `POST /sessions/web` → the app, the
 * same session as the sign-in page makes; a Google account without Larmu gets the sign-up step in a dialog here.
 */
/**
 * The landing as the build writes it (scripts/site-pages.mjs). Rendered by Node itself: the build script reads its files next to
 * it, which this jsdom test's module URLs do not allow.
 */
const SITE_PAGES = fileURLToPath(new URL('../../../scripts/site-pages.mjs', 'file://' + __filename));
const pages = new Map<string, string>();
const landingHtml = (lang: string) => pages.get(lang) ?? pages.set(lang, execFileSync(process.execPath, ['--input-type=module', '-e',
  `import { renderSitePage } from ${JSON.stringify(SITE_PAGES)}; process.stdout.write(renderSitePage('landing', ${JSON.stringify(lang)}, { landingGis: true }));`],
{ encoding: 'utf8' })).get(lang)!;

function landing(lang = 'ko') {
  const page = new DOMParser().parseFromString(landingHtml(lang), 'text/html');
  document.documentElement.lang = lang;
  const root = document.importNode(page.querySelector('.lp-gsi')!, true) as HTMLElement;
  document.body.append(root);
  return root;
}

function fakeGis(o: { start?: boolean; shows?: boolean; nonce?: boolean } = {}) {
  const seen = { rendered: [] as GisButtonOptions[], taken: [] as string[], renewed: 0 };
  let callback: ((c: string) => void) | null = null;
  const port: GisPort = {
    async start(onCredential) { callback = onCredential; return o.start ?? true; },
    renderButton(el, options) {
      seen.rendered.push(options);
      el.replaceChildren(Object.assign(document.createElement('span'), { textContent: 'google-button' }));
      return Promise.resolve(o.shows ?? true);
    },
    takeNonce(credential) { seen.taken.push(credential); return o.nonce ?? true; },
    renew() { seen.renewed++; },
  };
  return { port, seen, credential: (c = 'google-credential') => act(async () => { callback?.(c); await new Promise((r) => setTimeout(r, 0)); }) };
}

function setUp(o: { gis?: ReturnType<typeof fakeGis>; backend?: BackendOptions; fromGoogle?: () => Promise<GoogleAccount>; probe?: 'in' | 'out' | 'unknown';
  hold?: (path: string) => Promise<void> | undefined } = {}) {
  const root = landing();
  const gis = o.gis ?? fakeGis();
  const b = backend({ signedIn: false, ...o.backend });
  const went: string[] = [];
  const told: unknown[] = [];
  const deps: LandingSignInDeps = {
    gis: gis.port,
    fromGoogle: o.fromGoogle ?? (async () => ({ idToken: 'firebase-token', displayName: '김지민' })),
    probe: async () => o.probe ?? 'out',
    go: (path) => went.push(path),
    // [hold]: an answer the test lets through later (a request still on its way).
    fetch: async (input, init) => { await o.hold?.(new URL(String(input), 'http://x').pathname); return b.fetcher(input, init); },
    channel: () => ({ postMessage: (m) => told.push(m), close() {} }),
  };
  return { root, gis, b, went, told, deps, start: () => startGoogleButton(root, 'ko', deps) };
}
const note = (root: HTMLElement) => root.querySelector('.lp-gsi-note');
/** The block's waiting state (signIn.ts setGsiWaiting): `data-wait`, `aria-hidden`, `inert`, and never `hidden`. */
const waiting = (root: HTMLElement) => ({ wait: root.hasAttribute('data-wait'), ariaHidden: root.getAttribute('aria-hidden'), inert: root.hasAttribute('inert'), hidden: root.hidden });
const posts = (b: ReturnType<typeof backend>, path: string) => b.seen.filter((r) => r.path === path && r.method === 'POST');

beforeEach(() => { sessionStorage.clear(); localStorage.clear(); resetLandingSignIn(); });
afterEach(() => { vi.restoreAllMocks(); document.body.replaceChildren(); });
/** The app opens once other accounts' data here is gone (welcomeAccount, at most 1.5 s). */
const opened = (went: string[]) => vi.waitFor(() => expect(went).toEqual([APP_HOME]));

describe('the landing’s Google button', () => {
  it('shows once Google drew it: the free plan’s limit right before it, Google’s white pill in the page’s language', async () => {
    const s = setUp();
    // Waiting in its place from the start (landing.css: laid out but transparent, not gone or visibility: hidden — Google sizes
    // its button only where it can be seen), unannounced and out of reach; so showing it moves nothing.
    expect(waiting(s.root)).toEqual({ wait: true, ariaHidden: 'true', inert: true, hidden: false });
    expect(await s.start()).toBe(true);
    expect(waiting(s.root)).toEqual({ wait: false, ariaHidden: null, inert: false, hidden: false });
    expect(s.gis.seen.rendered[0]).toMatchObject({ theme: 'outline', lang: 'ko' });
    const children = [...s.root.children].map((c) => c.className);
    expect(children.indexOf('lp-gsi-limit')).toBeLessThan(children.indexOf('lp-gsi-slot'));
    expect(s.root.querySelector('.lp-gsi-limit')?.textContent).toContain('1곳');
  });

  it('stays unseen in its kept place when GIS cannot start or Google draws nothing (the page’s sign-in links stay)', async () => {
    const off = setUp({ gis: fakeGis({ start: false }) });
    expect(await off.start()).toBe(false);
    expect(waiting(off.root)).toEqual({ wait: true, ariaHidden: 'true', inert: true, hidden: false }); // the place is kept: the hero does not move back
    document.body.replaceChildren();
    const s = setUp({ gis: fakeGis({ shows: false }) });
    expect(await s.start()).toBe(false);
    expect(waiting(s.root)).toEqual({ wait: true, ariaHidden: 'true', inert: true, hidden: false });
  });

  it('a credential: Firebase, one session request, every tab told, the app told what the answer knew, then the app', async () => {
    const s = setUp({ backend: { webSession: { replaced: [{ deviceName: 'Chrome · Windows', wasRinging: true }] } } });
    await s.start();
    await s.gis.credential();
    expect(posts(s.b, '/sessions/web')).toHaveLength(1);
    expect(posts(s.b, '/sessions/web')[0].body).toMatchObject({ idToken: 'firebase-token' });
    await opened(s.went);
    expect(sessionHint()).toBe('in');
    expect(s.told).toEqual([{ type: 'signedIn', userId: expect.any(String) }]);
    expect(takeLandingSignIn()).toMatchObject({ replaced: { names: ['Chrome · Windows'], count: 1, ringing: true }, signedUp: false });
    expect(JSON.stringify(sessionStorage)).not.toContain('firebase-token'); // never a token
  });

  it('a credential not made for this button (its nonce): no sign-in, said so', async () => {
    const s = setUp({ gis: fakeGis({ nonce: false }) });
    await s.start();
    await s.gis.credential();
    expect(s.b.seen).toHaveLength(0);
    expect(note(s.root)?.textContent).toBe('로그인하지 못했어요. 잠시 뒤 다시 시도하세요.');
    expect(note(s.root)?.getAttribute('role')).toBe('alert');
  });

  it('signed in meanwhile (another tab): that session, nothing sent', async () => {
    const s = setUp({ probe: 'in' });
    await s.start();
    await s.gis.credential();
    expect(posts(s.b, '/sessions/web')).toHaveLength(0);
    expect(s.went).toEqual([APP_HOME]);
  });

  it('Firebase or the server refusing: one line, the button again', async () => {
    const s = setUp({ fromGoogle: async () => { throw new SignInError('network'); } });
    await s.start();
    await s.gis.credential();
    expect(note(s.root)?.textContent).toBe('로그인하려면 연결이 필요해요');
    expect(s.root.hasAttribute('data-busy')).toBe(false);
    document.body.replaceChildren();
    const t = setUp({ backend: { handle: (r) => (r.path === '/sessions/web' ? { status: 403, body: { code: 'ACCOUNT_DELETION_PENDING', messageKey: 'x', requestId: 'r' } } : undefined) } });
    await t.start();
    await t.gis.credential();
    expect(note(t.root)?.textContent).toBe('이 계정은 삭제 중이라 로그인할 수 없어요.');
    expect(t.went).toEqual([]);
  });
});

describe('the landing’s Google button: one sign-in at a time, and the tab that made it', () => {
  it('a second credential while one is answered is not taken (one Firebase sign-in, one session request)', async () => {
    let answer: (a: GoogleAccount) => void = () => {};
    const s = setUp({ fromGoogle: () => new Promise((r) => { answer = r; }) });
    await s.start();
    await s.gis.credential('first');
    expect(s.root.getAttribute('data-busy')).toBe('');
    expect(s.root.querySelector('.lp-gsi-slot')!.hasAttribute('inert')).toBe(true);
    await s.gis.credential('second');
    expect(s.gis.seen.taken).toEqual(['first']); // the second's nonce is not even looked at
    await act(async () => { answer({ idToken: 'firebase-token', displayName: '김지민' }); });
    await opened(s.went);
    expect(posts(s.b, '/sessions/web')).toHaveLength(1);
  });

  it('a sign-in that ends on this page gives the button a new nonce; one on its way to the app does not', async () => {
    const s = setUp({ fromGoogle: async () => { throw new SignInError('failed'); } });
    await s.start();
    await s.gis.credential();
    expect(s.gis.seen.renewed).toBe(1);
    document.body.replaceChildren();
    const t = setUp();
    await t.start();
    await t.gis.credential();
    await opened(t.went);
    expect(t.gis.seen.renewed).toBe(0);
  });

  it('the wait for the welcome step is cleared once it ends first (no timer left behind)', async () => {
    const set = vi.spyOn(globalThis, 'setTimeout');
    const clear = vi.spyOn(globalThis, 'clearTimeout');
    const s = setUp();
    await s.start();
    await s.gis.credential();
    await opened(s.went);
    const wait = set.mock.calls.findIndex(([, ms]) => ms === WELCOME_WAIT_MS);
    expect(wait).toBeGreaterThanOrEqual(0);
    expect(clear).toHaveBeenCalledWith(set.mock.results[wait].value);
  });

  it('other accounts’ data here goes before the app opens — also when the app cannot be told (session storage refused)', async () => {
    localStorage.setItem('larmu.ring.on.someone-else', '1');
    localStorage.setItem(`larmu.ring.on.${USER_ID}`, '1');
    localStorage.setItem('larmu.ownerSeen.someone-else.g1', '1');
    const setItem = Storage.prototype.setItem;
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(function (this: Storage, key: string, value: string) {
      if (this === sessionStorage) throw new DOMException('refused', 'SecurityError'); // localStorage as usual
      setItem.call(this, key, value);
    });
    const s = setUp();
    await s.start();
    await s.gis.credential();
    await opened(s.went);
    expect(sessionStorage.getItem('larmu:landingSignIn')).toBeNull(); // nothing handed over
    expect(localStorage.getItem('larmu.ring.on.someone-else')).toBeNull();
    expect(localStorage.getItem('larmu.ownerSeen.someone-else.g1')).toBeNull();
    expect(localStorage.getItem(`larmu.ring.on.${USER_ID}`)).toBe('1');
  });
});

describe('sign-up on the landing (a Google account without Larmu)', () => {
  const dialog = () => document.querySelector<HTMLDialogElement>('dialog.lp-signup');
  const field = () => dialog()!.querySelector<HTMLInputElement>('input')!;
  const create = async () => {
    await act(async () => { dialog()!.querySelector('form')!.dispatchEvent(new Event('submit', { cancelable: true })); await new Promise((r) => setTimeout(r, 0)); });
  };

  it('the name step in a dialog (the Google name), then the account and the session with the same token; the app says so', async () => {
    const s = setUp({ backend: { enrolled: false } });
    await s.start();
    await s.gis.credential();
    expect(dialog()?.hasAttribute('open')).toBe(true);
    expect(field().value).toBe('김지민');
    expect(dialog()!.textContent).toContain('계정을 만들면 이용약관과 개인정보처리방침에 동의하는 거예요.');
    expect([...dialog()!.querySelectorAll('a')].map((a) => [a.getAttribute('href'), a.target])).toEqual([['/terms/', '_blank'], ['/privacy/', '_blank']]);
    field().value = '새 이름';
    await create();
    expect(posts(s.b, '/account/enroll')).toHaveLength(1);
    expect(posts(s.b, '/account/enroll')[0].body).toMatchObject({ idToken: 'firebase-token', displayName: '새 이름', termsVersion: expect.any(String), uiLanguage: 'ko' });
    expect(posts(s.b, '/sessions/web')).toHaveLength(2); // the first said “no account”, then the one after the sign-up
    await opened(s.went);
    expect(takeLandingSignIn()).toMatchObject({ signedUp: true });
  });

  it('an empty or invalid name is said in the dialog; nothing sent', async () => {
    const s = setUp({ backend: { enrolled: false } });
    await s.start();
    await s.gis.credential();
    field().value = '  ';
    await create();
    expect(dialog()!.querySelector('[role="alert"]')?.textContent).toBe('표시 이름을 입력해 주세요');
    field().value = 'x'.repeat(41);
    await create();
    expect(dialog()!.querySelector('[role="alert"]')?.textContent).toBe('1~40자로, 줄바꿈 같은 제어 문자 없이 입력해 주세요.');
    expect(posts(s.b, '/account/enroll')).toHaveLength(0);
  });

  it('cancel: the dialog goes with the token, nothing made; the button rests until then', async () => {
    const s = setUp({ backend: { enrolled: false } });
    await s.start();
    await s.gis.credential();
    expect(s.root.hasAttribute('data-busy')).toBe(true); // the dialog is open: the button behind it takes nothing
    expect(s.gis.seen.renewed).toBe(0);
    await act(async () => { dialog()!.querySelector<HTMLButtonElement>('.lp-signup-cancel')!.click(); });
    expect(dialog()).toBeNull();
    expect(s.root.hasAttribute('data-busy')).toBe(false);
    expect(s.root.querySelector('.lp-gsi-slot')!.hasAttribute('inert')).toBe(false);
    expect(s.gis.seen.renewed).toBe(1);
    expect(posts(s.b, '/account/enroll')).toHaveLength(0);
    expect(s.went).toEqual([]);
  });

  it('a credential while the dialog is open is not taken; after it closed, one is', async () => {
    const s = setUp({ backend: { enrolled: false } });
    await s.start();
    await s.gis.credential('first');
    await s.gis.credential('second');
    expect(s.gis.seen.taken).toEqual(['first']);
    expect(document.querySelectorAll('dialog.lp-signup')).toHaveLength(1);
    expect(posts(s.b, '/sessions/web')).toHaveLength(1);
    await act(async () => { dialog()!.querySelector<HTMLButtonElement>('.lp-signup-cancel')!.click(); });
    await s.gis.credential('third');
    expect(s.gis.seen.taken).toEqual(['first', 'third']);
    expect(dialog()).not.toBeNull();
  });

  it('aria: the name field invalid as `true` while a problem is said (gone once typed); the create button busy as `true` while it works', async () => {
    let release: () => void = () => {};
    const gate = new Promise<void>((r) => { release = r; });
    const s = setUp({ backend: { enrolled: false }, hold: (path) => (path.endsWith('/account/enroll') ? gate : undefined) });
    await s.start();
    await s.gis.credential();
    field().value = '';
    await create();
    expect(field().getAttribute('aria-invalid')).toBe('true');
    await act(async () => { field().dispatchEvent(new Event('input')); });
    expect(field().hasAttribute('aria-invalid')).toBe(false);
    field().value = '새 이름';
    const button = dialog()!.querySelector<HTMLButtonElement>('.lp-signup-create')!;
    expect(button.hasAttribute('aria-busy')).toBe(false);
    await create();
    expect(button.getAttribute('aria-busy')).toBe('true');
    expect(button.disabled).toBe(true);
    expect(button.textContent).toBe('만드는 중…');
    await act(async () => { release(); });
    await opened(s.went);
  });

  it.each([
    ['401 (the Google sign-in ran out)', 401, 'UNAUTHENTICATED', 'Google 확인이 오래됐어요. 다시 로그인해 주세요.'],
    ['ACCOUNT_DELETION_PENDING', 409, 'ACCOUNT_DELETION_PENDING', '이 계정은 삭제 중이라 로그인할 수 없어요.'],
    ['another refusal', 500, 'INTERNAL', '로그인하지 못했어요. 잠시 뒤 다시 시도하세요.'],
  ])('enroll refused, %s: the dialog goes with its token, the reason said under the button, the button free', async (_name, status, code, line) => {
    const s = setUp({ backend: { enrolled: false, handle: (r) => (r.path === '/account/enroll' ? { status, body: { code, messageKey: 'x', requestId: 'r' } } : undefined) } });
    await s.start();
    await s.gis.credential();
    field().value = '새 이름';
    await create();
    expect(dialog()).toBeNull();
    expect(note(s.root)?.textContent).toBe(line);
    expect(s.root.hasAttribute('data-busy')).toBe(false);
    expect(s.went).toEqual([]);
  });

  it('enroll refused for the name (INVALID_DISPLAY_NAME): said in the dialog, which stays with its token; the next try works', async () => {
    let refuse = true;
    const s = setUp({ backend: { enrolled: false, handle: (r) => (r.path === '/account/enroll' && refuse
      ? { status: 400, body: { code: 'INVALID_DISPLAY_NAME', messageKey: 'x', requestId: 'r' } } : undefined) } });
    await s.start();
    await s.gis.credential();
    field().value = '새 이름';
    await create();
    expect(dialog()).not.toBeNull();
    expect(dialog()!.querySelector('[role="alert"]')?.textContent).toBe('1~40자로, 줄바꿈 같은 제어 문자 없이 입력해 주세요.');
    expect(field().getAttribute('aria-invalid')).toBe('true');
    expect(dialog()!.querySelector<HTMLButtonElement>('.lp-signup-create')!.disabled).toBe(false);
    refuse = false;
    await create();
    await opened(s.went);
    expect(posts(s.b, '/account/enroll')).toHaveLength(2);
    expect(posts(s.b, '/account/enroll')[1].body).toMatchObject({ idToken: 'firebase-token' });
  });

  it('the account made, but its session refused: the dialog goes, said under the button, the app not opened', async () => {
    let enrolled = false;
    const s = setUp({ backend: { enrolled: false, handle: (r) => {
      if (r.path === '/account/enroll') { enrolled = true; return undefined; }
      return r.path === '/sessions/web' && enrolled ? { status: 403, body: { code: 'ACCOUNT_DELETION_PENDING', messageKey: 'x', requestId: 'r' } } : undefined;
    } } });
    await s.start();
    await s.gis.credential();
    field().value = '새 이름';
    await create();
    expect(dialog()).toBeNull();
    expect(note(s.root)?.textContent).toBe('이 계정은 삭제 중이라 로그인할 수 없어요.');
    expect(s.root.hasAttribute('data-busy')).toBe(false);
    expect(s.went).toEqual([]);
    expect(takeLandingSignIn()).toBeNull();
  });
});
