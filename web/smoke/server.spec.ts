import { randomUUID } from 'node:crypto';
import { expect, request, test, type APIRequestContext, type BrowserContext, type Page, type Response } from '@playwright/test';

/*
 * The real-server smoke (docs/server-go-plan.md 3.4, G7 stage 3): the built web, the deploy Caddyfile, the server and
 * PostgreSQL of deploy/compose.yaml, started by .github/ci/server-e2e.sh with the Kotlin server and again with the Go server
 * (AUTH_VERIFIER=dev-insecure, PUSH_SENDER=disabled) — the same steps against each, nothing standing in for the server. What
 * the mock e2e (web/e2e, `?mock=`) cannot show: the server's answers as the web reads them, its cookie, CSRF and Origin rules
 * through Caddy, the QR sign-in's long wait and the event stream through Caddy's proxy, the Content-Security-Policy over real
 * API traffic.
 *
 * The screens are web v4's, the build's default since V8 (docs/web-v4-plan.md 4.1: no `?ui=` here, the frame is checked once
 * signed in); `?ui=v3` stays for two weeks after V8 and is the mock e2e's (playwright.config.ts, project v3), not this run's.
 *
 * The phone is this test's own API client (an ANDROID device session, Bearer), as the parity scenarios sign one in: the web
 * cannot make a group (the app does), and the QR sign-in needs a phone to approve it. Google is not reachable here: the
 * second person signs in the way the web does once Google has answered (`POST /account/enroll`, `POST /sessions/web` from
 * the page, session/webSignIn.ts) with a dev-insecure ID token (`dev:<subject>`).
 */

const API = '/api/v1';
const POLICY = { termsVersion: 'terms-2026-10', privacyVersion: 'privacy-2026-10' };
const PREFERENCES = { uiLanguage: 'ko', formatLocale: 'ko-KR', displayZoneId: 'Asia/Seoul' };

type Phone = { userId: string; get: (path: string) => Promise<unknown>; send: (method: string, path: string, body?: unknown) => Promise<{ status: number; body: unknown }> };

/** A person with an account and a signed-in phone (`POST /account/enroll`, `POST /devices`). */
async function phoneOf(api: APIRequestContext, subject: string, name: string): Promise<Phone> {
  const enrolled = await api.post(`${API}/account/enroll`, { data: { idToken: `dev:${subject}`, ...POLICY, displayName: name, ...PREFERENCES } });
  expect(enrolled.status(), `enroll ${subject}: ${await enrolled.text()}`).toBe(200);
  const signedIn = await api.post(`${API}/devices`, {
    data: { idToken: `dev:${subject}`, installationId: `smoke-${subject}-phone`, platform: 'ANDROID', planAlgorithmVersion: 1, schemaVersion: 1, alarmEnabled: true },
  });
  expect(signedIn.status(), `phone ${subject}: ${await signedIn.text()}`).toBe(201);
  const session = (await signedIn.json()) as { session: { sessionToken: string; userId: string } };
  const auth = { Authorization: `Bearer ${session.session.sessionToken}` };
  const send = async (method: string, path: string, body?: unknown) => {
    const answer = await api.fetch(`${API}${path}`, { method, headers: { ...auth, 'Idempotency-Key': `smoke-${randomUUID()}` }, data: body });
    const text = await answer.text();
    // The phone's calls are checked like the pages' (watch): each step asserts its own status too, a 5xx fails here first.
    expect(answer.status(), `${method} ${path}: ${text}`).toBeLessThan(500);
    return { status: answer.status(), body: text ? JSON.parse(text) as unknown : null };
  };
  return {
    userId: session.session.userId,
    send,
    get: async (path) => {
      const answer = await api.get(`${API}${path}`, { headers: auth });
      expect(answer.status(), `GET ${path}: ${await answer.text()}`).toBe(200);
      return answer.json() as Promise<unknown>;
    },
  };
}

const post = (path: string) => (r: Response) => r.request().method() === 'POST' && new URL(r.url()).pathname === `${API}${path}`;
const nav = (page: Page) => page.getByRole('navigation', { name: '관리 메뉴' });
/** Today in Asia/Seoul (the accounts' zone), YYYY-MM-DD. */
const today = () => new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Seoul' }).format(new Date());

/**
 * What must not happen on any page of the run: a 5xx from the API, or the Content-Security-Policy refusing something the app
 * does (the deploy Caddyfile's header is on every page).
 */
function watch(context: BrowserContext, failures: string[]) {
  context.on('response', (r) => { if (new URL(r.url()).pathname.startsWith('/api/') && r.status() >= 500) failures.push(`${r.status()} ${r.request().method()} ${r.url()}`); });
  context.on('console', (m) => { if (/Content Security Policy/i.test(m.text())) failures.push(`CSP: ${m.text()}`); });
}

