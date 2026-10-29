import { expect, test } from '@playwright/test';

/*
 * The side peek's time in a real browser (user decision 2026-10-29): every minute 00–59 like the phone, and the native select's
 * type-ahead goes to the minute as it is typed (jsdom does not do type-ahead, so this is checked here).
 */
test('the minute select offers 00–59 and typing “3”,“7” lands on 37', async ({ page }) => {
  await page.goto('/schedules?mock=1');
  await page.getByRole('heading', { level: 1 }).waitFor();
  await page.getByRole('button', { name: '새 개인 일정' }).first().click();
  const peek = page.getByRole('region', { name: '일정 사이드 피크' });
  const minute = peek.getByRole('combobox', { name: '분' });
  await expect(minute.locator('option')).toHaveCount(60);
  await minute.focus();
  await page.keyboard.type('37');
  await expect(minute).toHaveValue('37');
  await page.keyboard.press('ArrowDown');
  await expect(minute).toHaveValue('38'); // one minute, not five
});
