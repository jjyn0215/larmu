import { expect, test } from '@playwright/test';

/*
 * Web v4 from V8 (docs/web-v4-plan.md 3.2, app/uiFlag.ts buildDefaultV4): on by default — the v4 frame, nothing of the old
 * shell; `?ui=v3` turns the old frame back on for this browser (kept, for two weeks after V8), `?ui=v4` on again (kept). This
 * spec's browser starts with no kept choice (playwright.config.ts: only the old screens' specs start with `"v4": false`).
 */
const isV4 = (page: import('@playwright/test').Page) => page.evaluate(() => ({
  root: document.documentElement.classList.contains('v4'), oldShell: !!document.querySelector('.shell'), b2: getComputedStyle(document.documentElement).getPropertyValue('--b2-text').trim(),
}));

test('on by default; ?ui=v3 off and kept; ?ui=v4 on again and kept', async ({ page }) => {
  await page.goto('/schedules?mock=1');
  await page.getByRole('heading', { level: 1, name: '일정' }).waitFor();
  await expect.poll(() => isV4(page)).toMatchObject({ root: true, oldShell: false });
  expect((await isV4(page)).b2).not.toBe('');
  expect(await page.evaluate(() => localStorage.getItem('larmu.web.ui'))).toBeNull(); // the default is not written down
  await page.goto('/account?mock=1&ui=v3');
  await page.getByRole('heading', { level: 1, name: '계정' }).waitFor();
  expect(await isV4(page)).toEqual({ root: false, oldShell: true, b2: '' });
  await page.goto('/groups?mock=1');
  await page.getByRole('heading', { level: 1, name: '그룹' }).waitFor();
  expect((await isV4(page)).oldShell).toBe(true); // kept
  await page.goto('/groups?mock=1&ui=v4');
  await page.getByRole('heading', { level: 1, name: '그룹' }).waitFor();
  await expect.poll(() => isV4(page)).toMatchObject({ root: true, oldShell: false });
  await page.goto('/devices?mock=1');
  await page.getByRole('heading', { level: 1, name: '기기' }).waitFor();
  expect((await isV4(page)).root).toBe(true); // kept
});
