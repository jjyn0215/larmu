import { expect, test, type Page } from '@playwright/test';

/*
 * Web v4 V7 (the v4 inapp.spec): in an app's web view the v4 card has no Google button and no QR, and the way to a real browser
 * carries the invite token in the fragment, never in a request; on Android the invite card offers the app.
 */
const KAKAO = 'Mozilla/5.0 (Linux; Android 14; SM-S926N Build/UP1A.231005.007; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.6778.39 Mobile Safari/537.36;KAKAOTALK 2411150';
const INSTAGRAM = 'Mozilla/5.0 (Linux; Android 14; SM-S926N Build/UP1A.231005.007; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.6778.39 Mobile Safari/537.36 Instagram 357.0.0.25.101 Android (34/14; 480dpi; 1080x2340; samsung; SM-S926N; e1s; s5e9945; ko_KR; 123)';
const LINE_IOS = 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148 Safari Line/14.19.0';
const CHROME_ANDROID = 'Mozilla/5.0 (Linux; Android 14; SM-S926N) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36';
const TOKEN = 'e2e-token-0123456789';
const APP_INTENT = `intent://larmu.app/invite#${TOKEN}#Intent;scheme=https;package=app.larmu;` +
  `S.browser_fallback_url=${encodeURIComponent('https://play.google.com/store/apps/details?id=app.larmu')};end`;

function watch(page: Page) {
  const sent: string[] = [];
  page.on('request', (r) => { sent.push(`${r.url()} ${r.headers().referer ?? ''}`); });
  return () => sent.filter((s) => s.includes(TOKEN));
}

test('KakaoTalk, an invite: no Google button, no QR; its openExternal link carries the whole address with the token', async ({ browser, baseURL }) => {
  const context = await browser.newContext({ userAgent: KAKAO, locale: 'ko-KR', viewport: { width: 390, height: 844 } });
  const page = await context.newPage();
  const leaks = watch(page);
  await page.goto(`/invite?mock=out&ui=v4#${TOKEN}`);
  await expect(page.getByRole('alert').filter({ hasText: 'Google 로그인은 이 앱 안에서 안 돼요' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Google로 계속하기' })).toHaveCount(0);
  await expect(page.getByRole('heading', { name: '휴대폰으로 로그인' })).toHaveCount(0);
  const href = (await page.getByRole('link', { name: '브라우저로 열기' }).getAttribute('href'))!;
  expect(href.startsWith('kakaotalk://web/openExternal?url=')).toBe(true);
  expect(decodeURIComponent(href.slice(href.indexOf('url=') + 4))).toBe(`${baseURL}/invite#${TOKEN}`); // the query left with the token, as ever
  // 앱에서 열기 too, with one line to use another browser if it does not open.
  expect(await page.getByRole('link', { name: '앱에서 열기' }).getAttribute('href')).toBe(APP_INTENT);
  await expect(page.getByText('안 열리면 다른 브라우저로 열어 주세요.')).toBeVisible();
  expect(page.url()).not.toContain(TOKEN);
  expect(leaks()).toEqual([]);
  await context.close();
});

test('another Android app: a Chrome intent with the token; nothing opened → the link to copy, the token in it', async ({ browser, baseURL }) => {
  const context = await browser.newContext({ userAgent: INSTAGRAM, locale: 'ko-KR', viewport: { width: 390, height: 844 } });
  await context.grantPermissions(['clipboard-read', 'clipboard-write'], { origin: baseURL });
  const page = await context.newPage();
  const leaks = watch(page);
  await page.goto(`/invite?mock=out&ui=v4#${TOKEN}`);
  const link = page.getByRole('link', { name: '브라우저로 열기' });
  const host = new URL(baseURL!).host;
  expect(await link.getAttribute('href')).toBe(`intent://${host}/invite#${TOKEN}#Intent;scheme=http;package=com.android.chrome;end`);
  await expect(page.getByRole('button', { name: '링크 복사' })).toHaveCount(0);
  await page.evaluate(() => document.addEventListener('click', (e) => { if ((e.target as Element).closest('a[href^="intent:"]')) e.preventDefault(); }, true));
  await link.click();
  await expect(page.getByText('브라우저가 열리지 않았다면 링크를 복사해 여세요.')).toBeVisible();
  await page.getByRole('button', { name: '링크 복사' }).click();
  await expect(page.getByText('링크를 복사했어요')).toBeVisible();
  expect(await page.evaluate(() => navigator.clipboard.readText())).toBe(`${baseURL}/invite#${TOKEN}`);
  expect(leaks()).toEqual([]);
  await context.close();
});

test('LINE on iOS, the sign-in card: copy the link for Safari (no app scheme there)', async ({ browser, baseURL }) => {
  const context = await browser.newContext({ userAgent: LINE_IOS, locale: 'en-US', viewport: { width: 390, height: 844 } });
  await context.grantPermissions(['clipboard-read', 'clipboard-write'], { origin: baseURL });
  const page = await context.newPage();
  await page.goto('/login?mock=out&ui=v4');
  await expect(page.getByRole('alert').filter({ hasText: 'Google sign-in doesn’t work inside this app' })).toBeVisible();
  await expect(page.getByText('Copy the link and open it in Safari.')).toBeVisible();
  await expect(page.getByRole('link', { name: 'Open in browser' })).toHaveCount(0);
  await page.getByRole('button', { name: 'Copy link' }).click();
  expect(await page.evaluate(() => navigator.clipboard.readText())).toBe(`${baseURL}/login?mock=out&ui=v4`);
  await context.close();
});

test('Chrome on Android, an invite: 앱에서 열기 is the intent with the token, beside Google; the token in no request', async ({ browser }) => {
  const context = await browser.newContext({ userAgent: CHROME_ANDROID, locale: 'ko-KR', viewport: { width: 390, height: 844 } });
  const page = await context.newPage();
  const leaks = watch(page);
  await page.goto(`/invite?mock=out&ui=v4#${TOKEN}`);
  const link = page.getByRole('link', { name: '앱에서 열기' });
  await expect(link).toBeVisible();
  expect(await link.getAttribute('href')).toBe(APP_INTENT);
  await expect(page.getByRole('button', { name: 'Google로 계속하기' })).toBeVisible();
  await expect(page.getByText('안 열리면 다른 브라우저로 열어 주세요.')).toHaveCount(0);
  expect(leaks()).toEqual([]);
  await context.close();
});
