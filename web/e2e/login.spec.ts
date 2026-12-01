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

test('sign-up: the terms open in a new tab; this one keeps the Google sign-in and the name typed (step 5 review)', async ({ page, context }) => {
  await page.goto('/login?mock=new');
  await page.getByRole('button', { name: /Google/ }).first().click();
  const name = page.getByRole('textbox', { name: '표시 이름' });
  await expect(name).toBeVisible();
  await name.fill('새 이름');
  const [terms] = await Promise.all([context.waitForEvent('page'), page.locator('#main').getByRole('link', { name: '이용약관' }).click()]);
  await terms.waitForLoadState();
  expect(new URL(terms.url()).pathname).toBe('/terms/');
  expect(await terms.evaluate(() => window.opener)).toBeNull();
  await expect(page.getByRole('heading', { name: '계정 만들기' })).toBeVisible();
  await expect(name).toHaveValue('새 이름');
});

/*
 * Google Identity Services (user decision 2026-12-02), mocked in development (dev/mockGis.ts: no call to Google): Google's
 * button in the page and One Tap on the sign-in page; Firebase's popup only when GIS cannot run.
 */
test('GIS: Google’s button and One Tap on the sign-in page; the button signs in', async ({ page }) => {
  await page.goto('/login?mock=out');
  const google = page.locator('.gis-button').getByRole('button', { name: 'Google로 로그인' });
  await expect(google).toBeVisible();
  expect(await page.evaluate(() => (window as unknown as { __larmuGis: { prompts: number } }).__larmuGis.prompts)).toBe(1);
  await google.click();
  await expect(page.getByRole('navigation', { name: '관리 메뉴' })).toBeVisible();
});

test('GIS blocked: the popup button instead; a dark page gets the dark button', async ({ browser }) => {
  const off = await browser.newPage();
  await off.goto('/login?mock=out&gis=off');
  await expect(off.locator('.gis-button')).toHaveCount(0);
  await expect(off.getByRole('button', { name: 'Google로 로그인' })).toBeVisible();
  await off.close();
  const context = await browser.newContext({ colorScheme: 'dark', locale: 'ko-KR' });
  const dark = await context.newPage();
  await dark.goto('/login?mock=out');
  await expect(dark.locator('.gis-button .gis-mock-dark')).toBeVisible();
  await context.close();
});
