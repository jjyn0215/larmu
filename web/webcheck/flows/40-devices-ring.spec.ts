import { devices as pwDevices, type Page } from '@playwright/test';
import { personal, rule, TODAY } from './seed';
import { axe, Evidence, expect, loginBudget, pageProblems, person, Phone, sid, signIn, test } from './support';

/*
 * F30–F33 devices (this browser's row, phones, rename, ringer, removal = remote sign-out, the receive limit) and
 * F40–F47 the tab's ringing (setup with notifications allowed/blocked, leader among tabs, dismiss/snooze scopes, a phone's
 * dismiss stopping the tab, missed alarms, a phone-width browser without ringing).
 */
test.describe.configure({ mode: 'default' });

const RINGER = sid('ringer');
const seoul = (ms = Date.now()) => { const d = new Date(ms + 9 * 3_600_000); return { date: d.toISOString().slice(0, 10), hh: d.getUTCHours(), mm: d.getUTCMinutes() }; };
const at = (minutesAhead: number) => {
  const target = Date.now() + minutesAhead * 60_000;
  const s = seoul(target);
  return { time: `${String(s.hh).padStart(2, '0')}:${String(s.mm).padStart(2, '0')}`, date: s.date, ms: Math.floor(target / 60_000) * 60_000 };
};
const rec = (page: Page) => page.evaluate(() => ({ notes: (window as unknown as { __notes: unknown[] }).__notes, plays: (window as unknown as { __plays: unknown[] }).__plays.length }));
const ringScreen = (page: Page) => page.locator('.ring-screen, [class*="ring-screen"], [role="alertdialog"]').filter({ hasText: /해제/ });

async function ringOn(page: Page, ev: Evidence, label: string) {
  await page.goto('/devices');
  await page.locator('#main h1').waitFor();
  await page.waitForTimeout(1200);
  await ev.shot(page, `${label}-devices`, { fullPage: true });
  const sw = page.getByRole('switch', { name: '이 브라우저에서 울리기' });
  await sw.click();
  for (let step = 0; step < 6; step++) {
    await page.waitForTimeout(700);
    const dlg = page.locator('[role=dialog], [role=alertdialog]').first();
    if (!(await dlg.count())) break;
    await ev.shot(page, `${label}-setup-${step}`);
    ev.note(`${label} setup ${step}: ${(await dlg.innerText()).replace(/\s+/g, ' ').slice(0, 300)}`);
    for (const name of ['다음', '알림 허용하기', '소리 들어보기', '들렸어요, 켜기', '들렸어요']) {
      const b = dlg.getByRole('button', { name, exact: true });
      if (await b.isVisible().catch(() => false) && await b.isEnabled()) { await b.click(); if (name === '소리 들어보기') await page.waitForTimeout(1500); break; }
    }
  }
  await page.waitForTimeout(1000);
  ev.note(`${label} ring switch now: ${await sw.isChecked().catch(() => 'n/a')}; topbar: ${(await page.locator('header').first().innerText()).replace(/\s+/g, ' ').slice(0, 200)}`);
  await ev.shot(page, `${label}-ring-on`, { fullPage: true });
}

test('F30 기기 화면: 이 브라우저 행, 휴대폰 행, 이름 바꾸기, 울림 끄기, 지우기(원격 로그아웃)', async ({ browser, ev }) => {
  const phone = await Phone.enrolled(RINGER, '울림이', `phone-${RINGER}`);
  const p = await person(browser, ev, RINGER, '울림이');
  await signIn(p, ev);
  await p.page.goto('/devices');
  await p.page.waitForTimeout(1500);
  await ev.shot(p.page, 'devices', { fullPage: true });
  ev.note(`devices text: ${(await p.page.locator('#main').innerText()).replace(/\s+/g, ' ').slice(0, 700)}`);
  ev.note(`devices axe: ${(await axe(p.page, ev, 'devices')).map((v) => `${v.id}(${v.impact})`).join(',')}`);
  const rename = p.page.getByRole('button', { name: /이름 바꾸기/ }).first();
  if (await rename.count()) {
    await rename.click();
    const field = p.page.getByRole('dialog').getByRole('textbox');
    await field.fill('거실 폰\n');
    await ev.shot(p.page, 'rename-invalid');
    ev.note(`rename invalid: ${(await p.page.getByRole('dialog').innerText()).replace(/\s+/g, ' ')}`);
    await field.fill('거실 폰');
    await p.page.getByRole('dialog').getByRole('button', { name: '저장' }).click();
    await p.page.waitForTimeout(1500);
    ev.note(`rename toast: ${await p.page.getByRole('status').allInnerTexts()}`);
  }
  // A second phone, then remove it from the web: its session ends (401 on its next call).
  const second = await Phone.enrolled(RINGER, '울림이', `phone2-${RINGER}`);
  await p.page.reload();
  await p.page.waitForTimeout(1500);
  const removes = p.page.getByRole('button', { name: /지우기/ });
  ev.note(`remove buttons: ${await removes.count()} (${await removes.evaluateAll((b) => b.map((x) => x.getAttribute('aria-label')).join(' | '))})`);
  await removes.last().click();
  await ev.shot(p.page, 'remove-confirm');
  ev.note(`remove dialog: ${(await p.page.getByRole('alertdialog').or(p.page.getByRole('dialog')).first().innerText()).replace(/\s+/g, ' ')}`);
  await p.page.getByRole('alertdialog').or(p.page.getByRole('dialog')).first().getByRole('button', { name: '지우기' }).click();
  await p.page.waitForTimeout(2000);
  ev.note(`removed toast: ${await p.page.getByRole('status').allInnerTexts()}`);
  ev.note(`first phone after removal: ${(await phone.get('devices')).status}, second phone: ${(await second.get('devices')).status}`);
  await ev.shot(p.page, 'after-remove', { fullPage: true });
  await p.context.close();
});

