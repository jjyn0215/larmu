import { expect, test, type BrowserContext, type Page } from '@playwright/test';

/*
 * W11 one ringing tab per browser, in a real Chrome (web-ringing-plan 2.4, W11 review): the mock API's ring plan holds one
 * round of the first alarm at `ringAt`; every tab of the context is a tab of the same browser.
 */
const USER = '00000000-0000-4000-8000-00000000a11c';
const ALARM = 'a0000000-0000-4000-8000-000000000001';
type Ring = { occurrenceId: string; cycle: number; resumed: boolean; here: boolean; at: number };

async function ringingBrowser(context: BrowserContext) {
  await context.grantPermissions(['notifications']);
  // Ringing turned on in this browser (an intent from before rows were kept: it registers this session's row quietly).
  await context.addInitScript((user) => { if (!localStorage.getItem(`larmu.ring.on.${user}`)) localStorage.setItem(`larmu.ring.on.${user}`, '1'); }, USER);
}
async function openTab(context: BrowserContext, ringAt: number, extra = ''): Promise<Page> {
  const page = await context.newPage();
  await page.goto(`/groups?mock=e2e&ringAt=${ringAt}${extra}`);
  await expect(page.getByRole('navigation', { name: '관리 메뉴' })).toBeVisible();
  return page;
}
const rings = (page: Page) => page.evaluate(() => (window as unknown as { __larmuRings?: Ring[] }).__larmuRings ?? []);
const here = async (page: Page) => (await rings(page)).filter((r) => r.here);

test.beforeEach(async ({ context }) => { await ringingBrowser(context); });

test('the leader rings once; when its tab closes, the next tab takes the lock and continues that ring (not a new one)', async ({ context }) => {
  const at = Date.now() - 20_000; // due 20 s ago: inside the late window
  const a = await openTab(context, at);
  await expect.poll(() => here(a)).toEqual([expect.objectContaining({ occurrenceId: `e2e-${at}`, cycle: 0, resumed: false })]);
  const b = await openTab(context, at);
  await b.waitForTimeout(1_500);
  expect(await here(b)).toEqual([]); // following: decides nothing
  await a.close(); // the lock is released
  await expect.poll(() => here(b), { timeout: 15_000 }).toEqual([expect.objectContaining({ occurrenceId: `e2e-${at}`, cycle: 0, resumed: true })]);
});

test('an alarm turned off in another tab is not rung by the leader (storage event)', async ({ context }) => {
  const at = Date.now() + 8_000;
  const a = await openTab(context, at);
  const b = await openTab(context, at);
  await b.evaluate(([user, alarm]) => localStorage.setItem(`larmu.ring.off.${user}`, JSON.stringify([alarm])), [USER, ALARM]);
  await a.waitForTimeout(at - Date.now() + 4_000);
  expect(await here(a)).toEqual([]);
  expect(await here(b)).toEqual([]);
});

test('IndexedDB keeps the round across a reload: the page continues the ring it started, it does not start it again', async ({ context }) => {
  const at = Date.now() - 20_000;
  const a = await openTab(context, at);
  await expect.poll(() => here(a)).toEqual([expect.objectContaining({ cycle: 0, resumed: false })]);
  await a.reload();
  await expect(a.getByRole('navigation', { name: '관리 메뉴' })).toBeVisible();
  await expect.poll(() => here(a), { timeout: 15_000 }).toEqual([expect.objectContaining({ occurrenceId: `e2e-${at}`, cycle: 0, resumed: true })]);
  const db = await a.evaluate((user) => new Promise<{ status: string; epoch: number }[]>((resolve, reject) => {
    const open = indexedDB.open(`larmu-ring-${user}`);
    open.onerror = () => reject(open.error);
    open.onsuccess = () => {
      const get = open.result.transaction('occ').objectStore('occ').getAll();
      get.onsuccess = () => { resolve((get.result as { status: string; epoch: number }[]).map((o) => ({ status: o.status, epoch: o.epoch }))); open.result.close(); };
    };
  }), USER);
  expect(db).toEqual([{ status: 'ringing', epoch: 2 }]); // the second page's epoch took it over
});

test('a leader stuck before the alarm is taken over; the new leader rings it, and the old one, back after the time, rings nothing (fencing)', async ({ context }) => {
  // Headless Chrome does not freeze a visible page (CDP Page.setWebLifecycleState has no effect there), so the leader's main
  // thread is held instead: no beats, the lock kept — what a frozen tab looks like to the others. `stale` shortens the 90 s.
  test.setTimeout(120_000);
  const at = Date.now() + 25_000;
  const a = await openTab(context, at, '&stale=20000'); // leads
  const b = await openTab(context, at, '&stale=20000');
  const held = a.evaluate(() => { const end = Date.now() + 50_000; while (Date.now() < end) { /* the tab is stuck */ } });
  // b takes over (no beat for 20 s) and rings the round itself — a never rang it.
  await expect.poll(() => here(b), { timeout: 60_000, intervals: [2_000] }).toEqual([expect.objectContaining({ occurrenceId: `e2e-${at}`, cycle: 0, resumed: false })]);
  await held; // a runs again, after the alarm time: its own timer says the round is due
  await a.waitForTimeout(5_000);
  expect(await here(a)).toEqual([]); // the store refused it (b's epoch, b's round): nothing rings twice
  expect(await here(b)).toHaveLength(1);
});

