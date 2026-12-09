import type { Page } from '@playwright/test';
import { addDays, personal, rule, TODAY } from './seed';
import { axe, expect, pageProblems, person, Phone, sid, signIn, test } from './support';

/* F10–F17: the schedule list, week calendar, peek create/edit, repeat and time zone, one-time alarms past and future, delete/undo, conflicts. */
test.describe.configure({ mode: 'serial' });

const SUBJECT = sid('sched');
const peek = (page: Page) => page.getByRole('region', { name: '일정 사이드 피크' });
async function setTime(page: Page, hh: number, mm: number) {
  await peek(page).getByRole('combobox', { name: '시', exact: true }).selectOption(String(hh));
  await peek(page).getByRole('combobox', { name: '분', exact: true }).selectOption(String(mm));
}
const seoulNow = () => { const d = new Date(Date.now() + 9 * 3_600_000); return { h: d.getUTCHours(), m: d.getUTCMinutes() }; };

test('F10 빈 상태 → 새 개인 일정(평일 반복) 만들기 → 목록, 다음 울림', async ({ browser, ev }) => {
  const p = await person(browser, ev, SUBJECT, '일정왕');
  await signIn(p, ev);
  await p.page.goto('/schedules');
  await expect(p.page.locator('#main h1')).toBeVisible();
  await p.page.waitForTimeout(1500);
  await ev.shot(p.page, 'empty');
  ev.note(`empty text: ${(await p.page.locator('#main').innerText()).replace(/\s+/g, ' ').slice(0, 300)}`);
  await p.page.getByRole('button', { name: '새 개인 일정' }).first().click();
  await expect(peek(p.page)).toBeVisible();
  await ev.shot(p.page, 'peek-new');
  ev.note(`save button on an untouched new peek: ${await peek(p.page).getByRole('button', { name: '저장' }).count()}`);
  ev.note(`peek-new axe: ${(await axe(p.page, ev, 'peek-new')).map((v) => `${v.id}(${v.impact})`).join(',')}`);
  await peek(p.page).getByRole('textbox', { name: '이름' }).fill('출근 준비');
  await setTime(p.page, 6, 40);
  // A new schedule opens with Monday–Friday on (the default): left as it is.
  ev.note(`default days: ${await peek(p.page).locator('.sub').first().innerText()}`);
  await ev.shot(p.page, 'peek-filled');
  await peek(p.page).getByRole('button', { name: '저장' }).click();
  await p.page.waitForTimeout(2000);
  await ev.shot(p.page, 'after-save');
  const row = p.page.locator('#main :is(tbody tr, li)', { hasText: '출근 준비' });
  await expect(row).toBeVisible();
  ev.note(`row: ${(await row.innerText()).replace(/\s+/g, ' ')}`);
  ev.note(`toasts: ${await p.page.getByRole('status').allInnerTexts()}`);
  ev.note(`problems: ${JSON.stringify(await pageProblems(p.page))}`);
  ev.note(`list axe: ${(await axe(p.page, ev, 'list')).map((v) => `${v.id}(${v.impact})`).join(',')}`);
  await p.context.close();
});

test('F11 피크 편집: 시각, 이름 바꾸기, 저장 안 하고 닫으면 확인, 키보드 Esc', async ({ browser, ev }) => {
  const p = await person(browser, ev, SUBJECT, '일정왕');
  await signIn(p, ev);
  await p.page.getByRole('button', { name: /출근 준비 사이드 피크로 열기/ }).first().click();
  await expect(peek(p.page)).toBeVisible();
  await setTime(p.page, 7, 5);
  await peek(p.page).getByRole('textbox', { name: '이름' }).fill('출근 준비 2');
  await ev.shot(p.page, 'dirty');
  await p.page.keyboard.press('Escape');
  await p.page.waitForTimeout(600);
  await ev.shot(p.page, 'escape-while-dirty');
  ev.note(`dialog on Esc: ${await p.page.locator('[role=dialog], [role=alertdialog]').allInnerTexts()}`);
  const stay = p.page.getByRole('button', { name: '계속 편집' });
  if (await stay.isVisible()) await stay.click();
  await peek(p.page).getByRole('button', { name: '저장' }).click();
  await p.page.waitForTimeout(2000);
  await expect(p.page.locator('#main :is(tbody tr, li)', { hasText: '출근 준비 2' })).toBeVisible();
  ev.note(`row after edit: ${(await p.page.locator('#main :is(tbody tr, li)', { hasText: '출근 준비 2' }).innerText()).replace(/\s+/g, ' ')}`);
  await ev.shot(p.page, 'edited');
  await p.context.close();
});