test('F31 알람 받을 기기 한도: 휴대폰을 한도까지 등록하면', async ({ browser, ev }) => {
  const subject = sid('limit');
  const phones: Phone[] = [];
  for (let i = 0; i < 6; i++) {
    try { phones.push(await Phone.enrolled(subject, '한도', `p${i}-${subject}`)); } catch (e) { ev.note(`phone ${i}: ${String(e).slice(0, 200)}`); break; }
  }
  ev.note(`phones registered: ${phones.length}`);
  const p = await person(browser, ev, subject, '한도');
  await signIn(p, ev);
  await p.page.goto('/devices');
  await p.page.waitForTimeout(1500);
  await ev.shot(p.page, 'at-limit', { fullPage: true });
  ev.note(`limit page: ${(await p.page.locator('#main').innerText()).replace(/\s+/g, ' ').slice(0, 600)}`);
  const offSwitch = p.page.getByRole('switch', { name: /알람 받기/ });
  ev.note(`receive switches: ${await offSwitch.count()} checked=${await offSwitch.evaluateAll((s) => s.map((x) => (x as HTMLInputElement).checked ?? x.getAttribute('aria-checked')).join(','))}`);
  if (await offSwitch.count()) {
    await offSwitch.first().click();
    await p.page.waitForTimeout(1500);
    await ev.shot(p.page, 'receive-off');
    ev.note(`after receive off: ${await p.page.getByRole('status').allInnerTexts()}`);
    await offSwitch.first().click();
    await p.page.waitForTimeout(1500);
    await ev.shot(p.page, 'receive-on-again');
    ev.note(`after receive on: ${await p.page.getByRole('status').allInnerTexts()} dialogs=${await p.page.locator('[role=dialog], [role=alertdialog]').allInnerTexts()}`);
  }
  await p.context.close();
});

test('F32 한도에서 다른 기기의 알람 받기 켜기: 한도 안내', async ({ browser, ev }) => {
  const subject = sid('limit2');
  for (let i = 0; i < 3; i++) await Phone.enrolled(subject, '한도2', `q${i}-${subject}`);
  // A fourth phone that does not receive alarms (signed in, receiving off) — what the app registers past the limit.
  const api = (await Phone.enrolled(subject, '한도2', `q0-${subject}`)).api;
  await loginBudget();
  const r = await api.post('devices', { data: { idToken: `dev:${subject}`, installationId: `q3-${subject}`, platform: 'ANDROID', alarmEnabled: false, planAlgorithmVersion: 1, schemaVersion: 1 } });
  ev.note(`4th phone without receiving: ${r.status()} ${(await r.text()).slice(0, 200)}`);
  const p = await person(browser, ev, subject, '한도2');
  await signIn(p, ev);
  await p.page.goto('/devices');
  await p.page.waitForTimeout(1500);
  await ev.shot(p.page, 'four-phones', { fullPage: true });
  const off = p.page.getByRole('switch', { name: /알람 받기/ });
  const states = await off.evaluateAll((s) => s.map((x) => x.getAttribute('aria-checked') ?? String((x as HTMLInputElement).checked)));
  ev.note(`receive switches: ${states.join(',')}`);
  const idx = states.findIndex((x) => x === 'false');
  if (idx >= 0) {
    await off.nth(idx).click();
    await p.page.waitForTimeout(1500);
    await ev.shot(p.page, 'limit-dialog');
    ev.note(`limit: dialogs=${(await p.page.getByRole('dialog').or(p.page.getByRole('alertdialog')).allInnerTexts()).join(' / ').replace(/\s+/g, ' ')} toasts=${await p.page.getByRole('status').allInnerTexts()}`);
  }
  await p.context.close();
});

