import { expect, test } from '@playwright/test';

/*
 * Web v3 review (Gemini, 2026-12-01): what the light pages must keep doing in a real browser — invite rows with their state at
 * the row's end, a short policy page with its footer at the bottom, the peek's name and time zone in one column, a nav link
 * that shows hover on the nav colour, and the landing's hero still drawn for the screen's shape.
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
  // The support page is the shortest, but with its account deletion section (Play) it no longer fits 390×844: the window is
  // made taller than the page's own content, so the page is short for it and the footer must sit at the window's bottom.
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/support/');
  const content = await page.evaluate(() => document.documentElement.scrollHeight);
  const height = Math.max(844, content + 300);
  await page.setViewportSize({ width: 390, height });
  const foot = (await page.locator('.site-foot').boundingBox())!;
  expect(Math.round(foot.y + foot.height)).toBe(height);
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

test('the landing’s hero still is drawn for the screen’s shape: the narrow one on a phone, the wide one on a wide screen', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/');
  const hero = page.locator('.lp-hero-still img');
  await expect.poll(() => hero.evaluate((img: HTMLImageElement) => new URL(img.currentSrc).pathname)).toMatch(/\/hero-narrow(-[\w-]+)?\.webp$/);
  await page.setViewportSize({ width: 1440, height: 900 });
  await expect.poll(() => hero.evaluate((img: HTMLImageElement) => new URL(img.currentSrc).pathname)).toMatch(/\/hero-wide(-[\w-]+)?\.webp$/);
});

test('icon addresses carry the icon version in the page as served; the logo is drawn inline and follows the theme', async ({ page }) => {
  await page.goto('/privacy/');
  const ink = (sel: string) => page.locator(`${sel} svg.logo-mark .lm-ink`).first().evaluate((el) => getComputedStyle(el).fill);
  expect(await ink('.site-brand')).toBe('rgb(33, 29, 25)');
  await expect(page.locator('link[rel="icon"][type="image/svg+xml"]')).toHaveAttribute('href', '/favicon.svg?v=dawnbell2');
  await page.emulateMedia({ colorScheme: 'dark' });
  expect(await ink('.site-brand')).toBe('rgb(245, 242, 238)'); // light ink on the dark page
  await page.emulateMedia({ colorScheme: 'light' });
  // The landing's bar: B2's text, dark on the morning sky, light on the night sky.
  await page.goto('/');
  await expect(page.locator('link[rel="icon"][type="image/svg+xml"]')).toHaveAttribute('href', '/favicon.svg?v=dawnbell2');
  expect(await ink('.lp-brand')).toBe(LANDING_INK.light);
  await page.emulateMedia({ colorScheme: 'dark' });
  expect(await ink('.lp-brand')).toBe(LANDING_INK.dark);
  await page.emulateMedia({ colorScheme: 'light' });
  await page.goto('/schedules?mock=1');
  expect(await ink('.web-nav')).toBe('rgb(33, 29, 25)');
  await expect(page.locator('link[rel="icon"][type="image/svg+xml"]')).toHaveAttribute('href', '/favicon.svg?v=dawnbell2');
  const svg = await (await page.request.get('/favicon.svg?v=dawnbell2')).text();
  expect(svg).not.toContain('<rect');
});

/*
 * Dark mode (user decision 2026-12-01): the system's choice by default, or the one this browser pinned on the account page
 * (localStorage `larmu.scheme`) — on the public pages too, before the first paint (public/scheme.js).
 */
const bg = (page: import('@playwright/test').Page) => page.evaluate(() => getComputedStyle(document.documentElement).backgroundColor);
const DARK_PAGE = 'rgb(20, 23, 30)';
const LIGHT_PAGE = 'rgb(251, 249, 246)';
/** The landing is on the app's sky: dark is every section under the night sky (`--s1` overhead, the app's sky tokens). */
const skyTop = (page: import('@playwright/test').Page) => page.locator('#start').evaluate((el) => getComputedStyle(el).getPropertyValue('--s1').trim());
const NIGHT_TOP = 'rgb(6, 10, 30)';
/** B2's text (ui-contract/b2-tokens.json), the landing bar's. */
const LANDING_INK = { light: 'rgb(27, 23, 51)', dark: 'rgb(244, 241, 251)' };
/** The morning sky's day stage overhead (scripts/landing-sky.mjs), the steps chapter in light. */
const DAY_TOP = 'rgb(207, 226, 247)';

test('the system’s dark: the landing, sign-in and the app follow it', async ({ browser }) => {
  const context = await browser.newContext({ colorScheme: 'dark', locale: 'ko-KR' });
  const page = await context.newPage();
  for (const path of ['/privacy/', '/login?mock=out', '/schedules?mock=1']) {
    await page.goto(path);
    await page.getByRole('heading', { level: 1 }).first().waitFor();
    expect(await bg(page), path).toBe(DARK_PAGE);
  }
  await page.goto('/?mock=out');
  await page.getByRole('heading', { level: 1 }).waitFor();
  expect(await skyTop(page)).toBe(NIGHT_TOP);
  await context.close();
});

