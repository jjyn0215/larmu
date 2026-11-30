import { expect, test } from '@playwright/test';

/*
 * Web v2 step 4 in a real browser (design/web-v2 그룹·기기·계정), at the design widths: the groups' list beside the group where
 * both fit, else behind “switch group”; the device tables keep one-line cells as tables and turn into cards only where their
 * box is narrow; inviting comes before the members.
 */
const GROUPS: { width: number; beside: boolean }[] = [{ width: 1440, beside: true }, { width: 1024, beside: true }, { width: 900, beside: false }, { width: 390, beside: false }];
for (const { width, beside } of GROUPS) {
  test(`${width}px: the groups' list ${beside ? 'sits beside the group' : 'opens from “switch group” by its name'}`, async ({ page }) => {
    await page.setViewportSize({ width, height: 900 });
    await page.goto('/groups?mock=1');
    await page.getByRole('heading', { level: 2, name: '우리 가족' }).waitFor();
    const list = page.getByRole('navigation', { name: '그룹' });
    const button = page.getByRole('button', { name: '그룹 바꾸기' });
    if (beside) {
      await expect(list).toBeVisible();
      await expect(button).toHaveCount(0);
      const [l, h] = [await list.boundingBox(), await page.getByRole('heading', { level: 2, name: '우리 가족' }).boundingBox()];
      expect(l!.x + l!.width).toBeLessThanOrEqual(h!.x); // beside, not above
    } else {
      await expect(list).toHaveCount(0);
      await button.click();
      await list.getByRole('button', { name: /새벽 스터디/ }).click();
      await expect(page.getByRole('heading', { level: 2, name: '새벽 스터디' })).toBeVisible();
      await expect(button).toBeFocused();
      await expect(list).toHaveCount(0);
    }
    // The tabs come right after the group's block, before any notice.
    const tabs = await page.getByRole('tablist').boundingBox();
    const notice = page.locator('.owner-note');
    if (await notice.count()) expect((await notice.boundingBox())!.y).toBeGreaterThan(tabs!.y);
  });
}

for (const width of [1440, 1024, 900]) {
  test(`${width}px: the device tables stay tables, the last-seen and status cells on one line`, async ({ page }) => {
    await page.setViewportSize({ width, height: 900 });
    await page.goto('/devices?mock=1');
    const phones = page.getByRole('table', { name: '알람 받는 기기' });
    await expect(phones.locator('thead')).toBeVisible();
    for (const table of [phones, page.getByRole('table', { name: '웹 브라우저' })]) {
      // Text cells (a switch is taller than a line by design): the lines their text boxes sit on.
      const tall = await table.evaluate((t) => [...t.querySelectorAll('td.nw')].filter((td) => !td.querySelector('[role="switch"]')).filter((td) => {
        const range = document.createRange();
        range.selectNodeContents(td);
        const tops = [...range.getClientRects()].filter((r) => r.width > 0).map((r) => r.top).sort((a, b) => a - b);
        return tops.filter((top, i) => i === 0 || top - tops[i - 1]! > parseFloat(getComputedStyle(td).fontSize) * 0.6).length > 1;
      }).map((td) => td.textContent));
      expect(tall).toEqual([]);
      expect(await table.evaluate((t) => t.parentElement!.scrollWidth - t.parentElement!.clientWidth)).toBeLessThanOrEqual(1);
    }
  });
}

test('390px: the device tables are cards (their box is narrow); the members tab puts inviting first', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/devices?mock=1');
  const phones = page.getByRole('table', { name: '알람 받는 기기' });
  await expect(phones.locator('tbody tr').first()).toBeVisible();
  expect(await phones.locator('thead').evaluate((h) => h.getBoundingClientRect().height)).toBeLessThanOrEqual(1);
  await page.goto('/groups?mock=1&tab=members');
  const invite = page.getByRole('heading', { name: '초대 링크' });
  const members = page.getByRole('table', { name: '멤버와 권한' });
  await expect(members).toBeVisible();
  expect((await invite.boundingBox())!.y).toBeLessThan((await members.boundingBox())!.y);
});