test('F40 울림 설정: 알림 거부된 브라우저', async ({ browser, ev }) => {
  const p = await person(browser, ev, sid('denied'), '거부');
  await p.context.clearPermissions();
  await signIn(p, ev);
  await p.page.evaluate(() => Notification.permission).then((perm) => ev.note(`permission at start: ${perm}`));
  await ringOn(p.page, ev, 'denied');
  await p.context.close();
});

test('F41~F45 탭 보조 울림: 설정, 두 탭 리더, 이 브라우저만 해제, 스누즈, 휴대폰 해제로 멈춤', async ({ browser, ev }) => {
  test.setTimeout(14 * 60_000);
  const phone = await Phone.enrolled(RINGER, '울림이', `phone-r-${RINGER}`);
  const p = await person(browser, ev, RINGER, '울림이', { permissions: ['notifications'] });
  await signIn(p, ev);
  await ringOn(p.page, ev, 'granted');
  const a1 = at(2), a2 = at(4), a3 = at(6);
  const ids = {
    dismiss: await personal(phone, '울림 시험 해제', rule(a1.time, 0, { startDate: a1.date })),
    snooze: await personal(phone, '울림 시험 스누즈', rule(a2.time, 0, { startDate: a2.date })),
    remote: await personal(phone, '울림 시험 휴대폰 해제', rule(a3.time, 0, { startDate: a3.date })),
  };
  ev.note(`alarms at ${a1.time}, ${a2.time}, ${a3.time} (Seoul) ids=${JSON.stringify(ids)}`);
  const plan = await phone.get('ring-plan');
  ev.note(`ring-plan (phone): ${JSON.stringify(plan.body).slice(0, 600)}`);
  const b = await p.context.newPage();
  await b.goto('/schedules');
  await p.page.goto('/groups');
  // A click in each tab after loading (the browser's user activation: sound may start without a gesture at ring time).
  await p.page.locator('#main h1').click();
  await b.locator('#main h1').click();
  // 1st: who rings, then "이 브라우저만" dismiss.
  await p.page.waitForTimeout(Math.max(0, a1.ms - Date.now()) + 8_000);
  for (const [n, tab] of [['A', p.page], ['B', b]] as const) {
    await ev.shot(tab, `ring1-tab${n}`, { fullPage: false });
    ev.note(`ring1 tab ${n}: screen=${await ringScreen(tab).count()} rec=${JSON.stringify(await rec(tab))} text=${(await tab.locator('body').innerText()).replace(/\s+/g, ' ').slice(0, 250)}`);
  }
  ev.note(`ring axe: ${(await axe(p.page, ev, 'ring')).map((v) => `${v.id}(${v.impact})`).join(',')}`);
  const where = (await p.page.getByRole('button', { name: /^해제/ }).count()) ? p.page : b;
  await where.getByRole('button', { name: /^해제/ }).first().click().catch((e) => ev.note(`dismiss click failed: ${e}`));
  await where.waitForTimeout(2500);
  await ev.shot(where, 'ring1-after-dismiss');
  ev.note(`after dismiss here: screens A=${await ringScreen(p.page).count()} B=${await ringScreen(b).count()} status=${await where.getByRole('status').allInnerTexts()}`);
  // 2nd: snooze, then the snooze band.
  await p.page.waitForTimeout(Math.max(0, a2.ms - Date.now()) + 8_000);
  const w2 = (await p.page.getByRole('button', { name: /스누즈/ }).count()) ? p.page : b;
  await ev.shot(w2, 'ring2');
  const snooze = w2.getByRole('button', { name: /^스누즈 \d+분/ });
  ev.note(`ring2 snooze buttons: ${await snooze.count()} all=${await w2.getByRole('button').allInnerTexts()}`);
  if (await snooze.count()) await snooze.first().click();
  await w2.waitForTimeout(2500);
  await ev.shot(w2, 'ring2-snoozed', { fullPage: true });
  ev.note(`after snooze: ${(await w2.locator('body').innerText()).replace(/\s+/g, ' ').slice(0, 300)}`);
  // 3rd: the phone dismisses for all its devices; the tab should stop.
  await p.page.waitForTimeout(Math.max(0, a3.ms - Date.now()) + 10_000);
  const w3 = (await p.page.getByRole('button', { name: /^해제/ }).count()) ? p.page : b;
  await ev.shot(w3, 'ring3-before-phone');
  const occ = (await phone.get('ring-plan')).body;
  const item = JSON.stringify(occ).match(new RegExp(`"occurrenceId":"([^"]+)","alarmId":"${ids.remote}"`));
  const items = (occ?.items ?? occ?.occurrences ?? []) as { occurrenceId: string; alarmId: string; memberRevision?: number; baseMemberRevision?: number }[];
  const o = items.find((x) => x.alarmId === ids.remote);
  ev.note(`phone ring-plan item: ${JSON.stringify(o ?? item?.[0] ?? null).slice(0, 300)}`);
  if (o) {
    const r = await phone.send('POST', `occurrences/${o.occurrenceId}/actions`, { actionId: crypto.randomUUID(), type: 'DISMISS', requestedScope: 'SELF_DEVICES',
      baseMemberRevision: (o as Record<string, unknown>).memberRevision ?? 0, clientActionAt: new Date().toISOString() });
    ev.note(`phone dismiss: ${r.status} ${JSON.stringify(r.body).slice(0, 300)}`);
  }
  await w3.waitForTimeout(8000);
  await ev.shot(w3, 'ring3-after-phone');
  ev.note(`after phone dismiss: screen=${await ringScreen(w3).count()} text=${(await w3.locator('body').innerText()).replace(/\s+/g, ' ').slice(0, 300)}`);
  ev.note(`problems: ${JSON.stringify(await pageProblems(w3))}`);
  await p.context.close();
});

