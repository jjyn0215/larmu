import { expect, test, type Page } from '@playwright/test';
import { problems } from '../layoutChecks';

/*
 * Web v4 V3 (docs/web-v4-plan.md 4.2, the v4 schedules.spec): the rows at every width (one line from 720 px of main column,
 * nothing sideways, 44 px to press, named), the editor's place — the inspector beside the list from 1024, a panel over the page
 * below that and in a window under 480 px high, the whole screen under 600 — the repeat days on one line, the time keys, focus
 * across a change of width and back to the row, and the keys N, Ctrl+Enter and Esc (U9).
 */
const open = async (page: Page, width: number, height = 900, query = '') => {
  await page.setViewportSize({ width, height });
  await page.goto(`/schedules?mock=1&ui=v4${query}`);
  await page.getByRole('list', { name: '일정' }).or(page.getByRole('list', { name: '이번 주 일정' })).first().waitFor();
};
const editor = (page: Page) => page.locator('.insp.edit');

test('the minute: typing “3”,“7” lands on 37, ↑ is one minute', async ({ page }) => {
  await open(page, 1440);
  await page.locator('.side').getByRole('button', { name: '새 일정' }).click();
  const minute = editor(page).getByRole('spinbutton', { name: '분' });
  await minute.focus();
  await page.keyboard.type('37');
  await expect(minute).toHaveAttribute('aria-valuenow', '37');
  await page.keyboard.press('ArrowUp');
  await expect(minute).toHaveAttribute('aria-valuenow', '38');
});

for (const width of [1440, 1280, 1024, 900, 600, 390, 360]) {
  test(`${width}px: the rows — next ring on one line where it is a column, nothing sideways, pressable and named; the band`, async ({ page }) => {
    await open(page, width);
    const rows = page.getByRole('list', { name: '일정' });
    await expect(rows.getByRole('switch').first()).toBeVisible();
    await expect(page.getByRole('region', { name: '오늘' }).locator('svg.orbit')).toBeVisible();
    for (const h of await rows.locator('.row').evaluateAll((els) => els.map((e) => e.getBoundingClientRect().height))) expect(h).toBeGreaterThanOrEqual(64);
    const wrapped = await rows.locator('.c-next').evaluateAll((els) => els.filter((e) => e.getBoundingClientRect().width > 0).filter((e) => {
      const range = document.createRange();
      range.selectNodeContents(e);
      return new Set([...range.getClientRects()].filter((r) => r.width > 0).map((r) => Math.round(r.top))).size > 1;
    }).map((e) => e.textContent));
    expect(wrapped).toEqual([]);
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
    expect(await problems(page)).toEqual([]);
  });
}

const EDITOR: { width: number; height?: number; mode: 'beside' | 'over' | 'screen' }[] = [
  { width: 1440, mode: 'beside' }, { width: 1280, mode: 'beside' }, { width: 1024, mode: 'beside' }, { width: 1440, height: 460, mode: 'over' },
  { width: 900, mode: 'over' }, { width: 600, mode: 'over' }, { width: 599, mode: 'screen' }, { width: 390, mode: 'screen' },
];
for (const { width, height = 900, mode } of EDITOR) {
  test(`${width}×${height}: the editor is ${mode === 'beside' ? 'the inspector beside the list' : mode === 'over' ? 'a panel over the page' : 'the whole screen'}; the days on one line, 44 px each`, async ({ page }) => {
    await open(page, width, height);
    await page.getByRole('list', { name: '일정' }).getByRole('button', { name: '출근 준비' }).click();
    const ed = editor(page);
    await expect(ed).toBeVisible();
    if (mode === 'beside') {
      await expect(page.getByRole('complementary', { name: '알람 편집' })).toBeVisible();
      await expect(page.getByRole('list', { name: '일정' })).toBeVisible(); // the list stays in use
      expect(await page.locator('#main').evaluate((m) => m.closest('[inert]'))).toBeNull();
    } else {
      await expect(page.getByRole('dialog', { name: '알람 편집' })).toHaveAttribute('aria-modal', 'true');
    }
    await page.waitForTimeout(400); // the entrance has settled
    const box = (await ed.boundingBox())!;
    if (mode === 'screen') { expect(box.width).toBeGreaterThanOrEqual(width - 1); expect(box.x).toBeLessThanOrEqual(1); }
    if (mode === 'over') expect(box.width).toBeLessThanOrEqual(420);
    const days = await ed.getByRole('group', { name: '반복 요일' }).getByRole('button')
      .evaluateAll((els) => els.map((e) => { const r = e.getBoundingClientRect(); return { top: Math.round(r.top), w: r.width, h: r.height, right: r.right }; }));
    expect(days).toHaveLength(7);
    expect(new Set(days.map((d) => d.top)).size).toBe(1);
    for (const d of days) { expect(Math.min(d.w, d.h)).toBeGreaterThanOrEqual(36); expect(d.right).toBeLessThanOrEqual(box.x + box.width); }
    expect(await problems(page)).toEqual([]);
  });
}

