import { expect, test, type Page } from '@playwright/test';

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
 * Signing in leaves the page for Google and comes back (user decision 2026-12-02), mocked in development (dev/mockApi.ts
 * mockGoogle: “Google” is a load of the same address, the answer in sessionStorage — no call to Google): a new page on the way
 * back, which makes the session once.
 */
const signIns = (page: Page) => page.evaluate(() => (window as unknown as { __larmuSignIns?: number }).__larmuSignIns ?? 0);
const marked = (page: Page) => page.evaluate(() => (window as unknown as { __before?: boolean }).__before === true);

test('to Google and back: the page leaves, comes back “signing in”, one session request, signed in where it was', async ({ page }) => {
  await page.goto('/schedules?mock=out');
  await page.evaluate(() => { (window as unknown as { __before: boolean }).__before = true; });
  const google = page.getByRole('button', { name: 'Google로 계속하기' });
  await expect(google).toBeEnabled();
  await Promise.all([page.waitForEvent('framenavigated'), google.click()]);
  await expect(page.getByText('로그인하는 중…')).toBeVisible(); // the way back, before the session is made
  await expect(page.getByRole('navigation', { name: '관리 메뉴' })).toBeVisible();
  expect(await marked(page)).toBe(false); // a new page: it did leave
  expect(await signIns(page)).toBe(1);
  expect(new URL(page.url()).pathname + new URL(page.url()).search).toBe('/schedules?mock=out');
  expect(await page.evaluate(() => sessionStorage.getItem('larmu:signInReturn'))).toBeNull();
});

test('an invite link: the token is never in the address while Google is asked, and is back for the preview after', async ({ page }) => {
  await page.goto('/invite?mock=out#e2e-token-0123456789');
  await expect(page).toHaveURL(/\/invite$/); // the token (and the rest) out of the address at once
  await Promise.all([page.waitForEvent('framenavigated'), page.getByRole('button', { name: 'Google로 계속하기' }).click()]);
  await expect(page.getByRole('button', { name: '가입하기' })).toBeVisible();
  expect(page.url()).not.toContain('e2e-token');
  expect(await signIns(page)).toBe(1);
  expect(await page.evaluate(() => sessionStorage.getItem('larmu:signInReturn'))).toBeNull();
});

