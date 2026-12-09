import { expect, test, type Page } from '@playwright/test';
import { problems } from '../layoutChecks';

/*
 * Web v4 V2 (docs/web-v4-plan.md 4.2, the v4 nav.spec): the frame by width — sidebar from 1024, rail 600–1023, bar on top and
 * tab bar under 600 — with no fold button and no drawer; the page shown marked in the nav; a link moves focus to the new
 * page's heading; the tab bar's Tab order; every width fits, every control 44 px to press and named.
 */
const WIDTHS = [360, 390, 600, 768, 900, 1024, 1200, 1280, 1440];
const kind = (w: number) => (w >= 1024 ? 'sidebar' : w >= 600 ? 'rail' : 'tabbar');
const open = async (page: Page, width: number, path = '/account') => {
  await page.setViewportSize({ width, height: 900 });
  await page.goto(`${path}?mock=1&ui=v4`);
  await page.getByRole('heading', { level: 1 }).waitFor();
};

for (const width of WIDTHS) {
  test(`${width}px: the ${kind(width)}, the page marked, fits and pressable`, async ({ page }) => {
    await open(page, width);
    const side = page.locator('.side');
    const tabbar = page.locator('.tabbar');
    if (kind(width) === 'tabbar') {
      await expect(side).toBeHidden();
      await expect(tabbar).toBeVisible();
      await expect(page.locator('.mtop')).toBeVisible();
    } else {
      await expect(side).toBeVisible();
      await expect(tabbar).toBeHidden();
      const w = (await side.boundingBox())!.width;
      expect(kind(width) === 'sidebar' ? w > 200 : w < 100, `side ${w}`).toBe(true);
    }
    const nav = page.getByRole('navigation', { name: '관리 메뉴' });
    await expect(nav).toHaveCount(1); // the other one is not displayed
    await expect(nav.getByRole('link', { name: '계정' })).toHaveAttribute('aria-current', 'page');
    await expect(page.getByRole('button', { name: /메뉴 (열기|닫기)|사이드바/ })).toHaveCount(0); // no drawer, no fold
    expect(await problems(page)).toEqual([]);
  });
}

test('a nav link opens its page and moves focus to its heading (sidebar); an old page inside the frame', async ({ page }) => {
  // Every page of the nav is v4 from V6; the dev-only catalogue of the old components is the old page left in the frame.
  await open(page, 1440, '/_catalog');
  const old = page.getByRole('heading', { level: 1, name: /catalogue/ });
  expect(await old.evaluate((el) => !!el.closest('[data-v3]'))).toBe(true);
  await page.getByRole('navigation', { name: '관리 메뉴' }).getByRole('link', { name: '기기' }).click();
  const h1 = page.getByRole('heading', { level: 1, name: '기기' });
  await expect(h1).toBeFocused();
  await expect(page.getByRole('navigation', { name: '관리 메뉴' }).getByRole('link', { name: '기기' })).toHaveAttribute('aria-current', 'page');
  expect(await h1.evaluate((el) => !!el.closest('[data-v3]'))).toBe(false); // v4 from V6
  await page.getByRole('navigation', { name: '관리 메뉴' }).getByRole('link', { name: '일정' }).click();
  const schedules = page.getByRole('heading', { level: 1, name: '일정' });
  await expect(schedules).toBeFocused();
  expect(await schedules.evaluate((el) => !!el.closest('[data-v3]'))).toBe(false); // v4 from V3
});

test('the tab bar (390): Tab goes through it in order; a tab opens its page, focus on its heading', async ({ page }) => {
  await open(page, 390);
  const tabs = page.getByRole('navigation', { name: '관리 메뉴' }).getByRole('link');
  await expect(tabs).toHaveText(['일정', '그룹', '기기', '계정']);
  await tabs.first().focus();
  for (const name of ['그룹', '기기', '계정']) {
    await page.keyboard.press('Tab');
    await expect(page.getByRole('navigation', { name: '관리 메뉴' }).getByRole('link', { name })).toBeFocused();
  }
  await tabs.nth(1).click();
  await expect(page.getByRole('heading', { level: 1, name: '그룹' })).toBeFocused();
  await expect(page.getByRole('navigation', { name: '관리 메뉴' }).getByRole('link', { name: '그룹' })).toHaveAttribute('aria-current', 'page');
});

test('the skip link goes to the main panel', async ({ page }) => {
  await open(page, 1440);
  await page.keyboard.press('Tab');
  const skip = page.getByRole('link', { name: '본문으로 건너뛰기' });
  await expect(skip).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(page.locator('#main')).toBeFocused();
});

test('390px: a toast stands above the tab bar, never on it — every tab is still pressed where it is drawn', async ({ page, context }) => {
  await open(page, 390, '/account');
  await context.setOffline(true);
  await page.getByRole('radiogroup', { name: '시간 형식' }).getByRole('radio', { name: '12시간' }).click(); // offline: a toast says so
  const toast = page.locator('.toast-region .toast').first();
  await expect(toast).toBeVisible();
  await context.setOffline(false);
  const bar = (await page.locator('.tabbar').boundingBox())!;
  const box = (await toast.boundingBox())!;
  expect(box.y + box.height, `toast bottom ${box.y + box.height}, tab bar top ${bar.y}`).toBeLessThanOrEqual(bar.y);
  const tabs = page.locator('.tabbar a');
  for (let i = 0; i < (await tabs.count()); i++) {
    const r = (await tabs.nth(i).boundingBox())!;
    // what is at the middle of the tab (where a thumb presses it) is the tab
    expect(await tabs.nth(i).evaluate((a, [x, y]) => a.contains(document.elementFromPoint(x, y)), [r.x + r.width / 2, r.y + r.height / 2])).toBe(true);
  }
  await expect(toast).toBeVisible(); // still there while the tabs are pressed
  await page.locator('.tabbar').getByRole('link', { name: '그룹' }).click();
  await expect(page).toHaveURL(/\/groups$/);
  await expect(page.locator('.tabbar').getByRole('link', { name: '그룹' })).toHaveAttribute('aria-current', 'page');
});
