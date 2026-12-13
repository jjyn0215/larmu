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

// V4 review.
test('[P1] a narrow main column in a window from 600 (the strip): the page scrolls to its last alarm; “오늘” is there at every width', async ({ page }) => {
  // A Wednesday: the sample's alarms are Monday to Friday, so on a weekend today's list is empty and nothing scrolls (CI,
  // Sunday 2026-12-13).
  await page.clock.setFixedTime(new Date('2026-12-16T10:00:00'));
  await open(page, 700, 360);
  await expect(page.locator('.wk-day')).toBeVisible();
  const main = page.locator('#main');
  expect(await main.evaluate((m) => getComputedStyle(m).overflowY)).not.toBe('hidden');
  const last = page.getByRole('tabpanel').getByRole('button').last();
  await last.scrollIntoViewIfNeeded();
  await expect(last).toBeInViewport();
  expect(await main.evaluate((m) => m.scrollTop + window.scrollY)).toBeGreaterThan(0);
  for (const width of [390, 700, 1440]) {
    await page.setViewportSize({ width, height: 900 });
    await page.getByRole('button', { name: '다음 주' }).click();
    const today = page.getByRole('button', { name: '오늘' });
    await expect(today).toBeVisible();
    await today.click();
    await expect(page.locator('.wc[aria-current="date"], .strip .today').first()).toBeVisible();
  }
  // The editor beside a narrow main column (1024): the strip, “오늘” still there.
  await page.setViewportSize({ width: 1024, height: 900 });
  await page.getByRole('button', { name: '다음 주' }).click();
  await page.getByRole('button', { name: '이전 주' }).click();
  await page.locator('.flag, .tl button').first().click();
  await expect(page.getByRole('complementary', { name: '알람 편집' })).toBeVisible();
  await expect(page.locator('.wk-day')).toBeVisible();
  await expect(page.getByRole('button', { name: '오늘' })).toBeVisible();
});

test('[P2-1] across widths (rail, sidebar, with the editor) every flag, half or whole, is 44 wide to press', async ({ page }) => {
  await open(page, 1440);
  const narrow: string[] = [];
  const lanes = new Set<string>(); // whether the sweep met both: halves side by side, and close ones one below the other
  const sizes = [...Array.from({ length: 41 }, (_, i) => 700 + i * 8), ...Array.from({ length: 12 }, (_, i) => 1024 + i * 22)];
  for (const width of sizes) {
    await page.setViewportSize({ width, height: 900 });
    await page.waitForTimeout(60);
    if (await page.locator('.wk-grid').count()) lanes.add((await page.locator('.flag.half').count()) ? 'two' : 'one');
    narrow.push(...await page.evaluate((w) => [...document.querySelectorAll<HTMLElement>('.flag')].filter((f) => f.offsetParent)
      .map((f) => ({ w, cls: f.className, width: f.getBoundingClientRect().width, after: parseFloat(getComputedStyle(f, '::after').width) }))
      .filter((f) => f.width < 44 - 1 / 16 || f.after < 44 - 1 / 16).map((f) => `${f.w}: ${f.cls} ${f.width.toFixed(2)} / ${f.after}`), width));
  }
  expect(narrow).toEqual([]);
  expect([...lanes].sort()).toEqual(['one', 'two']);
});

test('[P2-3] 390: a long name in the day list wraps, all of it seen', async ({ page }) => {
  await open(page, 390, 844);
  const name = page.getByRole('tabpanel').locator('button > span').first();
  await name.evaluate((el) => { el.textContent = '아주 긴 이름의 아침 알람 일정이 화면 폭보다 길어도 끝까지 보여요'; });
  expect(await name.evaluate((el) => el.scrollWidth <= el.clientWidth + 1 && el.getBoundingClientRect().height > parseFloat(getComputedStyle(el).lineHeight) * 1.5)).toBe(true);
});