test('back without an account: the sign-in page again with one line, no session request', async ({ page }) => {
  await page.goto('/login?mock=out&google=cancel');
  await Promise.all([page.waitForEvent('framenavigated'), page.getByRole('button', { name: 'Google로 계속하기' }).click()]);
  await expect(page.getByText('로그인을 마치지 않았어요.')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Google로 계속하기' })).toBeEnabled();
  expect(await signIns(page)).toBe(0);
});

/*
 * The browser's own Google account chooser first (FedCM, user decision 2026-12-09), mocked (`?fedcm=`, dev/mockApi.ts): the
 * account picked signs in on this very page; closed (or not shown, aborted) → one line, no Google page, and the next press in
 * this tab goes to Google's page (a new tab asks the chooser again); certainly broken → Google's page at once. The button keeps
 * its look.
 */
const chooser = (page: Page) => page.evaluate(() => (window as unknown as { __larmuFedCm?: { asked: number } }).__larmuFedCm?.asked ?? 0);
test('the browser’s account chooser: signed in on this page (it never leaves), one session request', async ({ page }) => {
  await page.goto('/login?mock=out&fedcm=on');
  await page.evaluate(() => { (window as unknown as { __before: boolean }).__before = true; });
  await page.getByRole('button', { name: 'Google로 계속하기' }).click();
  await expect(page.getByRole('navigation', { name: '관리 메뉴' })).toBeVisible();
  expect(await marked(page)).toBe(true); // the same page
  expect(await chooser(page)).toBe(1);
  expect(await signIns(page)).toBe(1);
});

test('the chooser aborted: one line, no request; the next press goes to Google and back', async ({ page }) => {
  await page.goto('/login?mock=out&fedcm=abort');
  await page.getByRole('button', { name: 'Google로 계속하기' }).click();
  await expect(page.getByText('로그인을 마치지 않았어요.')).toBeVisible();
  expect(await signIns(page)).toBe(0);
  await Promise.all([page.waitForEvent('framenavigated'), page.getByRole('button', { name: 'Google로 계속하기' }).click()]);
  await expect(page.getByRole('navigation', { name: '관리 메뉴' })).toBeVisible();
  expect(await signIns(page)).toBe(1);
});

test('the chooser closed: one line, it stays on this page; the next press in this tab goes to Google, a new tab asks the chooser', async ({ page, context }) => {
  await page.goto('/login?mock=out&fedcm=close');
  await page.getByRole('button', { name: 'Google로 계속하기' }).click();
  await expect(page.getByText('로그인을 마치지 않았어요.')).toBeVisible();
  expect(await chooser(page)).toBe(1);
  expect(await page.evaluate(() => localStorage.getItem('larmu.fedcm'))).toBeNull(); // no week
  expect(page.url()).toContain('/login');
  const other = await context.newPage();
  await other.goto('/login?mock=out&fedcm=close');
  await other.getByRole('button', { name: 'Google로 계속하기' }).click();
  await expect(other.getByText('로그인을 마치지 않았어요.')).toBeVisible();
  expect(await chooser(other)).toBe(1); // a new tab: the chooser again
  await other.close();
  await Promise.all([page.waitForEvent('framenavigated'), page.getByRole('button', { name: 'Google로 계속하기' }).click()]);
  await expect(page.getByRole('navigation', { name: '관리 메뉴' })).toBeVisible();
  expect(await signIns(page)).toBe(1);
});

test('the chooser certainly broken: to Google at once, without a line', async ({ page }) => {
  await page.goto('/login?mock=out&fedcm=none');
  await Promise.all([page.waitForEvent('framenavigated'), page.getByRole('button', { name: 'Google로 계속하기' }).click()]);
  await expect(page.getByRole('navigation', { name: '관리 메뉴' })).toBeVisible();
  await expect(page.getByText('로그인을 마치지 않았어요.')).toHaveCount(0);
});

test('where the page cannot leave: the popup instead, in this page', async ({ page }) => {
  await page.goto('/login?mock=out&redirect=off');
  await page.evaluate(() => { (window as unknown as { __before: boolean }).__before = true; });
  await page.getByRole('button', { name: 'Google로 계속하기' }).click();
  await expect(page.getByRole('navigation', { name: '관리 메뉴' })).toBeVisible();
  expect(await marked(page)).toBe(true); // the same page
  expect(await signIns(page)).toBe(1);
});

test('[FR-031] a sign-in that signed another browser out: its band is required, open beside offline (never folded behind it)', async ({ page, context }) => {
  await page.goto('/schedules?mock=out&replaced=ringing');
  await Promise.all([page.waitForEvent('framenavigated'), page.getByRole('button', { name: 'Google로 계속하기' }).click()]);
  await expect(page.getByRole('navigation', { name: '관리 메뉴' })).toBeVisible();
  const replaced = page.locator('.band-slot[data-band="replaced"]');
  await expect(replaced).toBeVisible();
  await expect(replaced).toContainText('Chrome (Windows)');
  await expect(replaced).toContainText('그 브라우저의 보조 울림도 꺼졌어요.');
  await context.setOffline(true);
  try {
    await expect(page.locator('.band-slot[data-band="offline"]')).toBeVisible(); // the first of the bands that may fold
    await expect(replaced).toBeVisible();
    await expect(replaced.getByRole('button', { name: '확인' })).toBeVisible();
    await expect(page.locator('.bands-more')).toHaveCount(0);
  } finally {
    await context.setOffline(false);
  }
});

/*
 * web-qr (user decision 2026-12-09): the sign-in page shows a QR and its code under Google's button; a signed-in phone approves it
 * (mocked: `&qr=approve` scans it after 1.5 s and approves it 1.5 s later) and this page is signed in — one completion, no Google.
 */
const qr = (page: Page) => page.evaluate(() => (window as unknown as { __larmuQr?: { made: number; polls: number; completed: number; cancelled: number } }).__larmuQr!);
test('QR: approved on the phone, this browser is signed in on this page', async ({ page }) => {
  await page.goto('/login?mock=out&qr=approve');
  await expect(page.getByRole('heading', { name: '휴대폰으로 로그인' })).toBeVisible();
  await expect(page.getByText('37', { exact: true })).toBeVisible();
  await expect(page.locator('.qr-img path')).toHaveCount(1);
  await expect(page.getByRole('navigation', { name: '관리 메뉴' })).toBeVisible({ timeout: 15_000 });
  expect(await qr(page)).toMatchObject({ made: 1, completed: 1 });
  expect(await signIns(page)).toBe(0);
});

/** The page's visibility as the browser would report it (a tab put away, brought back). */
const setHidden = (page: Page, hidden: boolean) => page.evaluate((h) => {
  Object.defineProperty(document, 'visibilityState', { value: h ? 'hidden' : 'visible', configurable: true });
  document.dispatchEvent(new Event('visibilitychange'));
}, hidden);

test('QR: a tab put away asks nothing until it is back, on the same QR', async ({ page }) => {
  await page.goto('/login?mock=out');
  await expect(page.getByText('휴대폰 Larmu에서 스캔하세요')).toBeVisible();
  await expect.poll(async () => (await qr(page)).polls).toBeGreaterThan(0);
  await setHidden(page, true);
  await page.waitForTimeout(1_500); // a poll already out may still answer
  const asked = (await qr(page)).polls;
  await page.waitForTimeout(5_000);
  expect((await qr(page)).polls).toBe(asked);
  await setHidden(page, false);
  await expect.poll(async () => (await qr(page)).polls).toBeGreaterThan(asked);
  expect((await qr(page)).made).toBe(1);
});

test('the account’s language while signed in only (PRD 개정 16): ja picked on the landing, an en account shows en, signing out is ja again (landing and sign-in page)', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto('/');
  await page.getByRole('banner').getByRole('button', { name: '언어, 한국어' }).click();
  await page.getByRole('listbox', { name: '언어' }).getByRole('option', { name: '日本語' }).click();
  await expect(page).toHaveURL(/\/ja\/$/);
  expect(await page.evaluate(() => localStorage.getItem('larmu.lang'))).toBe('ja');
  await page.goto('/schedules?mock=out&accountLang=en'); // signed out: the sign-in page, in ja
  await expect(page.locator('html')).toHaveAttribute('lang', 'ja');
  await expect(page).toHaveTitle('Larmuにログイン');
  await Promise.all([page.waitForEvent('framenavigated'), page.locator('#main').getByRole('button', { name: /Google/ }).click()]);
  await expect(page.getByRole('navigation', { name: 'Admin menu' })).toBeVisible(); // the en account
  await expect(page.locator('html')).toHaveAttribute('lang', 'en');
  expect(await page.evaluate(() => localStorage.getItem('larmu.lang'))).toBe('ja'); // not saved for this browser
  await page.getByRole('button', { name: 'Account menu for 지민' }).click();
  await page.getByRole('menuitem', { name: 'Sign out' }).click();
  await expect(page).toHaveURL(/\/ja\/$/); // the landing in this browser's language
  await expect(page.locator('html')).toHaveAttribute('lang', 'ja');
  await page.goto('/login?mock=out');
  await expect(page.locator('html')).toHaveAttribute('lang', 'ja');
  await expect(page).toHaveTitle('Larmuにログイン');
});
