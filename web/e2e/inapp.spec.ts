import { expect, test, type Page } from '@playwright/test';

/*
 * In-app browsers (user decision 2026-12-02), by their user agents: no Google button (Google refuses to sign in there), a way
 * to a real browser that carries the invite token in the fragment, and the token never in a request (address or Referer).
 */
const KAKAO = 'Mozilla/5.0 (Linux; Android 14; SM-S926N Build/UP1A.231005.007; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.6778.39 Mobile Safari/537.36;KAKAOTALK 2411150';
const INSTAGRAM = 'Mozilla/5.0 (Linux; Android 14; SM-S926N Build/UP1A.231005.007; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.6778.39 Mobile Safari/537.36 Instagram 357.0.0.25.101 Android (34/14; 480dpi; 1080x2340; samsung; SM-S926N; e1s; s5e9945; ko_KR; 123)';
const LINE_IOS = 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148 Safari Line/14.19.0';
const TOKEN = 'e2e-token-0123456789';

/** Every request the page makes, with its Referer: none may carry the token. */
function watch(page: Page) {
  const sent: string[] = [];
  page.on('request', (r) => { sent.push(`${r.url()} ${r.headers().referer ?? ''}`); });
  return () => sent.filter((s) => s.includes(TOKEN));
}

test('KakaoTalk, an invite: no Google button; its openExternal link carries the whole address with the token', async ({ browser, baseURL }) => {
  const context = await browser.newContext({ userAgent: KAKAO, locale: 'ko-KR' });
  const page = await context.newPage();
  const leaks = watch(page);
  await page.goto(`/invite?mock=out#${TOKEN}`);
  await expect(page.getByRole('alert').filter({ hasText: 'Google 로그인은 이 앱 안에서 안 돼요' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Google로 계속하기' })).toHaveCount(0);
  const link = page.getByRole('link', { name: '브라우저로 열기' });
  const href = (await link.getAttribute('href'))!;
  expect(href.startsWith('kakaotalk://web/openExternal?url=')).toBe(true);
  expect(decodeURIComponent(href.slice(href.indexOf('url=') + 4))).toBe(`${baseURL}/invite#${TOKEN}`);
  expect(page.url()).not.toContain(TOKEN); // the address bar as ever
  expect(leaks()).toEqual([]);
  await context.close();
});

test('another Android app: a Chrome intent with the token; nothing opened → the link to copy, the token in it', async ({ browser, baseURL }) => {
  const context = await browser.newContext({ userAgent: INSTAGRAM, locale: 'ko-KR' });
  await context.grantPermissions(['clipboard-read', 'clipboard-write'], { origin: baseURL });
  const page = await context.newPage();
  const leaks = watch(page);
  await page.goto(`/invite?mock=out#${TOKEN}`);
  const link = page.getByRole('link', { name: '브라우저로 열기' });
  const host = new URL(baseURL!).host;
  expect(await link.getAttribute('href')).toBe(`intent://${host}/invite#${TOKEN}#Intent;scheme=http;package=com.android.chrome;end`);
  await expect(page.getByRole('button', { name: '링크 복사' })).toHaveCount(0);
  // As an app that says no: the intent goes nowhere (a desktop Chrome would ask the system and leave the page unfocused).
  await page.evaluate(() => document.addEventListener('click', (e) => { if ((e.target as Element).closest('a[href^="intent:"]')) e.preventDefault(); }, true));
  await link.click();
  await expect(page.getByText('브라우저가 열리지 않았다면 링크를 복사해 여세요.')).toBeVisible();
  await page.getByRole('button', { name: '링크 복사' }).click();
  await expect(page.getByText('링크를 복사했어요')).toBeVisible();
  expect(await page.evaluate(() => navigator.clipboard.readText())).toBe(`${baseURL}/invite#${TOKEN}`);
  expect(leaks()).toEqual([]);
  await context.close();
});

test('LINE on iOS, the sign-in page: copy the link for Safari (no app scheme there)', async ({ browser, baseURL }) => {
  const context = await browser.newContext({ userAgent: LINE_IOS, locale: 'en-US' });
  await context.grantPermissions(['clipboard-read', 'clipboard-write'], { origin: baseURL });
  const page = await context.newPage();
  await page.goto('/login?mock=out');
  await expect(page.getByRole('alert').filter({ hasText: 'Google sign-in doesn’t work inside this app' })).toBeVisible();
  await expect(page.getByText('Copy the link and open it in Safari.')).toBeVisible();
  await expect(page.getByRole('link', { name: 'Open in browser' })).toHaveCount(0);
  await page.getByRole('button', { name: 'Copy link' }).click();
  expect(await page.evaluate(() => navigator.clipboard.readText())).toBe(`${baseURL}/login?mock=out`);
  await context.close();
});
