/**
 * Web check helpers: evidence (console, page errors, CSP, 4xx/5xx, screenshots) per test under $WEBCHECK_RUN/evidence/<test>/,
 * people as browser contexts signed in with the dev token source (harness), and a phone simulated through the API
 * (`dev:<subject>` tokens, AUTH_VERIFIER=dev-insecure) for "another device" steps.
 */
import { test as base, expect, request as pwRequest, type APIRequestContext, type Browser, type BrowserContext, type Page, type TestInfo } from '@playwright/test';
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { randomUUID } from 'node:crypto';

export const RUN = process.env.WEBCHECK_RUN ?? `${process.env.HOME}/device-runs/web-check`;
export const BASE = process.env.WEBCHECK_BASE ?? 'http://localhost:18090';
/** A fresh suffix per run: subjects never collide with an earlier run on the same database. */
export const RUN_ID = process.env.WEBCHECK_ID ?? Date.now().toString(36);

/**
 * The server allows 30 logins (POST /sessions/web and POST /devices) per client address per 10 minutes (Accounts.limitIp);
 * every flow comes from one address, so each login waits for room (26 kept, a margin for the app's own retries).
 */
const LOGINS = `${RUN}/logins.json`;
export async function loginBudget(n = 1) {
  for (;;) {
    const now = Date.now();
    const ts = (existsSync(LOGINS) ? JSON.parse(readFileSync(LOGINS, 'utf8')) as number[] : []).filter((t) => now - t < 600_000);
    if (ts.length + n <= 22) { writeFileSync(LOGINS, JSON.stringify([...ts, ...Array(n).fill(now)])); return; }
    const wait = ts[0]! + 600_000 + 1000 - now;
    console.log(`login budget: waiting ${Math.round(wait / 1000)} s`);
    await new Promise((r) => setTimeout(r, Math.min(wait, 60_000)));
  }
}

export interface Event { at: string; page: string; kind: string; text: string }

export class Evidence {
  readonly dir: string;
  readonly events: Event[] = [];
  private n = 0;
  constructor(readonly info: TestInfo) {
    const slug = info.titlePath.slice(1).join(' ').replace(/[^\p{L}\p{N}]+/gu, '-').replace(/^-|-$/g, '').slice(0, 90);
    this.dir = `${RUN}/evidence/${RUN_ID}/${slug}`;
    mkdirSync(this.dir, { recursive: true });
  }
  watch(page: Page, label: string) {
    const push = (kind: string, text: string) => this.events.push({ at: new Date().toISOString(), page: label, kind, text: text.slice(0, 600) });
    page.on('console', (m) => { if (m.type() === 'error' || m.type() === 'warning') push(`console.${m.type()}`, m.text()); });
    page.on('pageerror', (e) => push('pageerror', `${e.name}: ${e.message}`));
    page.on('requestfailed', (r) => { const f = r.failure()?.errorText ?? ''; if (!/ERR_ABORTED/.test(f)) push('requestfailed', `${r.method()} ${r.url()} ${f}`); });
    page.on('response', (r) => { if (r.status() >= 400) push(`http.${r.status()}`, `${r.request().method()} ${r.url()}`); });
  }
  note(text: string) { this.events.push({ at: new Date().toISOString(), page: '-', kind: 'note', text }); }
  async shot(page: Page, name: string, opts: { fullPage?: boolean } = {}) {
    const file = `${this.dir}/${String(++this.n).padStart(2, '0')}-${name.replace(/[^\p{L}\p{N}_-]+/gu, '-')}.png`;
    await page.screenshot({ path: file, fullPage: opts.fullPage ?? false, animations: 'allow' });
    return file;
  }
  flush() {
    writeFileSync(`${this.dir}/events.json`, JSON.stringify(this.events, null, 1));
    // Pages' CSP reports land in the console too; this list is what the report reads.
    return this.events;
  }
}

