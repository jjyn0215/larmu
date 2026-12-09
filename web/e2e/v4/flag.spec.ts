import { expect, test } from '@playwright/test';

/*
 * Web v4 V2 (docs/web-v4-plan.md 3.1, U1): off by default — the old frame, nothing of B2 on the page; `?ui=v4` turns the v4
 * frame on for this browser (kept), `?ui=v3` off again (kept).
 */
const isV4 = (page: import('@playwright/test').Page) => page.evaluate(() => ({
  root: document.documentElement.classList.contains('v4'), oldShell: !!document.querySelector('.shell'), b2: getComputedStyle(document.documentElement).getPropertyValue('--b2-text').trim(),
}));

test('off by default; ?ui=v4 on and kept; ?ui=v3 off and kept', async ({ page }) => {
  await page.goto('/schedules?mock=1');
  await page.getByRole('heading', { level: 1, name: '일정' }).waitFor();
  expect(await isV4(page)).toEqual({ root: false, oldShell: true, b2: '' });
  await page.goto('/schedules?mock=1&ui=v4');
  await page.getByRole('heading', { level: 1, name: '일정' }).waitFor();
  await expect.poll(() => isV4(page)).toMatchObject({ root: true, oldShell: false });
  await page.goto('/account?mock=1');
  await page.getByRole('heading', { level: 1, name: '계정' }).waitFor();
  expect((await isV4(page)).root).toBe(true);
  await page.goto('/account?mock=1&ui=v3');
  await page.getByRole('heading', { level: 1, name: '계정' }).waitFor();
  expect(await isV4(page)).toEqual({ root: false, oldShell: true, b2: '' });
  await page.goto('/groups?mock=1');
  await page.getByRole('heading', { level: 1, name: '그룹' }).waitFor();
  expect((await isV4(page)).oldShell).toBe(true);
});
