import { expect, test } from '@playwright/test';

/*
 * Web v2 step 2 (design/web-v2 공개 홈과 로그인 경로) in the dev server: the landing in both languages, its anchors, questions
 * and sample screens, the way to sign in with the site's language, the policy pages, someone signed in going to their
 * schedules, and none of the app on the landing (its own script only).
 */
test('ko landing (web v3): hero with one web action, taking part, the Android app, footer; light, the sample loads', async ({ page }) => {
  await page.goto('/');
  await expect(page.getByRole('heading', { level: 1, name: '그룹 알람 시간을 함께 정하세요' })).toBeVisible();
  await expect(page).toHaveTitle('Larmu - 그룹 알람');
  await expect(page.locator('main > section')).toHaveCount(3);
  await expect(page.getByRole('heading', { level: 2, name: '받을 알람만 켜세요' })).toBeVisible();
  await expect(page.getByRole('heading', { level: 2, name: 'Android에서 알람 받기' })).toBeVisible();
  await expect(page.getByText('비공개 테스트 중이에요.')).toBeVisible();
  expect(await page.evaluate(() => getComputedStyle(document.documentElement).backgroundColor)).toBe('rgb(251, 249, 246)'); // the web's page colour
  await expect(page.locator('.sky')).toHaveCount(0);
  const hero = page.getByRole('img', { name: '그룹 알람의 이름, 시각, 다음 울림을 보여 주는 웹 일정 목록' });
  await expect.poll(() => hero.evaluate((img: HTMLImageElement) => img.naturalWidth)).toBeGreaterThan(0);
  const join = page.getByRole('img', { name: '가족 아침 식사 알람과 참여 스위치가 있는 그룹 화면' });
  await join.scrollIntoViewIfNeeded();
  await expect.poll(() => join.evaluate((img: HTMLImageElement) => img.naturalWidth)).toBeGreaterThan(0);

  const footer = page.getByRole('navigation', { name: '사이트 안내' });
  for (const [name, href] of [['이용약관', '/terms/'], ['개인정보처리방침', '/privacy/'], ['지원', '/support/']]) {
    await expect(footer.getByRole('link', { name })).toHaveAttribute('href', href);
  }
});

test('“웹에서 일정 관리” → the sign-in page in the site’s language; English the same', async ({ page }) => {
  await page.goto('/');
  await page.getByRole('link', { name: '웹에서 일정 관리' }).click();
  await expect(page).toHaveURL(/\/login\?lang=ko$/);
  await expect(page.getByRole('button', { name: 'Google로 계속하기' })).toBeVisible();
  await expect(page.locator('meta[name="robots"]')).toHaveAttribute('content', 'noindex');

  await page.goto('/en/');
  await expect(page.getByRole('heading', { level: 1, name: 'Set a shared alarm time' })).toBeVisible();
  await page.getByRole('link', { name: 'Manage schedules' }).click();
  await expect(page).toHaveURL(/\/login\?lang=en$/);
  await expect(page.getByRole('button', { name: 'Continue with Google' })).toBeVisible();
});

test('the language link goes to the other language and becomes the app’s language', async ({ page }) => {
  await page.goto('/');
  await page.getByRole('banner').getByRole('link', { name: 'English' }).click();
  await expect(page).toHaveURL(/\/en\/$/);
  await expect(page.locator('html')).toHaveAttribute('lang', 'en');
  expect(await page.evaluate(() => localStorage.getItem('larmu.lang'))).toBe('en');
  await page.getByRole('banner').getByRole('link', { name: '한국어' }).click();
  await expect(page.locator('html')).toHaveAttribute('lang', 'ko');
});

test('policy pages: placeholders in both languages, linked back to the landing', async ({ page }) => {
  for (const [path, title] of [['/privacy', '개인정보처리방침'], ['/terms', '이용약관'], ['/support', '지원'], ['/en/privacy', 'Privacy Policy'],
    ['/en/terms', 'Terms of Service'], ['/en/support', 'Support']]) {
    await page.goto(path);
    await expect(page.getByRole('heading', { level: 1, name: title })).toBeVisible();
  }
  await page.goto('/privacy');
  await expect(page.getByRole('heading', { level: 2, name: '받는 정보' })).toBeVisible();
  await expect(page.getByRole('link', { name: 'jjyn0215@gmail.com' })).toHaveAttribute('href', 'mailto:jjyn0215@gmail.com');
  await page.getByRole('link', { name: 'Larmu 홈으로' }).click();
  await expect(page).toHaveURL(/\/$/);
});

test('signed in, the landing goes to the schedules (history replaced); signed out it stays', async ({ page }) => {
  await page.goto('/?mock=1');
  await expect(page).toHaveURL(/\/schedules\?mock=1$/);
  await expect(page.getByRole('heading', { level: 1, name: '일정' })).toBeVisible();
  await page.goto('/?mock=out');
  await expect(page.getByRole('heading', { level: 1, name: '그룹 알람 시간을 함께 정하세요' })).toBeVisible();
});

test('the landing loads its own script only: no app entry, React, Firebase or ring worker', async ({ page }) => {
  const seen: string[] = [];
  page.on('request', (r) => seen.push(new URL(r.url()).pathname));
  await page.goto('/');
  await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
  await page.waitForLoadState('networkidle');
  expect(seen.some((p) => p === '/src/site/site.ts')).toBe(true);
  expect(seen.filter((p) => /main\.tsx|\/src\/app\/|react|firebase|ringTimer|\/src\/i18n\//.test(p))).toEqual([]);
});

test('review 1: the sticking bar has its own background over the page (not see-through text)', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/#android');
  await page.getByRole('heading', { level: 2, name: 'Android에서 알람 받기' }).waitFor();
  const bar = page.locator('.site-top');
  expect(await bar.evaluate((el) => getComputedStyle(el).position)).toBe('sticky');
  const bg = await bar.evaluate((el) => getComputedStyle(el).backgroundColor);
  expect(bg).not.toBe('rgba(0, 0, 0, 0)');
  expect((await bar.boundingBox())!.width).toBe(390); // the whole width
});

