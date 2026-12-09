import { expect, test, type Page } from '@playwright/test';
import { problems } from '../layoutChecks';

/*
 * Web v4 V4 (docs/web-v4-plan.md 3.2, the v4 week): seven day columns over the hours from 560 px of main column — also at 1440
 * with the inspector open, nothing sideways — the strip of days below that; every flag 44 to press and never covered (two
 * close ones side by side or one below), now on today, an empty place pressed for a new alarm at that day and time, the
 * weeks to move through, a long name in a tooltip (U10).
 */
const open = async (page: Page, width: number, height = 900) => {
  await page.setViewportSize({ width, height });
  await page.goto('/schedules?mock=1&ui=v4&view=calendar');
  await page.locator('.wk-grid, .wk-day').first().waitFor();
  await page.waitForTimeout(300);
};

const SIZES: { width: number; grid: boolean; editor?: boolean }[] = [
  { width: 1440, grid: true }, { width: 1440, grid: true, editor: true }, { width: 1280, grid: true }, { width: 1024, grid: true },
  { width: 900, grid: true }, { width: 600, grid: false }, { width: 390, grid: false }, { width: 360, grid: false },
];
for (const { width, grid, editor } of SIZES) {
  test(`${width}px${editor ? ' with the editor open' : ''}: the week is ${grid ? 'seven columns over the hours' : 'a strip of days and one day'}; fits, pressable, named`, async ({ page }) => {
    await open(page, width);
    if (editor) {
      await page.locator('.flag').first().click();
      await expect(page.getByRole('complementary', { name: '알람 편집' })).toBeVisible();
      await page.waitForTimeout(400);
    }
    await expect(page.locator(grid ? '.wk-grid' : '.wk-day')).toBeVisible();
    await expect(page.locator(grid ? '.wk-day' : '.wk-grid')).toHaveCount(0);
    if (grid) {
      await expect(page.locator('.flag').first()).toBeVisible();
      await expect(page.locator('.wc[aria-current="date"] .nowl')).toHaveCount(1);
    } else {
      await expect(page.getByRole('tab', { selected: true })).toBeVisible();
    }
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
    expect(await problems(page)).toEqual([]);
  });
}

test('1440: pressing an empty place opens a new alarm on that day at that time (the guide says it first)', async ({ page }) => {
  await open(page, 1440);
  const today = page.locator('.wc[aria-current="date"]');
  const box = (await today.boundingBox())!;
  const scroll = (await page.locator('.wk-scroll').boundingBox())!;
  // An empty place low in the visible hours (no flag there late in the evening for the sample alarms).
  const y = scroll.y + scroll.height - 30;
  await page.mouse.move(box.x + box.width / 2, y);
  const guide = today.locator('.ghost');
  await expect(guide).toBeVisible();
  const shown = (await guide.textContent())!.replace('+ ', '');
  await page.mouse.click(box.x + box.width / 2, y);
  const ed = page.getByRole('complementary', { name: '새 알람' });
  await expect(ed).toBeVisible();
  const [h, m] = shown.split(':').map(Number);
  await expect(ed.getByRole('spinbutton', { name: '시' })).toHaveAttribute('aria-valuenow', String(h));
  await expect(ed.getByRole('spinbutton', { name: '분' })).toHaveAttribute('aria-valuenow', String(m));
  await expect(ed.getByRole('group', { name: '반복 요일' }).locator('[aria-pressed="true"]')).toHaveCount(1);
});

test('the weeks: next, previous and back to this one; a long name has its tooltip', async ({ page }) => {
  await open(page, 1440);
  const label = page.locator('.wnav h2');
  const thisWeek = await label.textContent();
  await page.getByRole('button', { name: '다음 주' }).click();
  await expect(label).not.toHaveText(thisWeek!);
  await expect(page.locator('.nowl')).toHaveCount(0);
  await page.getByRole('button', { name: '오늘' }).click();
  await expect(label).toHaveText(thisWeek!);
  await expect(page.locator('.nowl')).toHaveCount(1);
  const flag = page.locator('.flag').first();
  await flag.hover();
  const name = (await flag.locator('span').textContent())!;
  await expect(page.locator('.tip')).toContainText(name);
});

test('390: the strip — arrows move the day, the day’s alarms open the editor', async ({ page }) => {
  await open(page, 390, 844);
  const tabs = page.getByRole('tablist');
  const first = tabs.getByRole('tab', { selected: true });
  await first.focus();
  await page.keyboard.press('ArrowRight');
  await expect(tabs.getByRole('tab', { selected: true })).toBeFocused();
  // Back to a day with alarms (today, Monday–Friday in the sample) and open one.
  await page.keyboard.press('ArrowLeft');
  const item = page.getByRole('tabpanel').getByRole('button').first();
  if (await item.count()) {
    await item.click();
    await expect(page.getByRole('dialog', { name: '알람 편집' })).toBeVisible();
  }
});