test('F12 반복(주말), 시간대(뉴욕): 다음 울림이 그 시간대 기준으로 맞는지', async ({ browser, ev }) => {
  const p = await person(browser, ev, SUBJECT, '일정왕');
  await signIn(p, ev);
  await p.page.getByRole('button', { name: '새 개인 일정' }).first().click();
  await peek(p.page).getByRole('textbox', { name: '이름' }).fill('뉴욕 회의');
  await setTime(p.page, 9, 0);
  for (const d of ['월요일', '화요일', '수요일', '목요일', '금요일', '토요일', '일요일']) await peek(p.page).getByRole('button', { name: d }).click();
  ev.note(`days now: ${await peek(p.page).locator('.sub').first().innerText()}`);
  const tz = peek(p.page).getByRole('combobox', { name: '시간대' });
  const options = await tz.locator('option').allInnerTexts();
  ev.note(`zone options (${options.length}): ${options.slice(0, 12).join(' | ')}`);
  const ny = options.find((o) => /뉴욕|New York/.test(o));
  if (ny) await tz.selectOption({ label: ny }); else ev.note('no New York in the zone list');
  await ev.shot(p.page, 'peek-ny');
  await peek(p.page).getByRole('button', { name: '저장' }).click();
  await p.page.waitForTimeout(2500);
  const row = p.page.locator('#main :is(tbody tr, li)', { hasText: '뉴욕 회의' });
  await expect(row).toBeVisible();
  ev.note(`ny row: ${(await row.innerText()).replace(/\s+/g, ' ')}`);
  await ev.shot(p.page, 'list-ny');
  await p.context.close();
});

test('F13 한 번 알람: 지난 시각으로 만들면, 미래 한 번, 이미 지난 한 번(꺼짐 표시와 다시 켜기)', async ({ browser, ev }) => {
  const phone = await Phone.enrolled(SUBJECT, '일정왕', `phone-${SUBJECT}`);
  await personal(phone, '지난 택배', rule('00:05', 0, { startDate: TODAY }));
  await personal(phone, '모레 병원', rule('08:15', 0, { startDate: addDays(TODAY, 2) }));
  const p = await person(browser, ev, SUBJECT, '일정왕');
  await signIn(p, ev);
  await p.page.getByRole('button', { name: '새 개인 일정' }).first().click();
  await peek(p.page).getByRole('textbox', { name: '이름' }).fill('방금 지난 한 번');
  for (const d of ['월요일', '화요일', '수요일', '목요일', '금요일']) await peek(p.page).getByRole('button', { name: d }).click();
  ev.note(`days now: ${await peek(p.page).locator('.sub').first().innerText()}`);
  const now = seoulNow();
  const past = now.m >= 2 ? { h: now.h, m: now.m - 2 } : { h: (now.h + 23) % 24, m: 58 };
  await setTime(p.page, past.h, past.m);
  ev.note(`one-time at ${past.h}:${past.m} (Seoul now ${now.h}:${now.m})`);
  await ev.shot(p.page, 'peek-past-once');
  await peek(p.page).getByRole('button', { name: '저장' }).click();
  await p.page.waitForTimeout(2500);
  await ev.shot(p.page, 'after-past-once');
  const showOff = p.page.getByRole('checkbox', { name: '꺼진 일정도 보기' }).or(p.page.getByRole('switch', { name: '꺼진 일정도 보기' }));
  if (await showOff.count()) await showOff.first().check().catch(() => showOff.first().click());
  await p.page.waitForTimeout(800);
  for (const title of ['방금 지난 한 번', '지난 택배', '모레 병원']) {
    const row = p.page.locator('#main :is(tbody tr, li)', { hasText: title });
    ev.note(`${title}: ${(await row.count()) ? (await row.first().innerText()).replace(/\s+/g, ' ') : '(목록에 없음)'}`);
  }
  await ev.shot(p.page, 'list-with-off', { fullPage: true });
  // Switch the spent one on again: it moves ahead.
  const sw = p.page.getByRole('switch', { name: /지난 택배/ });
  if (await sw.count()) {
    ev.note(`spent switch checked=${await sw.first().isChecked()}`);
    await sw.first().click();
    await p.page.waitForTimeout(2000);
    ev.note(`after on: ${(await p.page.locator('#main :is(tbody tr, li)', { hasText: '지난 택배' }).first().innerText()).replace(/\s+/g, ' ')}`);
    ev.note(`toasts: ${await p.page.getByRole('status').allInnerTexts()}`);
  }
  await ev.shot(p.page, 'spent-on-again');
  await p.context.close();
});