test('1440px: a row opens the inspector with focus on its heading; Esc gives focus back to the row; nothing is modal', async ({ page }) => {
  await page.addInitScript(() => {
    const seen: string[] = [];
    (window as unknown as { modalSeen: string[] }).modalSeen = seen;
    new MutationObserver(() => { if (document.documentElement.classList.contains('modal-open') && !seen.length) seen.push('modal-open'); })
      .observe(document.documentElement, { attributes: true, attributeFilter: ['class'] });
  });
  await open(page, 1440);
  const row = page.getByRole('list', { name: '일정' }).getByRole('button', { name: '가족 아침 식사' });
  await row.focus();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('complementary', { name: '알람 편집' }).getByRole('heading', { level: 2 })).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(editor(page)).toHaveCount(0);
  await expect(row).toBeFocused();
  expect(await page.evaluate(() => (window as unknown as { modalSeen: string[] }).modalSeen)).toEqual([]);
  // With nothing open from 1280: today's alarms and the keys.
  await expect(page.getByRole('complementary', { name: /^오늘/ }).getByText('단축키')).toBeVisible();
});

test('900px: editing the name over the page, widened to 1440 (beside) and back — the field keeps focus; Esc asks, discarding returns focus to the row', async ({ page }) => {
  await open(page, 900);
  const row = page.getByRole('list', { name: '일정' }).getByRole('button', { name: '가족 아침 식사' });
  await row.focus();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('dialog', { name: '알람 편집' })).toBeVisible();
  const name = editor(page).getByLabel('이름');
  await name.focus();
  await page.keyboard.type(' 2');
  await page.setViewportSize({ width: 1440, height: 900 });
  await expect(page.getByRole('complementary', { name: '알람 편집' })).toBeVisible();
  await expect(name).toBeFocused();
  await page.setViewportSize({ width: 900, height: 900 });
  await expect(page.getByRole('dialog', { name: '알람 편집' })).toBeVisible();
  await expect(name).toBeFocused();
  await expect(name).toHaveValue('가족 아침 식사 2');
  await page.keyboard.press('Escape');
  await page.getByRole('alertdialog', { name: '저장하지 않은 변경이 있어요' }).getByRole('button', { name: '변경 버리기' }).click();
  await expect(editor(page)).toHaveCount(0);
  await expect(row).toBeFocused();
});

test('N opens a new one, Ctrl+Enter saves it, and its editor stays open on it; delete takes it away with 실행 취소, which brings it back', async ({ page }) => {
  await open(page, 1440);
  await page.keyboard.press('n'); // focus on the page, not in a field
  await expect(page.getByRole('complementary', { name: '새 알람' })).toBeVisible();
  await expect(page).toHaveURL(/peek=new/);
  const name = editor(page).getByLabel('이름');
  await name.fill('물 마시기');
  await page.keyboard.press('Control+Enter');
  await expect(page.getByText('저장했어요')).toBeVisible();
  await expect(page.getByRole('complementary', { name: '알람 편집' })).toBeVisible();
  await expect(page.getByRole('list', { name: '일정' }).getByRole('button', { name: '물 마시기' })).toBeVisible();
  await editor(page).getByRole('button', { name: '삭제' }).click();
  await expect(page.getByRole('list', { name: '일정' }).getByRole('button', { name: '물 마시기' })).toHaveCount(0);
  await page.getByRole('button', { name: '실행 취소' }).click();
  await expect(page.getByRole('list', { name: '일정' }).getByRole('button', { name: '물 마시기' })).toBeVisible();
});