/** Recorded in every page before the app: CSP violations, notifications shown and sounds started (the browser's own APIs). */
const RECORDER = () => {
  const w = window as unknown as Record<string, unknown[]>;
  w.__csp = []; w.__notes = []; w.__plays = [];
  document.addEventListener('securitypolicyviolation', (e) => {
    w.__csp.push({ directive: e.violatedDirective, blocked: e.blockedURI, source: e.sourceFile, line: e.lineNumber });
    console.error(`[CSP] ${e.violatedDirective} blocked ${e.blockedURI} at ${e.sourceFile}:${e.lineNumber}`);
  });
  const N = window.Notification;
  if (N) {
    const Rec = function (this: unknown, title: string, opts?: NotificationOptions) {
      w.__notes.push({ title, body: opts?.body ?? '', tag: opts?.tag ?? '', at: Date.now() });
      return new N(title, opts);
    } as unknown as typeof Notification;
    Object.defineProperty(Rec, 'permission', { get: () => N.permission });
    (Rec as unknown as { requestPermission: typeof Notification.requestPermission }).requestPermission = N.requestPermission.bind(N);
    Rec.prototype = N.prototype;
    (window as unknown as { Notification: typeof Notification }).Notification = Rec;
  }
  const play = HTMLMediaElement.prototype.play;
  HTMLMediaElement.prototype.play = function (this: HTMLMediaElement) { w.__plays.push({ src: this.currentSrc || this.src, at: Date.now() }); return play.call(this); };
  const start = AudioBufferSourceNode.prototype.start;
  AudioBufferSourceNode.prototype.start = function (this: AudioBufferSourceNode, ...args: Parameters<AudioBufferSourceNode['start']>) {
    w.__plays.push({ src: 'webaudio', at: Date.now() }); return start.apply(this, args);
  };
  const osc = OscillatorNode.prototype.start;
  OscillatorNode.prototype.start = function (this: OscillatorNode, ...args: Parameters<OscillatorNode['start']>) {
    w.__plays.push({ src: 'oscillator', at: Date.now() }); return osc.apply(this, args);
  };
};

export interface Person { subject: string; name: string; context: BrowserContext; page: Page; reused: boolean }

/** A person's own browser (context): the harness's Google answers as [subject]; every page is watched. */
export async function person(browser: Browser, ev: Evidence, subject: string, name: string, opts: { locale?: string; colorScheme?: 'light' | 'dark'; viewport?: { width: number; height: number }; reducedMotion?: 'reduce' | 'no-preference'; permissions?: string[]; fresh?: boolean } = {}): Promise<Person> {
  const reused = !opts.fresh && existsSync(stateFile(subject));
  const context = await browser.newContext({
    ...(reused ? { storageState: stateFile(subject) } : {}),
    baseURL: BASE, locale: opts.locale ?? 'ko-KR', timezoneId: 'Asia/Seoul', colorScheme: opts.colorScheme ?? 'light',
    viewport: opts.viewport ?? { width: 1280, height: 860 }, reducedMotion: opts.reducedMotion ?? 'no-preference',
  });
  if (opts.permissions) await context.grantPermissions(opts.permissions, { origin: BASE });
  await context.addInitScript(([s, n]) => {
    try { localStorage.setItem('webcheck:subject', s); localStorage.setItem('webcheck:name', n); } catch { /* opaque origin */ }
  }, [subject, name]);
  await context.addInitScript(RECORDER);
  context.on('page', (p) => ev.watch(p, `${subject}:${context.pages().length}`));
  const page = await context.newPage();
  return { subject, name, context, page, reused };
}