// The ring screen as it was and web v4's (V6: the same round, presses and leader; its own sky and scope under 다른 기기).
for (const ui of [{ name: 'old', extra: '' }, { name: 'v4', extra: '&ui=v4' }]) {
  test(`${ui.name} W9: every tab shows the ring screen; a press in a following tab is carried out by the leader and closes it everywhere`, async ({ context }) => {
    const at = Date.now() - 20_000;
    const a = await openTab(context, at, ui.extra);
    await expect.poll(() => here(a)).toHaveLength(1);
    const b = await openTab(context, at, ui.extra); // says hello: the leader shares what rings
    const screenB = b.getByRole('alertdialog', { name: /^출근 준비/ });
    await expect(screenB).toBeVisible();
    await expect(a.getByRole('alertdialog', { name: /^출근 준비/ })).toBeVisible();
    await screenB.getByRole('button', { name: '끄기', exact: true }).click({ force: true }); // v4's breathes: never “stable” to Playwright
    await expect(screenB).toBeHidden();
    await expect(a.getByRole('alertdialog')).toBeHidden();
    await expect(b.getByText(/이 브라우저에서 해제했어요/)).toBeVisible();
  });

  test(`${ui.name} W9 with sound and notifications on: only the leader plays and notifies (once per round); taken over, the new leader does it once; a dismiss stops both`, async ({ context }) => {
    const at = Date.now() - 20_000;
    const a = await openTab(context, at, ui.extra);
    await expect.poll(() => here(a)).toHaveLength(1);
    const b = await openTab(context, at, ui.extra);
    const screenB = b.getByRole('alertdialog', { name: /^출근 준비/ });
    await expect(screenB).toBeVisible();
    const outputOf = (page: Page) => page.evaluate(() => ((window as unknown as { __larmuOutput?: { what: string; tag?: string }[] }).__larmuOutput ?? [])
      .map((o) => (o.tag ? `${o.what}:${o.tag}` : o.what)));
    const tag = `e2e-${at}#0`;
    expect(await outputOf(a)).toEqual(['start', `notify:${tag}`]);
    expect(await outputOf(b)).toEqual([]); // a following tab shows the screen only
    // [W9 recheck L-δ] the leader's tab closes: the next leader continues the ring — its sound once, the same notification once.
    await a.close();
    await expect.poll(() => outputOf(b)).toEqual(['start', `notify:${tag}`]);
    await b.waitForTimeout(2_000);
    expect(await outputOf(b)).toEqual(['start', `notify:${tag}`]);
    const c = await openTab(context, at, ui.extra);
    const screenC = c.getByRole('alertdialog', { name: /^출근 준비/ });
    await expect(screenC).toBeVisible();
    await screenC.getByRole('button', { name: '끄기', exact: true }).click({ force: true }); // v4's breathes: never “stable” to Playwright
    await expect(screenC).toBeHidden();
    await expect(screenB).toBeHidden();
    await expect.poll(() => outputOf(b)).toEqual(['start', `notify:${tag}`, 'stop', `close:${tag}`]);
    expect(await outputOf(c)).toEqual([]);
  });
}

test('web v4: a ring goes on across page changes, groups to account and back (the scheduler and the sound are not restarted); the press then works', async ({ context }) => {
  const at = Date.now() + 6_000;
  const a = await openTab(context, at, '&ui=v4'); // /groups (v4 from V5)
  await a.getByRole('navigation', { name: '관리 메뉴' }).getByRole('link', { name: '계정' }).click();
  await expect(a.getByRole('heading', { level: 1, name: '계정' })).toBeVisible(); // the v4 account screen
  const screenA = a.getByRole('alertdialog', { name: /^출근 준비/ });
  await expect(screenA).toBeVisible({ timeout: 15_000 });
  const outputOf = () => a.evaluate(() => ((window as unknown as { __larmuOutput?: { what: string; tag?: string }[] }).__larmuOutput ?? [])
    .map((o) => (o.tag ? `${o.what}:${o.tag}` : o.what)));
  const tag = `e2e-${at}#0`;
  await expect.poll(outputOf).toEqual(['start', `notify:${tag}`]);
  for (const [go, heading] of [[() => a.goBack(), '그룹'], [() => a.goForward(), '계정'], [() => a.goBack(), '그룹']] as const) {
    await go();
    await expect(a.getByRole('heading', { level: 1, name: heading })).toBeAttached();
    await a.waitForTimeout(1_500);
    await expect(screenA).toBeVisible();
    expect(await outputOf()).toEqual(['start', `notify:${tag}`]); // no stop, no second start
    expect(await here(a)).toEqual([expect.objectContaining({ occurrenceId: `e2e-${at}`, cycle: 0, resumed: false })]); // decided once
  }
  await screenA.getByRole('button', { name: '끄기', exact: true }).click({ force: true }); // v4's breathes: never “stable” to Playwright
  await expect(screenA).toBeHidden();
  await expect(a.getByText(/이 브라우저에서 해제했어요/)).toBeVisible(); // carried out by this tab's runtime, not noLeader
  await expect.poll(outputOf).toEqual(['start', `notify:${tag}`, 'stop', `close:${tag}`]);
});
