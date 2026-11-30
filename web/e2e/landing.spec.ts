import { expect, test } from '@playwright/test';

/*
 * Web v2 step 2 (design/web-v2 공개 홈과 로그인 경로) in the dev server: the landing in both languages, its anchors, questions
 * and sample screens, the way to sign in with the site's language, the policy pages, someone signed in going to their
 * schedules, and none of the app on the landing (its own script only).
 */
test('ko landing: hero, features, how it works, Android note, four questions, footer; samples load', async ({ page }) => {
  await page.goto('/');
  await expect(page.getByRole('heading', { level: 1, name: '같은 시간에, 함께 일어나요' })).toBeVisible();
  await expect(page).toHaveTitle('Larmu · 함께 일어나는 그룹 알람');
  await expect(page.locator('.site-feature')).toHaveCount(4);
  await expect(page.getByRole('heading', { name: '그룹 알람은 이렇게 써요' })).toBeVisible();
  await expect(page.getByText('Android 앱은 비공개 테스트 중이에요.')).toBeVisible();
  const hero = page.getByRole('img', { name: 'Android 알람 예시 화면: 07:30 가족 아침 식사' }).first();
  await expect.poll(() => hero.evaluate((img: HTMLImageElement) => img.naturalWidth)).toBeGreaterThan(0);
  const week = page.getByRole('img', { name: '웹 주간 일정 예시 화면(예시 데이터)' });
  await week.scrollIntoViewIfNeeded();
  await expect.poll(() => week.evaluate((img: HTMLImageElement) => img.naturalWidth)).toBeGreaterThan(0);

  const faq = page.locator('details.site-faq-item');
  await expect(faq).toHaveCount(4);
  await page.getByText('그룹에 가입하면 모든 알람이 켜지나요?').click();
  await expect(page.getByText('가입해도 그룹 알람은 모두 꺼진 채 시작해요.')).toBeVisible();
  await expect(page.getByText('무료 플랜은 웹 로그인 1곳까지예요.', { exact: false })).toBeHidden(); // its own row stays closed

  const footer = page.getByRole('navigation', { name: '사이트 안내' });
  for (const [name, href] of [['이용약관', '/terms/'], ['개인정보처리방침', '/privacy/'], ['지원', '/support/']]) {
    await expect(footer.getByRole('link', { name })).toHaveAttribute('href', href);
  }
});

test('start on the web → the sign-in page in the site’s language; English the same', async ({ page }) => {
  await page.goto('/');
  await page.getByRole('link', { name: '웹으로 시작' }).click();
  await expect(page).toHaveURL(/\/login\?lang=ko$/);
  await expect(page.getByRole('button', { name: 'Google로 로그인' })).toBeVisible();
  await expect(page.locator('meta[name="robots"]')).toHaveAttribute('content', 'noindex');

  await page.goto('/en/');
  await expect(page.getByRole('heading', { level: 1, name: 'Wake up together, at the same time' })).toBeVisible();
  await page.getByRole('link', { name: 'Start on the web' }).click();
  await expect(page).toHaveURL(/\/login\?lang=en$/);
  await expect(page.getByRole('button', { name: 'Sign in with Google' })).toBeVisible();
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
  await expect(page.getByText('준비 중이에요. 출시 전에 이 주소에 올려요.')).toBeVisible();
  await page.getByRole('link', { name: 'Larmu 홈으로' }).click();
  await expect(page).toHaveURL(/\/$/);
});

test('signed in, the landing goes to the schedules (history replaced); signed out it stays', async ({ page }) => {
  await page.goto('/?mock=1');
  await expect(page).toHaveURL(/\/schedules\?mock=1$/);
  await expect(page.getByRole('heading', { level: 1, name: '일정' })).toBeVisible();
  await page.goto('/?mock=out');
  await expect(page.getByRole('heading', { level: 1, name: '같은 시간에, 함께 일어나요' })).toBeVisible();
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
  await page.goto('/#faq');
  await page.getByRole('heading', { level: 2, name: '자주 묻는 질문' }).waitFor();
  const bar = page.locator('.site-top');
  expect(await bar.evaluate((el) => getComputedStyle(el).position)).toBe('sticky');
  const bg = await bar.evaluate((el) => getComputedStyle(el).backgroundColor);
  expect(bg).not.toBe('rgba(0, 0, 0, 0)');
  expect((await bar.boundingBox())!.width).toBe(390); // the whole width
});

