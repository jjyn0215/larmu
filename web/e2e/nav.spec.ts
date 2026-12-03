import { expect, test, type Page } from '@playwright/test';

/*
 * Web v2 step 1 in a real browser (design/web-v2 관리 레이아웃): the nav's form at each band and on both sides of its
 * boundaries, the remembered fold, the names of the folded icons on keyboard focus, and the drawer's keyboard and focus rules.
 */
const BANDS: { width: number; mode: 'wide' | 'rail' | 'drawer' }[] = [
  { width: 1440, mode: 'wide' }, { width: 1200, mode: 'wide' }, { width: 1199, mode: 'rail' }, { width: 1024, mode: 'rail' },
  { width: 1023, mode: 'drawer' }, { width: 900, mode: 'drawer' }, { width: 600, mode: 'drawer' }, { width: 599, mode: 'drawer' },
  { width: 390, mode: 'drawer' },
];

const shellMode = (page: Page) => page.locator('.shell').getAttribute('data-nav');

for (const { width, mode } of BANDS) {
  test(`${width}px: the nav is ${mode} and nothing is wider than the window`, async ({ page }) => {
    await page.setViewportSize({ width, height: 900 });
    await page.goto('/schedules?mock=1');
    await page.getByRole('heading', { level: 1 }).waitFor();
    expect(await shellMode(page)).toBe(mode);
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
    if (mode === 'drawer') await expect(page.getByRole('button', { name: '메뉴 열기' })).toBeVisible();
    else await expect(page.getByRole('navigation', { name: '관리 메뉴' }).getByRole('link', { name: '그룹' })).toBeVisible();
  });
}

test('1440px: folding is remembered across a reload; a folded link shows its name on keyboard focus', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto('/schedules?mock=1');
  const nav = page.getByRole('navigation', { name: '관리 메뉴' });
  await nav.getByRole('button', { name: '사이드바 접기' }).click();
  expect(await shellMode(page)).toBe('rail');
  expect((await nav.boundingBox())!.width).toBe(72);
  await page.reload();
  await page.getByRole('heading', { level: 1 }).waitFor();
  expect(await shellMode(page)).toBe('rail');

  await nav.getByRole('button', { name: '사이드바 펼치기' }).focus();
  await page.keyboard.press('Tab'); // the first page link, from the keyboard
  await expect(nav.getByRole('link', { name: '일정' })).toBeFocused();
  const tip = nav.locator('li', { has: page.getByRole('link', { name: '일정' }) }).locator('.nav-tip');
  await expect(tip).toHaveCSS('opacity', '1');
  await expect(tip).toHaveText('일정');
  const box = (await tip.boundingBox())!;
  expect(box.x).toBeGreaterThanOrEqual(72); // past the rail's edge (the li sits inside its 12px padding)
});

test('900px: the drawer — Tab stays inside, Esc closes it back to the menu button, a link moves focus to the new heading', async ({ page }) => {
  await page.setViewportSize({ width: 900, height: 900 });
  await page.goto('/schedules?mock=1');
  const menu = page.getByRole('button', { name: '메뉴 열기' });
  await menu.focus();
  await page.keyboard.press('Enter');
  const drawer = page.getByRole('dialog', { name: '관리 메뉴' });
  await expect(drawer).toBeVisible();
  await expect(menu).toHaveAttribute('aria-expanded', 'true');
  await expect(drawer.getByRole('link', { name: '일정' })).toBeFocused();
  for (let i = 0; i < 12; i++) {
    await page.keyboard.press('Tab');
    expect(await page.evaluate(() => !!document.activeElement?.closest('[role="dialog"]'))).toBe(true);
  }
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  await expect(menu).toBeFocused();

  await menu.click();
  await drawer.getByRole('link', { name: '기기' }).click();
  await expect(page).toHaveURL(/\/devices/);
  await expect(drawer).toBeHidden();
  await expect(page.getByRole('heading', { level: 1, name: '기기' })).toBeFocused();
});