test('a person on the real server: QR sign-in, an alarm, this browser ringing, a group and its invite, sign-out', async ({ browser }) => {
  const api = await request.newContext({ baseURL: process.env.LARMU_SMOKE_URL });
  const failures: string[] = [];
  const alice = await phoneOf(api, 'smoke-alice', '앨리스');
  const context = await browser.newContext({ viewport: { width: 1280, height: 900 }, permissions: ['notifications'] });
  watch(context, failures);
  const page = await context.newPage();

  await test.step('QR sign-in: the page waits for the phone, then it is signed in, in the v4 frame', async () => {
    const created = page.waitForResponse(post('/pairings/web'));
    await page.goto('/login');
    const pairing = (await (await created).json()) as { qrToken: string; code: string };
    const qr = page.getByRole('region', { name: '휴대폰으로 로그인' });
    await expect(qr.getByText(pairing.code, { exact: true })).toBeVisible();
    await expect(qr.getByRole('status')).toHaveText('휴대폰 Larmu에서 스캔하세요');
    expect((await alice.send('POST', '/pairings/preview', { qrToken: pairing.qrToken })).status).toBe(200);
    // The page's long wait (GET /pairings/{id}?wait=…) answers the scan.
    await expect(qr.getByRole('status')).toHaveText('휴대폰에서 확인 중');
    const approved = await alice.send('POST', '/pairings/approve', { qrToken: pairing.qrToken, code: pairing.code, alarmEnabled: true });
    expect(approved).toMatchObject({ status: 200, body: { status: 'APPROVED' } });
    await expect(nav(page)).toBeVisible();
    expect(new URL(page.url()).pathname).toBe('/schedules');
    await expect(page.locator('.side')).toBeVisible(); // v4's sidebar: the build's default (V8), no `?ui=` asked
    const devices = (await alice.get('/devices')) as { devices: { platform: string }[] };
    expect(devices.devices.map((d) => d.platform).sort()).toEqual(['ANDROID', 'WEB']);
  });

  await test.step('an alarm made on the web, read by the phone', async () => {
    await page.locator('.side').getByRole('button', { name: '새 일정' }).click();
    const editor = page.getByRole('complementary', { name: '새 알람' }); // beside the list at 1280 (v4 schedules)
    await expect(editor).toBeVisible();
    const minute = editor.getByRole('spinbutton', { name: '분' });
    await minute.focus();
    await page.keyboard.type('30');
    await expect(minute).toHaveAttribute('aria-valuenow', '30');
    await editor.getByLabel('이름').fill('출근');
    const saved = page.waitForResponse(post('/alarms'));
    await editor.getByRole('button', { name: '저장' }).click();
    expect((await saved).status()).toBe(201);
    await expect(page.getByRole('list', { name: '일정' }).getByRole('button', { name: '출근' })).toBeVisible();
    const list = (await alice.get('/alarms')) as { alarms: { definition: { title: string; scope: string; schedule: { localTime: string; weekdays: number } } }[] };
    expect(list.alarms.map((a) => a.definition)).toMatchObject([{ title: '출근', scope: 'PERSONAL', schedule: { localTime: '07:30', weekdays: 31 } }]);
  });

  await test.step('this browser rings: turned on, its event stream open through Caddy, a change on the phone reaches it', async () => {
    await nav(page).getByRole('link', { name: '기기' }).click();
    await expect(page.getByRole('heading', { level: 1, name: '기기' })).toBeVisible();
    const stream = page.waitForResponse((r) => new URL(r.url()).pathname === `${API}/events`);
    const here = page.getByRole('region', { name: '이 브라우저' });
    await here.getByRole('switch', { name: '이 브라우저에서 울리기' }).click();
    // Its three steps (what a browser's ringing is, notifications, a sound test).
    const steps = page.getByRole('alertdialog');
    await expect(steps).toHaveAccessibleName('보조 알람이에요');
    await steps.getByRole('button', { name: '다음' }).click();
    await expect(steps).toHaveAccessibleName('알림 허용');
    await steps.getByRole('button', { name: '알림 허용하기' }).click();
    await expect(steps).toHaveAccessibleName('소리 시험');
    await steps.getByRole('button', { name: '소리 들어보기' }).click();
    await steps.getByRole('button', { name: '들렸어요', exact: true }).click();
    await expect(steps).toHaveCount(0);
    await expect(here.getByRole('switch', { name: '이 브라우저에서 울리기' })).toBeChecked();
    const events = await stream;
    expect(events.status()).toBe(200);
    expect(events.headers()['content-type']).toMatch(/^text\/event-stream/);
    const web = ((await alice.get('/devices')) as { devices: { platform: string; ringerEnabled?: boolean }[] }).devices.find((d) => d.platform === 'WEB');
    expect(web?.ringerEnabled).toBe(true);
    // Without the stream this browser reads its ring plan again only every 15 minutes, or 30 s after the stream closed
    // (ringing/scheduler.ts, EVENTS_RETRY_MS): a new alarm the phone makes is in a ring plan it reads within 10 s only if the
    // change came down the stream.
    const plans: string[] = [];
    page.on('response', (r) => { if (new URL(r.url()).pathname === `${API}/ring-plan` && r.ok()) void r.text().then((t) => plans.push(t), () => undefined); });
    const evening = await alice.send('POST', '/alarms', { scope: 'PERSONAL', title: '저녁', schedule: { localTime: '21:00', weekdays: 127, zoneId: 'Asia/Seoul', startDate: today() } });
    expect(evening.status).toBe(201);
    await expect.poll(() => plans.some((p) => p.includes('"title":"저녁"')), { timeout: 10_000 }).toBe(true);
  });

  await test.step('a group (made on the phone) and its invite link: the second person joins on the web', async () => {
    const group = await alice.send('POST', '/groups', { name: '우리집' });
    expect(group.status).toBe(201);
    const groupId = (group.body as { groupId: string }).groupId;
    await nav(page).getByRole('link', { name: '그룹' }).click();
    await page.getByRole('list', { name: '그룹' }).getByRole('button', { name: /우리집/ }).click();
    await expect(page.getByRole('heading', { level: 1, name: '우리집' })).toBeVisible();
    await page.getByRole('tab', { name: '초대 링크' }).click();
    const invited = page.waitForResponse(post(`/groups/${groupId}/invites`));
    await page.getByRole('button', { name: '초대 링크 만들기' }).click();
    expect((await invited).status()).toBe(201);
    const link = new URL(((await page.getByLabel('초대 링크 주소').textContent()) ?? '').trim());
    expect(link.pathname).toBe('/invite');

    const bobContext = await browser.newContext({ viewport: { width: 1280, height: 900 } });
    watch(bobContext, failures);
    const bob = await bobContext.newPage();
    await bob.goto('/login');
    await expect(bob.getByRole('heading', { level: 1, name: 'Larmu 로그인' })).toBeVisible();
    const signedIn = await bob.evaluate(async ([policy, preferences]) => {
      const send = (path: string, body: unknown) => fetch(`/api/v1${path}`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) });
      const enrolled = await send('/account/enroll', { idToken: 'dev:smoke-bob', ...policy, displayName: '밥', ...preferences });
      const session = await send('/sessions/web', { idToken: 'dev:smoke-bob', deviceName: 'Chrome (smoke)' });
      return [enrolled.status, session.status];
    }, [POLICY, PREFERENCES] as const);
    expect(signedIn).toEqual([200, 201]);
    await bob.goto(`/invite${link.hash}`);
    await expect(bob).toHaveURL(/\/invite$/); // the token out of the address
    const card = bob.getByRole('region', { name: '우리집' });
    await expect(card.getByText('앨리스님의 초대')).toBeVisible();
    await card.getByRole('button', { name: '가입하기' }).click();
    await expect(bob).toHaveURL(new RegExp(`/groups\\?g=${groupId}`));
    await expect(bob.getByRole('heading', { level: 1, name: '우리집' })).toBeVisible();
    await bob.getByRole('tab', { name: '멤버와 권한' }).click();
    await expect(bob.getByRole('list', { name: '멤버와 권한' }).getByRole('listitem')).toHaveCount(2);
    await bobContext.close();

    const detail = (await alice.get(`/groups/${groupId}`)) as { members: { displayName: string; role: string }[] };
    expect(detail.members.map((m) => [m.displayName, m.role]).sort()).toEqual([['밥', 'MEMBER'], ['앨리스', 'OWNER']]);
    await page.reload();
    await page.getByRole('tab', { name: '멤버와 권한' }).click();
    await expect(page.getByRole('list', { name: '멤버와 권한' }).getByRole('listitem').filter({ hasText: '밥' })).toBeVisible();
  });

  await test.step('sign-out: the session ends on the server, the public site again', async () => {
    await page.getByRole('button', { name: '앨리스 계정 메뉴' }).click();
    const revoked = page.waitForResponse(post('/sessions/revoke'));
    await page.getByRole('menuitem', { name: '로그아웃' }).click();
    expect((await revoked).status()).toBe(204);
    // This browser was ringing: it says so, then the landing with its sign-in link.
    const told = page.getByRole('alertdialog', { name: '로그아웃됐어요' });
    await told.getByRole('button', { name: '확인' }).click();
    await expect(page.getByRole('banner').getByRole('link', { name: '로그인' })).toBeVisible();
    expect(new URL(page.url()).pathname).toBe('/');
    expect(await page.evaluate(async () => (await fetch('/api/v1/sessions/csrf')).status)).toBe(401);
    const devices = (await alice.get('/devices')) as { devices: { platform: string }[] };
    expect(devices.devices.map((d) => d.platform)).toEqual(['ANDROID']);
  });

  await context.close();
  await api.dispose();
  expect(failures).toEqual([]);
});
