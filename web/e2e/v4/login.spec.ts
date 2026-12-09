import { expect, test, type Page } from '@playwright/test';
import { problems } from '../layoutChecks';

/*
 * Web v4 V7 (docs/web-v4-plan.md 4.2, the v4 login.spec): before signing in, one card on the sky at every width — fits, 44 to
 * press, named — and the old login.spec's flows through it: Google at once (no age check), to Google and back, the browser's
 * chooser, sign-up with the terms in a new tab, an invite's token kept out of the address, the QR approved on the phone, the
 * language and the theme from the card's foot.
 */
const signIns = (page: Page) => page.evaluate(() => (window as unknown as { __larmuSignIns?: number }).__larmuSignIns ?? 0);
const marked = (page: Page) => page.evaluate(() => (window as unknown as { __before?: boolean }).__before === true);
const nav = (page: Page) => page.getByRole('navigation', { name: '관리 메뉴' });

for (const width of [1440, 1024, 768, 600, 390, 360]) {
  test(`${width}px: the sign-in card and the signed-out invite card fit, pressable and named`, async ({ page }) => {
    await page.setViewportSize({ width, height: 900 });
    for (const url of ['/login?mock=out&ui=v4', '/invite?mock=out&ui=v4#e2e-token-0123456789']) {
      await page.goto(url);
      const card = page.locator('main#main.lcard');
      await expect(card).toBeVisible();
      await expect(card.getByRole('button', { name: 'Google로 계속하기' })).toBeVisible();
      if (width >= 600) await expect(card.getByText('휴대폰 Larmu에서 스캔하세요')).toBeVisible();
      await page.waitForTimeout(300);
      expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
      expect(await problems(page), url).toEqual([]);
    }
  });
}

for (const [name, url] of [['sign-in', '/schedules?mock=out&ui=v4'], ['invite, signed out', '/invite?mock=out&ui=v4#e2e-token-0123456789']] as const) {
  test(`${name}: Google at once, no age check`, async ({ page }) => {
    await page.goto(url);
    await expect(page.getByRole('button', { name: /Google/ }).first()).toBeEnabled();
    await expect(page.getByRole('checkbox')).toHaveCount(0);
    await expect(page.getByText(/16/)).toHaveCount(0);
  });
}

test('sign-up: the terms open in a new tab; this one keeps the Google sign-in and the name typed', async ({ page, context }) => {
  await page.goto('/login?mock=new&ui=v4');
  await page.getByRole('button', { name: /Google/ }).first().click();
  const name = page.getByRole('textbox', { name: '표시 이름' });
  await expect(name).toBeVisible();
  await name.fill('새 이름');
  expect(await problems(page)).toEqual([]);
  const [terms] = await Promise.all([context.waitForEvent('page'), page.locator('#main').getByRole('link', { name: '이용약관' }).click()]);
  await terms.waitForLoadState();
  expect(new URL(terms.url()).pathname).toBe('/terms/');
  expect(await terms.evaluate(() => window.opener)).toBeNull();
  await expect(page.getByRole('heading', { name: '계정 만들기' })).toBeVisible();
  await expect(name).toHaveValue('새 이름');
});

test('to Google and back: the page leaves, comes back “signing in”, one session request, signed in where it was (v4 frame)', async ({ page }) => {
  await page.goto('/schedules?mock=out&ui=v4');
  await page.evaluate(() => { (window as unknown as { __before: boolean }).__before = true; });
  const google = page.getByRole('button', { name: 'Google로 계속하기' });
  await expect(google).toBeEnabled();
  await Promise.all([page.waitForEvent('framenavigated'), google.click()]);
  await expect(nav(page)).toBeVisible();
  expect(await marked(page)).toBe(false);
  expect(await signIns(page)).toBe(1);
  expect(new URL(page.url()).pathname).toBe('/schedules');
  await expect(page.locator('.side')).toBeVisible(); // the v4 frame
});