/** Sign in through the app's own sign-in page (the harness's Google), creating the account on first sign-in. */
export async function signIn(p: Person, ev?: Evidence, opts: { fresh?: boolean } = {}) {
  const { page } = p;
  const nav = page.getByRole('navigation', { name: /관리 메뉴|Admin menu|管理/ });
  // A session kept from this person's earlier sign-in (same browser profile): no new login.
  if (!opts.fresh && p.reused) {
    await page.goto('/schedules');
    const inside = page.getByRole('button', { name: /로그아웃|Sign out|ログアウト|메뉴 열기|Open menu|メニューを開く/ }).or(nav);
    await page.getByRole('button', { name: /Google/ }).or(inside).first().waitFor({ timeout: 15_000 });
    if (await inside.first().isVisible()) return;
  }
  // A new account signs in twice (403 ENROLLMENT_REQUIRED, then again after enrolling): counted as two.
  await loginBudget(2);
  await page.goto('/login');
  for (let attempt = 0; ; attempt++) {
    const answer = page.waitForResponse((r) => r.url().endsWith('/sessions/web'), { timeout: 20_000 }).catch(() => null);
    await page.getByRole('button', { name: /Google/ }).click();
    const r = await answer;
    if (r?.status() !== 429 || attempt >= 12) break;
    console.log('sign-in: 429, waiting 60 s');
    await page.waitForTimeout(60_000);
    await page.goto('/login');
  }
  const signup = page.getByRole('textbox', { name: /이름|name|名前/i });
  const signedIn = page.getByRole('button', { name: /로그아웃|Sign out|ログアウト/ }).or(nav).or(page.getByRole('button', { name: /메뉴 열기|Open menu|メニューを開く/ }));
  await expect(signup.or(signedIn).first()).toBeVisible({ timeout: 20_000 });
  if (await signup.isVisible()) {
    if (ev) await ev.shot(page, `${p.subject}-signup`);
    await signup.fill(p.name);
    await page.getByRole('button', { name: /^(계정 만들기|Create account|アカウントを作成)/ }).click();
  }
  await expect(signedIn.first()).toBeVisible({ timeout: 20_000 });
  await expect(page.locator('#main h1')).toBeVisible();
  await saveState(p);
}

const stateFile = (subject: string) => `${RUN}/state/${subject}.json`;
export async function saveState(p: Person) {
  mkdirSync(`${RUN}/state`, { recursive: true });
  await p.context.storageState({ path: stateFile(p.subject) });
}

/** A phone of [subject] through the API (what the Android app sends), for "another device" steps. */
export class Phone {
  private constructor(readonly api: APIRequestContext, readonly token: string, readonly deviceId: string, readonly userId: string) {}
  static async enrolled(subject: string, name: string, install = `phone-${subject}`): Promise<Phone> {
    const api = await pwRequest.newContext({ baseURL: `${BASE}/api/v1/` });
    const cache = `${RUN}/state/phone-${install}.json`;
    if (existsSync(cache)) {
      const c = JSON.parse(readFileSync(cache, 'utf8')) as { token: string; deviceId: string; userId: string };
      const ok = await api.get('account/profile', { headers: { Authorization: `Bearer ${c.token}` } });
      if (ok.status() === 200) return new Phone(api, c.token, c.deviceId, c.userId);
    }
    const enroll = await api.post('account/enroll', { data: {
      idToken: `dev:${subject}`, age16Confirmed: true, agePolicyVersion: '2026-10', termsVersion: '1', privacyVersion: '1',
      displayName: name, uiLanguage: 'ko', formatLocale: 'ko-KR', displayZoneId: 'Asia/Seoul',
    } });
    if (![200, 201, 409].includes(enroll.status())) throw new Error(`enroll ${subject}: ${enroll.status()} ${await enroll.text()}`);
    await loginBudget();
    let r = await api.post('devices', { data: { idToken: `dev:${subject}`, installationId: install, platform: 'ANDROID', alarmEnabled: true, planAlgorithmVersion: 1, schemaVersion: 1 } });
    for (let attempt = 0; r.status() === 429 && attempt < 12; attempt++) {
      console.log('phone login: 429, waiting 60 s');
      await new Promise((res) => setTimeout(res, 60_000));
      r = await api.post('devices', { data: { idToken: `dev:${subject}`, installationId: install, platform: 'ANDROID', alarmEnabled: true, planAlgorithmVersion: 1, schemaVersion: 1 } });
    }
    if (![200, 201].includes(r.status())) throw new Error(`device ${subject}: ${r.status()} ${await r.text()}`);
    const body = await r.json();
    mkdirSync(`${RUN}/state`, { recursive: true });
    writeFileSync(cache, JSON.stringify({ token: body.session.sessionToken, deviceId: body.device.deviceId, userId: body.session.userId }));
    return new Phone(api, body.session.sessionToken, body.device.deviceId, body.session.userId);
  }
  private h(write = false) { return { Authorization: `Bearer ${this.token}`, ...(write ? { 'Idempotency-Key': randomUUID() } : {}) }; }
  async get(path: string) { const r = await this.api.get(path, { headers: this.h() }); return { status: r.status(), body: await r.json().catch(() => null) }; }
  async send(method: 'POST' | 'PATCH' | 'PUT' | 'DELETE', path: string, data?: unknown) {
    const r = await this.api.fetch(path, { method, headers: this.h(true), data });
    return { status: r.status(), body: await r.json().catch(() => null) };
  }
}

