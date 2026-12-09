import { expect, test, type Page } from '@playwright/test';
import { problems } from '../layoutChecks';

/*
 * Web v4 V2 account (docs/web-v4-plan.md 3.2, U7): the account's language and time format changed here, this browser's theme,
 * the export asking for a recent sign-in in a B2 dialog, the deletion's first step; every width fits and is pressable.
 */
const open = async (page: Page, width = 1440, scheme: 'light' | 'dark' = 'light') => {
  await page.emulateMedia({ colorScheme: scheme });
  await page.setViewportSize({ width, height: 900 });
  await page.goto('/account?mock=1&ui=v4');
  await page.getByRole('heading', { level: 1, name: '계정' }).waitFor();
};

for (const width of [390, 1440]) for (const scheme of ['light', 'dark'] as const) {
  test(`${width}px ${scheme}: fits, pressable, named`, async ({ page }) => {
    await open(page, width, scheme);
    expect(await problems(page)).toEqual([]);
  });
}

test('language: English for the account, and this page follows', async ({ page }) => {
  await open(page);
  await page.getByRole('button', { name: '언어 한국어' }).click();
  await page.getByRole('option', { name: /English/ }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Account' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Language English' })).toBeVisible();
  await expect(page.getByRole('navigation', { name: 'Admin menu' }).getByRole('link', { name: 'Account' })).toHaveAttribute('aria-current', 'page');
});

test('time format and theme', async ({ page }) => {
  await open(page);
  const fmt = page.getByRole('radiogroup', { name: '시간 형식' });
  await fmt.getByRole('radio', { name: '12시간' }).click();
  await expect(fmt.getByRole('radio', { name: '12시간' })).toHaveAttribute('aria-checked', 'true');
  await page.getByRole('radiogroup', { name: '화면 테마' }).getByRole('radio', { name: '어둡게' }).click();
  await expect(page.locator('html')).toHaveAttribute('data-scheme', 'dark');
});

test('export asks for a recent sign-in in a B2 dialog; deletion starts with its steps and can be cancelled', async ({ page }) => {
  await open(page);
  await page.getByRole('button', { name: 'JSON으로 내보내기' }).click();
  const dialog = page.getByRole('alertdialog', { name: '본인 확인' });
  await expect(dialog).toBeVisible();
  expect(await dialog.evaluate((el) => !!el.closest('[data-v3]'))).toBe(false); // the v4 dialog, not the old one
  await dialog.getByRole('button', { name: '취소' }).click();
  await expect(dialog).toHaveCount(0);
  await page.getByRole('button', { name: '계정 삭제' }).click();
  await expect(page.getByText('삭제한 계정과 계정 데이터는 되돌릴 수 없어요.')).toBeVisible();
  await page.getByRole('button', { name: '취소' }).click();
  await expect(page.getByRole('button', { name: '계정 삭제' })).toBeVisible();
});