test('widening the window with the drawer open closes it; focus goes to the current link of the side nav', async ({ page }) => {
  await page.setViewportSize({ width: 900, height: 900 });
  await page.goto('/groups?mock=1');
  await page.getByRole('button', { name: '메뉴 열기' }).click();
  await expect(page.getByRole('dialog')).toBeVisible();
  await page.setViewportSize({ width: 1300, height: 900 });
  await expect(page.getByRole('dialog')).toBeHidden();
  await expect(page.getByRole('navigation', { name: '관리 메뉴' }).getByRole('link', { name: '그룹' })).toBeFocused();
});

test('390px: the drawer is at most 320px and leaves the page behind visible', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/schedules?mock=1');
  await page.getByRole('button', { name: '메뉴 열기' }).click();
  const drawer = page.locator('.drawer');
  await expect.poll(async () => Math.round((await drawer.boundingBox())!.x)).toBe(0); // its entrance has settled
  expect((await drawer.boundingBox())!.width).toBeLessThanOrEqual(320.5);
  await page.locator('.drawer-scrim').click({ position: { x: 370, y: 400 } });
  await expect(page.getByRole('dialog')).toBeHidden();
});

test('review 1 · 1440px folded: Esc hides the name beside a focused icon; sign-out shows its name too', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto('/schedules?mock=1');
  const nav = page.getByRole('navigation', { name: '관리 메뉴' });
  await nav.getByRole('button', { name: '사이드바 접기' }).click();
  await nav.getByRole('button', { name: '사이드바 펼치기' }).focus();
  await page.keyboard.press('Tab');
  const tip = nav.locator('li', { has: page.getByRole('link', { name: '일정' }) }).locator('.nav-tip');
  await expect(tip).toHaveCSS('opacity', '1');
  await page.keyboard.press('Escape');
  await expect(tip).toHaveCSS('opacity', '0');
  await expect(nav.getByRole('link', { name: '일정' })).toBeFocused(); // focus stays where it was
  // The account menu (web polish 2026-12-03: sign-out is inside it): its name beside the avatar, from the keyboard too.
  const me = nav.getByRole('button', { name: '지민 계정 메뉴' });
  await me.focus();
  await page.keyboard.press('Shift+Tab'); await page.keyboard.press('Tab'); // focus-visible from the keyboard
  const meTip = nav.locator('.me-anchor > .nav-tip');
  await expect(meTip).toHaveCSS('opacity', '1');
  expect(await meTip.evaluate((el) => getComputedStyle(el, '::after').content)).toBe('"지민"');
  await page.keyboard.press('Enter');
  await expect(nav.getByRole('menuitem', { name: '로그아웃' })).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(me).toBeFocused();
  // Codex fix2 M3: Esc hid the names; the focus it gave back to the button does not bring its name back, Tab on does.
  await expect(nav).toHaveAttribute('data-tips', 'hidden');
  await expect(meTip).toHaveCSS('opacity', '0');
  await page.keyboard.press('Shift+Tab');
  await expect(nav).not.toHaveAttribute('data-tips', 'hidden');
  await expect(nav.locator('.tip-host', { has: page.getByRole('button', { name: '도움말' }) }).locator('.nav-tip')).toHaveCSS('opacity', '1');
});