test('F14 주간 캘린더: 이번 주 7칸, 일정 위치, 오늘 표시', async ({ browser, ev }) => {
  const p = await person(browser, ev, SUBJECT, '일정왕');
  await signIn(p, ev);
  await p.page.getByRole('radio', { name: '주간' }).or(p.page.getByRole('button', { name: '주간' })).or(p.page.getByRole('tab', { name: '주간' })).first().click();
  await p.page.waitForTimeout(1500);
  await ev.shot(p.page, 'week', { fullPage: true });
  const week = p.page.getByRole('list', { name: '이번 주 일정' });
  ev.note(`week: ${(await week.innerText()).replace(/\s+/g, ' ').slice(0, 600)}`);
  ev.note(`url: ${p.page.url()}`);
  ev.note(`week axe: ${(await axe(p.page, ev, 'week')).map((v) => `${v.id}(${v.impact})`).join(',')}`);
  await p.context.close();
});

test('F15 일정 삭제, 실행 취소: 웹에 삭제 수단이 있는지', async ({ browser, ev }) => {
  const p = await person(browser, ev, SUBJECT, '일정왕');
  await signIn(p, ev);
  await p.page.getByRole('button', { name: /출근 준비 2 사이드 피크로 열기/ }).first().click();
  await expect(peek(p.page)).toBeVisible();
  const del = p.page.getByRole('button', { name: /삭제|지우기/ });
  ev.note(`delete buttons in the peek: ${await del.count()}`);
  await ev.shot(p.page, 'peek-no-delete', { fullPage: true });
  // The row's own menu (right click / more) if any.
  await p.page.keyboard.press('Escape');
  const more = p.page.locator('#main :is(tbody tr, li)', { hasText: '출근 준비 2' }).getByRole('button');
  ev.note(`row buttons: ${(await more.allInnerTexts()).join(' | ')} / aria: ${await more.evaluateAll((b) => b.map((x) => x.getAttribute('aria-label')).join(' | '))}`);
  await p.context.close();
});

test('F16 충돌: 같은 브라우저 두 탭에서 같은 일정을 동시에 편집', async ({ browser, ev }) => {
  const p = await person(browser, ev, SUBJECT, '일정왕');
  await signIn(p, ev);
  const a = p.page;
  const b = await p.context.newPage();
  await b.goto('/schedules');
  await expect(b.locator('#main h1')).toBeVisible();
  for (const tab of [a, b]) {
    await tab.getByRole('button', { name: /출근 준비 2 사이드 피크로 열기/ }).first().click();
    await expect(peek(tab)).toBeVisible();
  }
  await setTime(b, 8, 10);
  await peek(b).getByRole('button', { name: '저장' }).click();
  await b.waitForTimeout(2000);
  await ev.shot(b, 'tab-b-saved');
  await a.waitForTimeout(1500);
  await ev.shot(a, 'tab-a-before-save');
  ev.note(`tab A peek time before edit: ${await peek(a).getByRole('combobox', { name: '시', exact: true }).inputValue()}:${await peek(a).getByRole('combobox', { name: '분', exact: true }).inputValue()}`);
  await peek(a).getByRole('textbox', { name: '이름' }).fill('탭 A 이름');
  await setTime(a, 9, 20);
  await peek(a).getByRole('button', { name: '저장' }).click();
  await a.waitForTimeout(2500);
  await ev.shot(a, 'tab-a-conflict');
  const dialog = a.locator('[role=dialog], [role=alertdialog]');
  ev.note(`conflict dialog: ${(await dialog.allInnerTexts()).join(' / ').replace(/\s+/g, ' ').slice(0, 700)}`);
  if (await dialog.count()) {
    ev.note(`conflict axe: ${(await axe(a, ev, 'conflict')).map((v) => `${v.id}(${v.impact})`).join(',')}`);
    const apply = a.getByRole('button', { name: '고른 대로 저장' });
    if (await apply.isVisible()) await apply.click();
    await a.waitForTimeout(2500);
    await ev.shot(a, 'after-resolve');
  }
  const rowA = a.locator('#main :is(tbody tr, li)', { hasText: /탭 A 이름|출근 준비 2/ }).first();
  ev.note(`tab A row: ${(await rowA.innerText()).replace(/\s+/g, ' ')}`);
  await b.waitForTimeout(3000);
  const rowB = b.locator('#main :is(tbody tr, li)', { hasText: /탭 A 이름|출근 준비 2/ }).first();
  ev.note(`tab B row (no reload): ${(await rowB.innerText()).replace(/\s+/g, ' ')}`);
  await ev.shot(b, 'tab-b-after');
  await p.context.close();
});