export const test = base.extend<{ ev: Evidence }>({
  ev: async ({}, use, info) => {
    const ev = new Evidence(info);
    await use(ev);
    ev.flush();
  },
});
export { expect };

export const sid = (s: string) => `${s}-${RUN_ID}`;

/** axe-core (WCAG 2.1 A/AA + best practices), injected over CDP (not a script tag: the page's CSP stays as it is). */
const AXE = process.env.WEBCHECK_AXE ?? `${RUN}/tools/axe/package/axe.min.js`;
export interface AxeViolation { id: string; impact: string | null; help: string; nodes: { target: string[]; summary: string }[] }
export async function axe(page: Page, ev: Evidence, name: string): Promise<AxeViolation[]> {
  const { readFileSync } = await import('node:fs');
  await page.evaluate(readFileSync(AXE, 'utf8'));
  const violations = await page.evaluate(async () => {
    const r = await (window as unknown as { axe: { run(ctx: Document, o: object): Promise<{ violations: { id: string; impact: string | null; help: string; nodes: { target: string[]; failureSummary: string }[] }[] }> } })
      .axe.run(document, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa', 'best-practice'] } });
    return r.violations.map((v) => ({ id: v.id, impact: v.impact, help: v.help, nodes: v.nodes.slice(0, 8).map((n) => ({ target: n.target, summary: n.failureSummary.slice(0, 300) })) }));
  });
  writeFileSync(`${ev.dir}/axe-${name}.json`, JSON.stringify(violations, null, 1));
  for (const v of violations) ev.events.push({ at: new Date().toISOString(), page: name, kind: `axe.${v.impact}`, text: `${v.id}: ${v.help} (${v.nodes.length}) ${v.nodes.map((n) => n.target.join(' ')).slice(0, 3).join(' | ')}` });
  return violations;
}

/** Things in the page that should never show: raw string keys, "undefined"/"NaN"/"null", and elements wider than the page. */
export async function pageProblems(page: Page) {
  return page.evaluate(() => {
    const text = document.body.innerText;
    const rawKeys = [...new Set(text.match(/\b(?:web|wr[a-z]?|inv|del|exp|dev|grp|ring|set|cf|st|sw|edit|tone|lim|own|role|share|il|data|reauth|common|badge|scope|alarm|lang)\.[a-zA-Z0-9_.]+\b/g) ?? [])]
      .filter((k) => !/\.(app|com|test|json|js|css|png)$/.test(k));
    const bad = [...new Set(text.match(/\b(undefined|NaN|null|\[object Object\])\b/g) ?? [])];
    const vw = document.documentElement.clientWidth;
    const overflow = document.documentElement.scrollWidth - vw;
    const wide = [...document.querySelectorAll<HTMLElement>('body *')].filter((e) => {
      const r = e.getBoundingClientRect(); if (r.width === 0 || getComputedStyle(e).position === 'fixed') return false;
      return r.right > vw + 1 && !e.closest('[style*="overflow"], .tbl-wrap, table, pre');
    }).slice(0, 5).map((e) => `${e.tagName.toLowerCase()}.${[...e.classList].join('.')} right=${Math.round(e.getBoundingClientRect().right)}`);
    const clipped = [...document.querySelectorAll<HTMLElement>('button, a, h1, h2, h3, label, th, td, .pv-row, p')].filter((e) => {
      const cs = getComputedStyle(e); if (cs.visibility === 'hidden' || e.offsetParent === null) return false;
      return (cs.overflow === 'hidden' || cs.textOverflow === 'ellipsis' || cs.overflowX === 'hidden') && (e.scrollWidth > e.clientWidth + 1);
    }).slice(0, 8).map((e) => `${e.tagName.toLowerCase()}.${[...e.classList].join('.')}: ${(e.textContent ?? '').trim().slice(0, 40)}`);
    return { rawKeys, bad, overflow, wide, clipped };
  });
}
