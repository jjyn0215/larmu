import { expect, test } from '@playwright/test';

/*
 * PRD rev 9 (user decision 2026-11-29): no age check in the app — the sign-in page and the signed-out invite page go to Google at
 * once, with no “16+” box or wording (who may use the service is in the terms).
 */
for (const [name, url] of [['sign-in', '/schedules?mock=out'], ['invite, signed out', '/invite?mock=out#e2e-token-0123456789']] as const) {
  test(`${name}: Google at once, no age check`, async ({ page }) => {
    await page.goto(url);
    const google = page.getByRole('button', { name: /Google/ }).first();
    await expect(google).toBeEnabled();
    await expect(page.getByRole('checkbox')).toHaveCount(0);
    await expect(page.getByText(/16/)).toHaveCount(0);
  });
}