test('an invite link: the token is never in the address while Google is asked, and is back for the preview after', async ({ page }) => {
  await page.goto('/invite?mock=out&ui=v4#e2e-token-0123456789');
  await expect(page).toHaveURL(/\/invite$/); // the token (and the rest) out of the address at once
  await Promise.all([page.waitForEvent('framenavigated'), page.getByRole('button', { name: 'Google로 계속하기' }).click()]);
  await expect(page.getByRole('button', { name: '가입하기' })).toBeVisible();
  expect(page.url()).not.toContain('e2e-token');
  expect(await signIns(page)).toBe(1);
});

test('back without an account: the card again with one line, no session request', async ({ page }) => {
  await page.goto('/login?mock=out&google=cancel&ui=v4');
  await Promise.all([page.waitForEvent('framenavigated'), page.getByRole('button', { name: 'Google로 계속하기' }).click()]);
  await expect(page.locator('#main').getByText('로그인을 마치지 않았어요.')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Google로 계속하기' })).toBeEnabled();
  expect(await signIns(page)).toBe(0);
});

test('the browser’s account chooser: signed in on this page (it never leaves), one session request', async ({ page }) => {
  await page.goto('/login?mock=out&fedcm=on&ui=v4');
  await page.evaluate(() => { (window as unknown as { __before: boolean }).__before = true; });
  await page.getByRole('button', { name: 'Google로 계속하기' }).click();
  await expect(nav(page)).toBeVisible();
  expect(await marked(page)).toBe(true);
  expect(await signIns(page)).toBe(1);
});

const qr = (page: Page) => page.evaluate(() => (window as unknown as { __larmuQr?: { made: number; completed: number } }).__larmuQr!);
test('QR: approved on the phone, this browser is signed in on this page', async ({ page }) => {
  await page.goto('/login?mock=out&qr=approve&ui=v4');
  await expect(page.getByRole('heading', { name: '휴대폰으로 로그인' })).toBeVisible();
  await expect(page.locator('#main').getByText('37', { exact: true })).toBeVisible();
  await expect(page.locator('.qr-img path')).toHaveCount(1);
  await expect(nav(page)).toBeVisible({ timeout: 15_000 });
  expect(await qr(page)).toMatchObject({ made: 1, completed: 1 });
  expect(await signIns(page)).toBe(0);
});

test('the card’s foot: the language (the page and its title follow, kept for this browser) and the theme', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto('/login?mock=out&ui=v4');
  await page.locator('#main').getByRole('button', { name: /^언어/ }).click();
  await page.getByRole('option', { name: '日本語' }).click();
  await expect(page.locator('html')).toHaveAttribute('lang', 'ja');
  await expect(page).toHaveTitle('Larmuにログイン');
  expect(await page.evaluate(() => localStorage.getItem('larmu.lang'))).toBe('ja');
  const before = await page.evaluate(() => document.documentElement.getAttribute('data-scheme'));
  await page.locator('#main').getByRole('button', { name: /表示にする$/ }).click();
  expect(await page.evaluate(() => document.documentElement.getAttribute('data-scheme'))).not.toBe(before);
  expect(await problems(page)).toEqual([]);
});

test('[V7 review] a page change before signing in: the new page’s heading takes focus once its chunk is there (loaded late)', async ({ page }) => {
  await page.route(/\/src\/v4\/InviteScreen\.tsx/, async (route) => { await new Promise((r) => setTimeout(r, 1_500)); await route.continue(); });
  await page.goto('/login?mock=out&ui=v4');
  await expect(page.getByRole('heading', { level: 1, name: 'Larmu 로그인' })).toBeVisible();
  // The browser goes to an invite page (history), whose screen is not loaded yet.
  await page.evaluate(() => { history.pushState(null, '', '/invite#e2e-token-0123456789'); dispatchEvent(new PopStateEvent('popstate')); });
  const invite = page.getByRole('heading', { level: 1, name: '초대' });
  await expect(invite).toBeVisible({ timeout: 10_000 });
  await expect(invite).toBeFocused();
  await page.goBack();
  const login = page.getByRole('heading', { level: 1, name: 'Larmu 로그인' });
  await expect(login).toBeVisible();
  await expect(login).toBeFocused();
});