test('review · 1440px wide: the fold button\'s name is beside it past the nav, over no page link, and Esc hides it', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto('/schedules?mock=1');
  const nav = page.getByRole('navigation', { name: '관리 메뉴' });
  const fold = nav.getByRole('button', { name: '사이드바 접기' });
  const tip = nav.locator('.tip-host', { has: page.getByRole('button', { name: '사이드바 접기' }) }).locator('.nav-tip');
  await page.getByRole('heading', { level: 1 }).focus();
  await fold.hover();
  await expect(tip).toHaveCSS('opacity', '1');
  await expect(tip).toHaveText('사이드바 접기');
  const t = (await tip.boundingBox())!;
  const n = (await nav.boundingBox())!;
  expect(t.x).toBeGreaterThanOrEqual(n.x + n.width); // past the nav's edge, not clipped by it
  for (const name of ['일정', '그룹', '기기']) {
    const l = (await nav.getByRole('link', { name }).boundingBox())!;
    const apart = t.x >= l.x + l.width || t.x + t.width <= l.x || t.y >= l.y + l.height || t.y + t.height <= l.y;
    expect(apart).toBe(true);
  }
  expect(await page.evaluate(([x, y]) => !!document.elementFromPoint(x, y)?.closest('.nav-tip'), [t.x + t.width / 2, t.y + t.height / 2])).toBe(true);
  await page.keyboard.press('Escape');
  await expect(tip).toHaveCSS('opacity', '0');
  await expect(page.getByRole('heading', { level: 1 })).toBeFocused();
  // From the keyboard: Tab onto it shows it, Esc hides it and leaves focus on it.
  await nav.getByRole('link', { name: '일정' }).focus();
  await page.keyboard.press('Shift+Tab');
  await expect(fold).toBeFocused();
  await expect(tip).toHaveCSS('opacity', '1');
  await page.keyboard.press('Escape');
  await expect(tip).toHaveCSS('opacity', '0');
  await expect(fold).toBeFocused();
});

/** In the window and on top where its middle is: a click there reaches it. */
const reachable = (el: Element) => {
  const r = el.getBoundingClientRect();
  const x = r.left + r.width / 2, y = r.top + r.height / 2;
  return r.height > 0 && y >= 0 && y <= innerHeight && x >= 0 && x <= innerWidth && el.contains(document.elementFromPoint(x, y));
};

// Review of 527a337: letting the wide nav's fold name out (overflow: visible) stopped the nav scrolling, and a low window
// left the help and the account below its bottom. 1440×480 (under 560px nothing sticks: the page scrolls) and 1440×600 with
// a nav taller than the window (the nav sticks and scrolls itself; more pages or larger text, stood in by a gap under the
// pages — the four pages fit 600px as they are).
for (const { height, tall } of [{ height: 480, tall: false }, { height: 600, tall: true }]) {
  test(`review · 1440×${height}${tall ? ' with a nav taller than the window' : ''} wide: the help and the account menu are reachable, the fold button's name still past the nav`, async ({ page }) => {
    await page.setViewportSize({ width: 1440, height });
    await page.goto('/schedules?mock=1');
    await page.getByRole('heading', { level: 1 }).waitFor();
    if (tall) await page.addStyleTag({ content: '.web-nav .nav-list { margin-bottom: 360px; }' });
    expect(await shellMode(page)).toBe('wide');
    const nav = page.getByRole('navigation', { name: '관리 메뉴' });
    if (tall) {
      expect(await nav.evaluate((el) => getComputedStyle(el).position)).toBe('sticky');
      expect(await nav.evaluate((el) => getComputedStyle(el).overflowY)).toBe('auto');
      expect(await nav.evaluate((el) => el.scrollHeight > el.clientHeight)).toBe(true); // taller than the window: it scrolls
    }
    const help = nav.getByRole('button', { name: '도움말' });
    const me = nav.getByRole('button', { name: '지민 계정 메뉴' });
    await help.scrollIntoViewIfNeeded();
    expect(await help.evaluate(reachable)).toBe(true);
    await me.scrollIntoViewIfNeeded();
    expect(await me.evaluate(reachable)).toBe(true);
    if (tall) expect(await nav.evaluate((el) => el.scrollTop)).toBeGreaterThan(0);
    await me.click();
    const out = nav.getByRole('menuitem', { name: '로그아웃' });
    await expect(out).toBeVisible();
    expect(await out.evaluate(reachable)).toBe(true);
    await page.keyboard.press('Escape');
    await expect(me).toBeFocused();

    // Back at the top, the fold button's name shows past the nav's edge, beside the button, and takes the pointer.
    await nav.evaluate((el) => { el.scrollTop = 0; });
    await page.evaluate(() => window.scrollTo(0, 0));
    const fold = nav.getByRole('button', { name: '사이드바 접기' });
    const tip = nav.locator('.tip-host', { has: page.getByRole('button', { name: '사이드바 접기' }) }).locator('.nav-tip');
    await fold.hover();
    await expect(tip).toHaveCSS('opacity', '1');
    const t = (await tip.boundingBox())!;
    const n = (await nav.boundingBox())!;
    const b = (await fold.boundingBox())!;
    expect(t.x).toBeGreaterThanOrEqual(n.x + n.width);
    expect(Math.abs(t.y + t.height / 2 - (b.y + b.height / 2))).toBeLessThanOrEqual(1);
    expect(await page.evaluate(([x, y]) => !!document.elementFromPoint(x, y)?.closest('.nav-tip'), [t.x + t.width / 2, t.y + t.height / 2])).toBe(true);
    await page.mouse.move(t.x + t.width / 2, t.y + t.height / 2); // onto the name: it stays (hoverable)
    await expect(tip).toHaveCSS('opacity', '1');
    if (tall) {
      // Scrolled, it moves with the button.
      await nav.evaluate((el) => { el.scrollTop = 20; });
      await fold.focus();
      await page.keyboard.press('Shift+Tab'); await page.keyboard.press('Tab');
      await expect(fold).toBeFocused();
      const b2 = (await fold.boundingBox())!;
      const t2 = (await tip.boundingBox())!;
      expect(Math.abs(t2.y + t2.height / 2 - (b2.y + b2.height / 2))).toBeLessThanOrEqual(1);
    }
  });
}

