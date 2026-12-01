import { expect, test } from '@playwright/test';

/*
 * Web v3 review (Gemini, 2026-12-01): what the light pages must keep doing in a real browser — invite rows with their state at
 * the row's end, a short policy page with its footer at the bottom, the peek's name and time zone in one column, a nav link
 * that shows hover on the nav colour, and a phone getting the list picture rather than the shrunken table.
 */
test('invite links: the made/expires text takes the row, the state sits at its end', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto('/groups?mock=1&tab=members');
  const rows = page.locator('.inv-row');
  await expect(rows.first()).toBeVisible();
  for (const row of await rows.all()) {
    const r = (await row.boundingBox())!;
    const info = (await row.locator('.inv-info').boundingBox())!;
    expect(info.width).toBeGreaterThan(r.width / 2);
    if (await row.getByRole('button').count()) continue; // a live link: its revoke button comes last
    const state = (await row.locator('.inv-state').boundingBox())!;
    expect(Math.abs(r.x + r.width - (state.x + state.width))).toBeLessThanOrEqual(2);
  }
});

test('a short policy page keeps its footer at the bottom of the window (390px)', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/privacy/');
  const foot = (await page.locator('.site-foot').boundingBox())!;
  expect(Math.round(foot.y + foot.height)).toBe(844);
});

test('the peek: the name field and the time zone are one width', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto('/schedules?mock=1');
  await page.getByRole('button', { name: '가족 아침 식사 사이드 피크로 열기' }).click();
  const peek = page.getByRole('region', { name: '일정 사이드 피크' });
  const name = peek.getByRole('textbox', { name: '이름' });
  const zone = peek.getByRole('combobox', { name: '시간대' });
  await expect(zone).toBeVisible();
  // The peek slides in (peekIn): measured apart mid-slide, the two were 1px off now and then. Wait for the peek's own
  // animations to end, then read both boxes in the same frame.
  const [n, z] = await page.evaluate(async ([a, b]) => {
    const box = a!.closest('.peek');
    await Promise.all(document.getAnimations()
      .filter((x) => { const target = (x.effect as KeyframeEffect | null)?.target; return !!box && !!target && (box === target || box.contains(target)); })
      .map((x) => x.finished.catch(() => undefined)));
    return [a!, b!].map((el) => { const r = el.getBoundingClientRect(); return { x: r.x, w: r.width }; });
  }, [await name.elementHandle(), await zone.elementHandle()] as const);
  expect(Math.round(n.w)).toBe(Math.round(z.w));
  expect(Math.round(n.x)).toBe(Math.round(z.x));
});

test('a nav link shows hover against the nav colour', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto('/schedules?mock=1');
  const nav = page.locator('nav.web-nav');
  const link = nav.getByRole('link', { name: '그룹' });
  const navBg = await nav.evaluate((el) => getComputedStyle(el).backgroundColor);
  await link.hover();
  await expect.poll(() => link.evaluate((el) => getComputedStyle(el).backgroundColor)).not.toBe(navBg);
});

test('the landing on a phone shows the schedule list as a phone shows it, not the wide table shrunk', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/');
  const hero = page.getByRole('img', { name: '그룹 알람의 이름, 시각, 다음 울림을 보여 주는 웹 일정 목록' });
  await expect.poll(() => hero.evaluate((img: HTMLImageElement) => img.currentSrc)).toMatch(/\/site\/schedm-ko-(390|780)\.(avif|webp)$/);
  await page.setViewportSize({ width: 1440, height: 900 });
  await expect.poll(() => hero.evaluate((img: HTMLImageElement) => img.currentSrc)).toMatch(/\/site\/sched-ko-(640|1280)\.(avif|webp)$/);
});

test('icon addresses carry the icon version in the page as served (the site header and the app), so a new icon shows at once', async ({ page }) => {
  await page.goto('/');
  await expect(page.locator('.site-brand img')).toHaveAttribute('src', /\/site\/logo\.svg\?v=dawnbell2$/);
  await expect(page.locator('link[rel="icon"][type="image/svg+xml"]')).toHaveAttribute('href', '/favicon.svg?v=dawnbell2');
  await page.goto('/schedules?mock=1');
  await expect(page.locator('.web-nav .logo-mark').first()).toHaveAttribute('src', /\/site\/logo\.svg\?v=dawnbell2$/);
  await expect(page.locator('link[rel="icon"][type="image/svg+xml"]')).toHaveAttribute('href', '/favicon.svg?v=dawnbell2');
  const svg = await (await page.request.get('/favicon.svg?v=dawnbell2')).text();
  expect(svg).not.toContain('<rect');
});