test('F46 놓친 알람: 탭이 닫혀 있던 동안 지난 알람', async ({ browser, ev }) => {
  test.setTimeout(20 * 60_000);
  const subject = sid('missed');
  const phone = await Phone.enrolled(subject, '놓침', `phone-${subject}`);
  const p = await person(browser, ev, subject, '놓침', { permissions: ['notifications'] });
  await signIn(p, ev);
  await ringOn(p.page, ev, 'missed');
  const a = at(2);
  const id = await personal(phone, '놓친 알람 시험', rule(a.time, 0, { startDate: a.date }));
  const plan = (await phone.get('ring-plan')).body;
  const item = ((plan?.items ?? plan?.occurrences ?? []) as { alarmId: string; lateRingUntil?: string; plannedAt?: string }[]).find((x) => x.alarmId === id);
  ev.note(`plan item: ${JSON.stringify(item)}`);
  const page = p.page;
  await page.goto('about:blank');
  const lateUntil = item?.lateRingUntil ? Date.parse(item.lateRingUntil) : a.ms + 10 * 60_000;
  const wait = Math.min(lateUntil - Date.now() + 20_000, 16 * 60_000);
  ev.note(`waiting ${Math.round(wait / 1000)} s with no tab open`);
  await page.waitForTimeout(Math.max(0, wait));
  await page.goto('/schedules');
  await page.waitForTimeout(5000);
  await ev.shot(page, 'missed-band', { fullPage: true });
  ev.note(`missed: ${(await page.locator('body').innerText()).replace(/\s+/g, ' ').slice(0, 400)} rec=${JSON.stringify(await rec(page))}`);
  await p.context.close();
});

test('F47 모바일 브라우저(Pixel 7): 울림 설정 숨김, 관리만', async ({ browser, ev }) => {
  const subject = sid('mobile');
  const ctx = await browser.newContext({ ...pwDevices['Pixel 7'], locale: 'ko-KR', timezoneId: 'Asia/Seoul' });
  await ctx.addInitScript(([s]) => { localStorage.setItem('webcheck:subject', s); localStorage.setItem('webcheck:name', s); }, [subject]);
  const page = await ctx.newPage();
  ev.watch(page, 'mobile');
  await page.goto('/login');
  await loginBudget(2);
  await page.getByRole('button', { name: /Google/ }).click();
  const name = page.getByRole('textbox');
  await expect(name).toBeVisible({ timeout: 20_000 });
  await name.fill('모바일');
  await page.getByRole('button', { name: '계정 만들기' }).click();
  await page.waitForTimeout(3000);
  await ev.shot(page, 'mobile-schedules', { fullPage: true });
  await page.goto('/devices');
  await page.waitForTimeout(1500);
  await ev.shot(page, 'mobile-devices', { fullPage: true });
  ev.note(`mobile devices: ring switch=${await page.getByRole('switch', { name: '이 브라우저에서 울리기' }).count()} text=${(await page.locator('#main').innerText()).replace(/\s+/g, ' ').slice(0, 400)}`);
  ev.note(`mobile problems: ${JSON.stringify(await pageProblems(page))}`);
  void TODAY;
  await ctx.close();
});