test('Codex M3 · 1440px folded: the pointer can move onto a name (hoverable); Esc with focus in the page hides it (dismissible)', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto('/schedules?mock=1');
  const nav = page.getByRole('navigation', { name: '관리 메뉴' });
  await nav.getByRole('button', { name: '사이드바 접기' }).click();
  const link = nav.getByRole('link', { name: '그룹' });
  const tip = nav.locator('li', { has: page.getByRole('link', { name: '그룹' }) }).locator('.nav-tip');
  await page.getByRole('heading', { level: 1 }).focus(); // focus outside the nav
  await link.hover();
  await expect(tip).toHaveCSS('opacity', '1');
  // Across the gap and onto the name, in small steps: it stays.
  const from = (await link.boundingBox())!;
  const to = (await tip.boundingBox())!;
  await page.mouse.move(to.x + to.width / 2, to.y + to.height / 2, { steps: 12 });
  expect(to.x).toBeGreaterThan(from.x + from.width);
  await expect(tip).toHaveCSS('opacity', '1');
  expect(await page.evaluate(([x, y]) => !!document.elementFromPoint(x, y)?.closest('.nav-tip'), [to.x + to.width / 2, to.y + to.height / 2])).toBe(true);
  await page.keyboard.press('Escape');
  await expect(tip).toHaveCSS('opacity', '0');
  await expect(page.getByRole('heading', { level: 1 })).toBeFocused();
  await page.mouse.move(to.x + to.width / 2 + 2, to.y + to.height / 2); // a little, still on its place: stays hidden
  await expect(tip).toHaveCSS('opacity', '0');
  await nav.getByRole('link', { name: '기기' }).hover(); // another item: its name shows
  await expect(nav.locator('li', { has: page.getByRole('link', { name: '기기' }) }).locator('.nav-tip')).toHaveCSS('opacity', '1');
});

test('review 1 · 900px: the current page link closes the drawer onto the heading; Ctrl+click opens a tab and keeps the drawer', async ({ page, context }) => {
  await page.setViewportSize({ width: 900, height: 900 });
  await page.goto('/schedules?mock=1');
  const menu = page.getByRole('button', { name: '메뉴 열기' });
  await menu.click();
  const drawer = page.getByRole('dialog', { name: '관리 메뉴' });
  await drawer.getByRole('link', { name: '일정' }).click();
  await expect(drawer).toBeHidden();
  await expect(page.getByRole('heading', { level: 1, name: '일정' })).toBeFocused();

  await menu.click();
  const opened = context.waitForEvent('page');
  await drawer.getByRole('link', { name: '기기' }).click({ modifiers: ['Control'] });
  await (await opened).close();
  await expect(drawer).toBeVisible();
  await expect(page).toHaveURL(/\/schedules/);
});