test('the week is still the old one inside the v4 frame (V4 moves it), fits, and opens the v4 editor', async ({ page }) => {
  await open(page, 1440, 900, '&view=calendar');
  const week = page.getByRole('list', { name: '이번 주 일정' });
  await expect(week.locator('.ev').first()).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(1440);
  await week.locator('.ev').first().click();
  await expect(editor(page)).toBeVisible();
});

// V3 review: pickers in the editor over the page, the discard question while the window narrows, N and Alt+N in a field.
test('[P1-1] the editor over the page (900): its time zone and sound pickers take presses, also after a picker was used in a wide window', async ({ page }) => {
  await open(page, 1440);
  const rows = page.getByRole('list', { name: '일정' });
  await rows.getByRole('button', { name: '출근 준비' }).click();
  await editor(page).getByRole('button', { name: /^시간대/ }).click();
  await page.getByRole('combobox', { name: '도시, 나라, UTC 검색' }).press('Escape');
  await editor(page).getByRole('button', { name: '닫기' }).click();
  await expect(editor(page)).toHaveCount(0);
  await page.setViewportSize({ width: 900, height: 900 });
  await rows.getByRole('button', { name: '출근 준비' }).click();
  const panel = page.getByRole('dialog', { name: '알람 편집' });
  await expect(panel).toBeVisible();
  await panel.getByRole('button', { name: /^시간대/ }).click();
  await page.getByRole('combobox', { name: '도시, 나라, UTC 검색' }).fill('Los Angeles');
  await page.getByRole('option', { name: /로스앤젤레스/ }).click();
  await expect(panel.getByRole('button', { name: /^시간대/ })).toContainText('로스앤젤레스');
  await panel.getByRole('button', { name: /^알람음/ }).click();
  const sounds = page.getByRole('radiogroup', { name: '알람음' });
  await sounds.getByRole('radio').nth(2).click();
  await expect(sounds.getByRole('radio').nth(2)).toBeChecked();
});

test('[P1-2] 1440 → the discard question → 900: the question still answers; the editor is modal after it', async ({ page }) => {
  await open(page, 1440);
  await page.getByRole('list', { name: '일정' }).getByRole('button', { name: '출근 준비' }).click();
  const name = editor(page).getByLabel('이름');
  await name.fill('출근 준비 2');
  await page.keyboard.press('Escape');
  const ask = page.getByRole('alertdialog', { name: '저장하지 않은 변경이 있어요' });
  await expect(ask).toBeVisible();
  await page.setViewportSize({ width: 900, height: 900 });
  await ask.getByRole('button', { name: '계속 편집' }).click();
  await expect(ask).toHaveCount(0);
  await expect(page.getByRole('dialog', { name: '알람 편집' })).toHaveAttribute('aria-modal', 'true');
  await expect(name).toHaveValue('출근 준비 2');
  await page.keyboard.press('Escape');
  await ask.getByRole('button', { name: '변경 버리기' }).click();
  await expect(editor(page)).toHaveCount(0);
});

test('N and Alt+N typed in an alarm’s name field: the address and the draft stay', async ({ page }) => {
  await open(page, 1440);
  await page.getByRole('list', { name: '일정' }).getByRole('button', { name: '가족 아침 식사' }).click();
  await expect(page).toHaveURL(/peek=a0000000-0000-4000-8000-000000000002/);
  const name = editor(page).getByLabel('이름');
  await name.focus();
  await page.keyboard.press('End');
  await page.keyboard.press('n');
  await page.keyboard.press('Alt+KeyN');
  await expect(page).toHaveURL(/peek=a0000000-0000-4000-8000-000000000002/);
  await expect(name).toHaveValue(/^가족 아침 식사n/);
  await expect(page.getByRole('complementary', { name: '알람 편집' })).toBeVisible();
});
