// @vitest-environment jsdom
import { act } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { execFileSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import type { GisButtonOptions, GisPort } from '../../session/gis';
import { SignInError, type GoogleAccount } from '../../session/googleSignIn';
import { sessionHint } from '../../session/sessionHint';
import { resetLandingSignIn, takeLandingSignIn } from '../../session/webSignIn';
import { backend, type BackendOptions } from '../../test/backend';
import '../../test/dom';
import { APP_HOME, startGoogleButton, type LandingSignInDeps } from './signIn';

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
  `import { renderSitePage } from ${JSON.stringify(SITE_PAGES)}; process.stdout.write(renderSitePage('landing', ${JSON.stringify(lang)}));`],
{ encoding: 'utf8' })).get(lang)!;

function landing(lang = 'ko') {
  const page = new DOMParser().parseFromString(landingHtml(lang), 'text/html');
  document.documentElement.lang = lang;
  const root = document.importNode(page.querySelector('.lp-gsi')!, true) as HTMLElement;
  document.body.append(root);
  return root;
}

function fakeGis(o: { start?: boolean; shows?: boolean; nonce?: boolean } = {}) {
  const seen = { rendered: [] as GisButtonOptions[], taken: [] as string[] };
  let callback: ((c: string) => void) | null = null;
  const port: GisPort = {
    async start(onCredential) { callback = onCredential; return o.start ?? true; },
    renderButton(el, options) {
      seen.rendered.push(options);
      el.replaceChildren(Object.assign(document.createElement('span'), { textContent: 'google-button' }));
      return Promise.resolve(o.shows ?? true);
    },
    takeNonce(credential) { seen.taken.push(credential); return o.nonce ?? true; },
  };
  return { port, seen, credential: (c = 'google-credential') => act(async () => { callback?.(c); await new Promise((r) => setTimeout(r, 0)); }) };
}

function setUp(o: { gis?: ReturnType<typeof fakeGis>; backend?: BackendOptions; fromGoogle?: () => Promise<GoogleAccount>; probe?: 'in' | 'out' | 'unknown' } = {}) {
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
    fetch: b.fetcher,
    channel: () => ({ postMessage: (m) => told.push(m), close() {} }),
  };
  return { root, gis, b, went, told, deps, start: () => startGoogleButton(root, 'ko', deps) };
}
const note = (root: HTMLElement) => root.querySelector('.lp-gsi-note');
const posts = (b: ReturnType<typeof backend>, path: string) => b.seen.filter((r) => r.path === path && r.method === 'POST');

beforeEach(() => { sessionStorage.clear(); resetLandingSignIn(); });
afterEach(() => { document.body.replaceChildren(); });

describe('the landing’s Google button', () => {
  it('shows once Google drew it: the free plan’s limit right before it, Google’s white pill in the page’s language', async () => {
    const s = setUp();
    expect(s.root.hidden).toBe(true);
    expect(await s.start()).toBe(true);
    expect(s.root.hidden).toBe(false);
    expect(s.gis.seen.rendered[0]).toMatchObject({ theme: 'outline', lang: 'ko' });
    const children = [...s.root.children].map((c) => c.className);
    expect(children.indexOf('lp-gsi-limit')).toBeLessThan(children.indexOf('lp-gsi-slot'));
    expect(s.root.querySelector('.lp-gsi-limit')?.textContent).toContain('1곳');
  });

  it('stays hidden when GIS cannot start or Google draws nothing (the page’s sign-in links stay)', async () => {
    expect(await setUp({ gis: fakeGis({ start: false }) }).start()).toBe(false);
    document.body.replaceChildren();
    const s = setUp({ gis: fakeGis({ shows: false }) });
    expect(await s.start()).toBe(false);
    expect(s.root.hidden).toBe(true);
  });

  it('a credential: Firebase, one session request, every tab told, the app told what the answer knew, then the app', async () => {
    const s = setUp({ backend: { webSession: { replaced: [{ deviceName: 'Chrome · Windows', wasRinging: true }] } } });
    await s.start();
    await s.gis.credential();
    expect(posts(s.b, '/sessions/web')).toHaveLength(1);
    expect(posts(s.b, '/sessions/web')[0].body).toMatchObject({ idToken: 'firebase-token' });
    expect(s.went).toEqual([APP_HOME]);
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
    expect(s.went).toEqual([APP_HOME]);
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

  it('cancel: the dialog goes with the token, nothing made', async () => {
    const s = setUp({ backend: { enrolled: false } });
    await s.start();
    await s.gis.credential();
    await act(async () => { dialog()!.querySelector<HTMLButtonElement>('.lp-signup-cancel')!.click(); });
    expect(dialog()).toBeNull();
    expect(posts(s.b, '/account/enroll')).toHaveLength(0);
    expect(s.went).toEqual([]);
  });
});
