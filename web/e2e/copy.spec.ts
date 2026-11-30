import { expect, test, type Locator, type Page } from '@playwright/test';

/*
 * Web v2 step 5 in a real browser (design/web-v2 문구를 줄이는 위치): the top bar's short ringing state at every width without
 * covering the page, “ⓘ” that opens on hover, keyboard focus and a tap, stays on screen and inside the box it is in, and
 * closes on Esc (WCAG 1.4.13) before anything else does; one help dialog.
 */
async function inView(page: Page, el: Locator, box?: Locator) {
  const r = (await el.boundingBox())!;
  const vw = page.viewportSize()!.width;
  expect(r.x).toBeGreaterThanOrEqual(0);
  expect(r.x + r.width).toBeLessThanOrEqual(vw);
  if (box) {
    const b = (await box.boundingBox())!;
    expect(r.x).toBeGreaterThanOrEqual(b.x - 1);
    expect(r.x + r.width).toBeLessThanOrEqual(b.x + b.width + 1);
  }
}

for (const width of [1440, 900, 390]) {
  test(`${width}px: the top bar says the ringing state in a few words and has “도움말”; the page heading is not under it`, async ({ page }) => {
    await page.setViewportSize({ width, height: 900 });
    await page.goto('/schedules?mock=1');
    const bar = page.getByRole('banner');
    const ring = bar.getByRole('note', { name: '이 브라우저의 울림' });
    await expect(ring).toContainText('보조 울림 꺼짐');
    await expect(bar.getByRole('button', { name: '도움말' })).toBeVisible();
    const [b, h] = [(await bar.boundingBox())!, (await page.getByRole('heading', { level: 1 }).boundingBox())!];
    expect(h.y).toBeGreaterThanOrEqual(b.y + b.height);
    expect(b.height).toBeLessThanOrEqual(width <= 599 ? 124 : 64); // up to 599px: two lines, the ringing on the second
    expect(await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth)).toBeLessThanOrEqual(0);
  });
}

test('1440px: ⓘ on hover stays while the pointer moves onto its sentence, leaves after; Esc hides it; Tab focus shows it', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto('/schedules?mock=1');
  const tip = page.getByRole('button', { name: '기기 적용 설명' });
  const pop = page.locator('.infotip-pop');
  await tip.hover();
  await expect(pop).toBeVisible();
  await inView(page, pop);
  await pop.hover(); // across the small gap onto the sentence
  await page.waitForTimeout(400);
  await expect(pop).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(pop).toBeHidden();
  await page.mouse.move(5, 500);
  await expect(pop).toBeHidden();
  // Keyboard: Tab onto it shows it; Esc hides it and focus stays.
  await page.getByRole('button', { name: '새 개인 일정' }).focus();
  for (let i = 0; i < 40 && !(await tip.evaluate((el) => el === document.activeElement)); i++) await page.keyboard.press('Tab');
  await expect(tip).toBeFocused();
  await expect(pop).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(pop).toBeHidden();
  await expect(tip).toBeFocused();
  // Tab into the tip, Esc: focus goes back to the ⓘ (not lost with the tip), which stays closed (step 5 review).
  await page.keyboard.press('Enter');
  await page.keyboard.press('Tab');
  await expect(pop.getByRole('button', { name: '자세히 보기' })).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(pop).toBeHidden();
  await expect(tip).toBeFocused();
  await page.waitForTimeout(300);
  await expect(pop).toBeHidden();
  // Enter keeps it open; “자세히 보기” opens the help at the definitions, and closing it gives focus back.
  await page.keyboard.press('Enter');
  await expect(pop).toBeVisible();
  await pop.getByRole('button', { name: '자세히 보기' }).click();
  const help = page.getByRole('dialog', { name: '도움말' });
  await expect(help.getByRole('heading', { name: '적용 상태 읽는 법' })).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(help).toHaveCount(0);
  await expect(tip).toBeFocused();
});

test('390px: a tap opens ⓘ inside the window and keeps it; a tap elsewhere closes it', async ({ browser }) => {
  const context = await browser.newContext({ viewport: { width: 390, height: 844 }, hasTouch: true, isMobile: true, locale: 'ko-KR' });
  const page = await context.newPage();
  await page.goto('/schedules?mock=1');
  const tip = page.getByRole('button', { name: '기기 적용 설명' });
  await tip.scrollIntoViewIfNeeded();
  await tip.tap();
  const pop = page.locator('.infotip-pop');
  await expect(pop).toBeVisible();
  await inView(page, pop);
  await page.waitForTimeout(400);
  await expect(pop).toBeVisible();
  await page.getByRole('heading', { level: 1 }).tap();
  await expect(pop).toBeHidden();
  await context.close();
});

test('900px peek (a drawer): ⓘ stays inside it; the first Esc closes the tip, the second the peek', async ({ page }) => {
  await page.setViewportSize({ width: 900, height: 900 });
  await page.goto('/schedules?mock=1');
  await page.getByRole('button', { name: /사이드 피크로 열기/ }).first().click();
  const peek = page.getByRole('dialog');
  await expect(peek).toBeVisible();
  await page.waitForTimeout(400); // the entrance has settled
  await peek.getByText('다음 울림·기기 적용').click();
  const tip = peek.getByRole('button', { name: '기기 적용 설명' });
  await tip.click();
  const pop = peek.locator('.infotip-pop');
  await expect(pop).toBeVisible();
  await inView(page, pop, peek);
  await page.keyboard.press('Escape');
  await expect(pop).toBeHidden();
  await expect(peek).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(peek).toHaveCount(0);
});

test('390px: “도움말” opens one dialog with the three parts; Esc closes it and focus is back on the button', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/devices?mock=1');
  const button = page.getByRole('banner').getByRole('button', { name: '도움말' });
  await button.click();
  await expect(page.getByRole('dialog', { name: '도움말' })).toBeVisible();
  const help = page.getByRole('dialog', { name: '도움말' });
  await expect(help.getByRole('heading', { level: 3 })).toHaveText(['웹 울림 안내', '적용 상태 읽는 법', '웹과 앱에서 하는 일']);
  await inView(page, help);
  await page.keyboard.press('Escape');
  await expect(help).toHaveCount(0);
  await expect(button).toBeFocused();
});

for (const width of [1440, 390]) {
  test(`${width}px: no group — a heading, the next step and where groups are made, in the place the group would be`, async ({ page }) => {
    await page.setViewportSize({ width, height: 900 });
    await page.goto('/groups?mock=nogroups');
    const box = page.locator('section', { has: page.getByRole('heading', { level: 2, name: '가입한 그룹이 없어요' }) });
    await expect(box).toContainText('받은 초대 링크를 열어 주세요.');
    await expect(box.getByRole('link', { name: '참여 방법 보기' })).toHaveAttribute('href', '/support/');
    expect(await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth)).toBeLessThanOrEqual(0);
  });
}