test('pinned in the account: dark on a light system, kept after a reload and on the public pages; 시스템 gives it back', async ({ browser }) => {
  const context = await browser.newContext({ colorScheme: 'light', locale: 'ko-KR' });
  const page = await context.newPage();
  await page.goto('/account?mock=1');
  const theme = page.getByRole('radiogroup', { name: '화면 테마' });
  await theme.getByRole('radio', { name: '어둡게' }).click();
  expect(await bg(page)).toBe(DARK_PAGE);
  await page.reload();
  await page.getByRole('heading', { level: 1 }).waitFor();
  expect(await bg(page)).toBe(DARK_PAGE);
  await expect(theme.getByRole('radio', { name: '어둡게' })).toHaveAttribute('aria-checked', 'true');
  // The landing reads the same choice before it paints (its first frame is already dark).
  await page.goto('/?mock=out');
  expect(await page.evaluate(() => document.documentElement.getAttribute('data-scheme'))).toBe('dark');
  expect(await skyTop(page)).toBe(NIGHT_TOP);
  await page.goto('/account?mock=1');
  await theme.getByRole('radio', { name: '시스템' }).click();
  expect(await bg(page)).toBe(LIGHT_PAGE);
  await context.close();
});

test('pinned light on a dark system stays light', async ({ browser }) => {
  const context = await browser.newContext({ colorScheme: 'dark', locale: 'ko-KR' });
  await context.addInitScript(() => localStorage.setItem('larmu.scheme', 'light'));
  const page = await context.newPage();
  for (const path of ['/privacy/', '/schedules?mock=1']) {
    await page.goto(path);
    await page.getByRole('heading', { level: 1 }).first().waitFor();
    expect(await bg(page), path).toBe(LIGHT_PAGE);
  }
  await page.goto('/?mock=out');
  await page.getByRole('heading', { level: 1 }).waitFor();
  expect(await skyTop(page)).toBe(DAY_TOP);
  await context.close();
});

test('dark contrast as rendered: page text, secondary text, links and the accent button read at 4.5:1 or more', async ({ browser }) => {
  const context = await browser.newContext({ colorScheme: 'dark', locale: 'ko-KR' });
  const page = await context.newPage();
  await page.goto('/schedules?mock=1');
  await page.getByRole('heading', { level: 1 }).waitFor();
  const ratios = await page.evaluate(() => {
    const rgb = (c: string) => (c.match(/\d+(\.\d+)?/g) ?? []).slice(0, 3).map(Number);
    const lum = (c: string) => {
      const [r, g, b] = rgb(c).map((v) => v / 255).map((v) => (v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4));
      return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    };
    const ratio = (a: string, b: string) => { const [x, y] = [lum(a), lum(b)].sort((p, q) => q - p); return (x + 0.05) / (y + 0.05); };
    /** The first ancestor with a background colour that is not transparent. */
    const behind = (el: Element) => {
      for (let e: Element | null = el; e; e = e.parentElement) { const c = getComputedStyle(e).backgroundColor; if (!/rgba\(0, 0, 0, 0\)|transparent/.test(c)) return c; }
      return getComputedStyle(document.documentElement).backgroundColor;
    };
    const pick = (sel: string) => document.querySelector(sel)!;
    return Object.fromEntries(['h1', '.tbl .nm', '.tbl .sub', '.web-nav a', '.btn-primary', '.tbl th[scope="col"]'].map((sel) => {
      const el = pick(sel);
      return [sel, ratio(getComputedStyle(el).color, behind(el))];
    }));
  });
  for (const [sel, r] of Object.entries(ratios)) expect(r, sel).toBeGreaterThanOrEqual(4.5);
  await context.close();
});

test('the landing fetches one hero still, the one for the screen’s shape, light or dark; the chapters’ stills only without 3D', async ({ browser }) => {
  const posters = async (viewport: { width: number; height: number }, scheme: 'light' | 'dark', reducedMotion: 'reduce' | 'no-preference' = 'no-preference') => {
    const context = await browser.newContext({ colorScheme: scheme, locale: 'ko-KR', viewport, reducedMotion });
    const page = await context.newPage();
    const asked: string[] = [];
    page.on('request', (r) => { const m = /\/(hero-wide|hero-narrow|ch\d)[-.]/.exec(new URL(r.url()).pathname); if (m) asked.push(m[1]); });
    await page.goto('/?mock=out');
    const hero = page.locator('.lp-hero-still img');
    await expect.poll(() => hero.evaluate((img: HTMLImageElement) => img.complete && img.naturalWidth > 0)).toBe(true);
    await page.waitForLoadState('networkidle');
    await context.close();
    return asked;
  };
  expect(await posters({ width: 1440, height: 900 }, 'light')).toEqual(['hero-wide']);
  expect(await posters({ width: 1440, height: 900 }, 'dark')).toEqual(['hero-wide']); // one still: the night sky is CSS
  expect(await posters({ width: 390, height: 844 }, 'light')).toEqual(['hero-narrow']);
  // Without 3D the first chapter's still is near enough to load with the hero.
  expect((await posters({ width: 1440, height: 900 }, 'light', 'reduce'))[0]).toBe('hero-wide');
});
