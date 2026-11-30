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

test('900px: Esc closes “switch group”’s list back to its button; left open across 1440px and back, it returns closed', async ({ page }) => {
  await page.setViewportSize({ width: 900, height: 900 });
  await page.goto('/groups?mock=1');
  const list = page.getByRole('navigation', { name: '그룹' });
  const button = page.getByRole('button', { name: '그룹 바꾸기' });
  await button.click();
  await list.getByRole('button', { name: /새벽 스터디/ }).focus();
  await page.keyboard.press('Escape');
  await expect(list).toHaveCount(0);
  await expect(button).toHaveAttribute('aria-expanded', 'false');
  await expect(button).toBeFocused();
  await expect(page.getByRole('heading', { level: 2, name: '우리 가족' })).toBeVisible(); // nothing chosen
  // Open again, focus a card, and widen: the list sits beside (once), focus on the same group's card there.
  await button.click();
  await list.getByRole('button', { name: /새벽 스터디/ }).focus();
  await page.setViewportSize({ width: 1440, height: 900 });
  await expect(button).toHaveCount(0);
  await expect(list).toHaveCount(1);
  await expect(list.getByRole('button', { name: /새벽 스터디/ })).toBeFocused();
  await page.setViewportSize({ width: 900, height: 900 });
  await expect(button).toHaveAttribute('aria-expanded', 'false');
  await expect(list).toHaveCount(0);
  await expect(button).toBeFocused();
});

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

for (const width of [1440, 390]) {
  test(`${width}px: account deletion shows its numbered steps — 1 my groups, 2 what it does — before the Google check`, async ({ page }) => {
    await page.setViewportSize({ width, height: 900 });
    await page.goto('/account?mock=1');
    const start = page.getByRole('button', { name: '계정 삭제' });
    const area = page.locator('section.danger-zone');
    await start.click();
    await expect(area.getByRole('combobox', { name: '우리 가족' })).toBeVisible();
    const steps = area.locator('ol.del-steps > li');
    await expect(steps.getByRole('heading', { level: 3 })).toHaveText(['내가 소유한 그룹', '삭제하면']);
    // Numbered by the list itself (1, 2), each number beside its heading.
    const marks = await steps.evaluateAll((li) => li.map((l) => { const s = getComputedStyle(l, '::before'); return { content: s.content, width: s.width }; }));
    expect(marks).toEqual([{ content: 'counter(del)', width: '28px' }, { content: 'counter(del)', width: '28px' }]);
    await expect(steps.nth(1)).toContainText('삭제한 계정과 계정 데이터는 되돌릴 수 없어요.');
    const go = area.getByRole('button', { name: 'Google로 다시 확인하고 삭제' });
    expect((await go.boundingBox())!.y).toBeGreaterThan((await steps.nth(1).boundingBox())!.y);
    // Nothing is asked or sent until that button.
    await expect(page.getByRole('alertdialog')).toHaveCount(0);
    expect(await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth)).toBeLessThanOrEqual(0);
    await go.click();
    const dialog = page.getByRole('alertdialog', { name: '본인 확인' });
    await dialog.getByRole('button', { name: /이 계정으로 확인/ }).click();
    await expect(page.getByRole('heading', { name: '계정 삭제 진행 상태' })).toBeVisible();
  });

  test(`${width}px: a device is renamed from its icon button; a blank name is refused in place, and focus comes back to the button`, async ({ page }) => {
    await page.setViewportSize({ width, height: 900 });
    await page.goto('/devices?mock=1');
    const rename = page.getByRole('button', { name: 'Galaxy S24 이름 바꾸기' });
    await rename.click();
    const dialog = page.getByRole('dialog', { name: '기기 이름 바꾸기' });
    const input = dialog.getByRole('textbox', { name: '기기 이름' });
    await expect(input).toBeFocused();
    await input.fill('   ');
    await dialog.getByRole('button', { name: '저장' }).click();
    await expect(dialog.getByRole('alert')).toHaveText('1~40자로, 줄바꿈 같은 제어 문자 없이 입력해 주세요.');
    await expect(input).toBeFocused();
    await input.fill('거실 폰');
    await dialog.getByRole('button', { name: '저장' }).click();
    await expect(dialog).toHaveCount(0);
    await expect(page.getByText('이름을 거실 폰(으)로 바꿨어요')).toBeVisible();
    const phones = page.getByRole('table', { name: '알람 받는 기기' });
    await expect(phones.getByText('거실 폰', { exact: true })).toBeVisible();
    await expect(page.getByRole('button', { name: '거실 폰 이름 바꾸기' })).toBeFocused();
  });
}
