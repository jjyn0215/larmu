import { expect, test, type Page, type Route } from '@playwright/test';
import { readFileSync } from 'node:fs';
import { expectGoogleButton, googleStandIn } from './gisStub';

/*
 * The landing (design/web-v3/landing-motion/claude3, user decision 2026-12-02; B2 and the morning sky, design/landing-v4,
 * 2026-12-09) in the dev server: the chapters in both languages on their sky, the bar and its anchors, the way to sign in with
 * the site's language, the download buttons that wait for their addresses, light or dark, reduced motion, the policy pages,
 * someone signed in going to their schedules, and none of the app on the landing (its own script only).
 */
const tokens = JSON.parse(readFileSync(new URL('../../ui-contract/tokens.json', import.meta.url), 'utf8'));
/** A token colour as the browser computes a registered `<color>` property. */
const rgb = (hex: string) => `rgb(${[1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16)).join(', ')})`;
const NIGHT_S1 = rgb(tokens.sky.stages.night.s1);
/** The morning sky's day stage overhead (scripts/landing-sky.mjs MORNING.day.s1): the steps chapter in light. */
const DAY_S1 = rgb('#CFE2F7');
/** A section's sky colour overhead (`--s1`, from the app's sky tokens). */
const s1 = (page: Page, sel: string) => page.locator(sel).first().evaluate((el) => getComputedStyle(el).getPropertyValue('--s1').trim());

/**
 * This run's dev server has the landing's Google button on (`VITE_LANDING_GIS=1 pnpm test:e2e`, as the release build): Google's
 * sources are stood in for on every page (e2e/gisStub.ts), so no test calls Google. A test's own route for them comes first.
 */
const LANDING_GIS = process.env.VITE_LANDING_GIS === '1';
test.beforeEach(async ({ page }) => {
  if (LANDING_GIS) await page.route('https://accounts.google.com/**', googleStandIn);
});

test('ko landing: the hero, five features, steps, scenes, getting Larmu, questions, footer; the hero still loads', async ({ page }) => {
  await page.goto('/');
  await expect(page.getByRole('heading', { level: 1, name: '그룹 알람 시간을 함께 정하세요' })).toBeVisible();
  await expect(page).toHaveTitle('Larmu - 그룹 알람');
  await expect(page.locator('main section')).toHaveCount(10);
  for (const name of ['같은 시각에 함께 울려요', '받을 알람만 켜세요', '끄는 건 각자', '인터넷이 끊겨도 울려요', '일정은 웹에서 관리해요',
    '시작은 세 단계', '이런 아침에 써요', 'Larmu 받기', '자주 묻는 질문']) {
    const h = page.getByRole('heading', { level: 2, name });
    await h.scrollIntoViewIfNeeded();
    await expect(h).toBeVisible();
    await expect(h).toHaveCSS('opacity', '1'); // risen into place once seen
  }
  await expect(page.getByText('비공개 테스트')).toHaveCount(0);
  const hero = page.locator('.lp-hero-still img');
  await expect.poll(() => hero.evaluate((img: HTMLImageElement) => img.naturalWidth)).toBeGreaterThan(0);
  const footer = page.getByRole('navigation', { name: '사이트 안내' });
  for (const [name, href] of [['이용약관', '/terms/'], ['개인정보처리방침', '/privacy/'], ['지원', '/support/']]) {
    await expect(footer.getByRole('link', { name })).toHaveAttribute('href', href);
  }
});

test('the bar: its anchors go to their chapters; clear over the top, B2’s floating bar once the page moves', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto('/');
  const bar = page.locator('.lp-bar');
  const surface = () => page.locator('.lp-bar-in').evaluate((el) => getComputedStyle(el).backgroundColor);
  await expect(bar).not.toHaveAttribute('data-scrolled', '');
  expect(await surface()).toBe('rgba(0, 0, 0, 0)');
  await page.getByRole('navigation', { name: '페이지 안내' }).getByRole('link', { name: '시작하기' }).click();
  await expect.poll(() => page.locator('#start').evaluate((el) => Math.abs(el.getBoundingClientRect().top) <= 1)).toBe(true);
  await expect(bar).toHaveAttribute('data-scrolled', '');
  await expect.poll(surface).toBe('rgb(255, 251, 250)'); // B2's solid surface (light)
  await page.getByRole('navigation', { name: '페이지 안내' }).getByRole('link', { name: '다운로드' }).click();
  await expect.poll(() => page.locator('#download').evaluate((el) => Math.abs(el.getBoundingClientRect().top) <= 1)).toBe(true);
});

test('“웹에서 일정 관리” and 로그인 → the sign-in page in the site’s language; English the same', async ({ page }) => {
  await page.goto('/');
  await page.locator('.lp-hero').getByRole('link', { name: '웹에서 일정 관리' }).click();
  await expect(page).toHaveURL(/\/login\?lang=ko$/);
  await expect(page.getByRole('button', { name: 'Google로 계속하기' })).toBeVisible();
  await expect(page.locator('meta[name="robots"]')).toHaveAttribute('content', 'noindex');

  await page.goto('/');
  await page.getByRole('banner').getByRole('link', { name: '로그인' }).click();
  await expect(page).toHaveURL(/\/login\?lang=ko$/);

  await page.goto('/en/');
  await expect(page.getByRole('heading', { level: 1, name: 'Set a shared alarm time' })).toBeVisible();
  await page.locator('.lp-hero').getByRole('link', { name: 'Manage schedules' }).click();
  await expect(page).toHaveURL(/\/login\?lang=en$/);
  await expect(page.getByRole('button', { name: 'Continue with Google' })).toBeVisible();
});

test('download buttons without an address yet look like the others and go nowhere: no href, not in the tab order', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto('/#download');
  const play = page.locator('#download .lp-play');
  await expect(play.getByRole('img', { name: 'Google Play에서 다운로드' })).toBeVisible();
  for (const el of [play, ...(await page.locator('#download .lp-dl:not([href])').all())]) {
    await expect(el).not.toHaveAttribute('href', /.*/);
    await expect(el).toBeVisible();
  }
  await expect(page.locator('#download .lp-dl:not([href])')).toHaveCount(2);
  await play.click();
  await expect(page).toHaveURL(/\/#download$/);
  // Back from the web's link: the waiting buttons are skipped, focus goes to the web chapter's button.
  await page.locator('#download .lp-dl[href]').focus();
  await page.keyboard.press('Shift+Tab');
  expect(await page.evaluate(() => document.activeElement?.className)).toBe('btn primary lg lp-btn');
});

test('the language picker goes to the other language and makes it the app’s language', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto('/');
  // Three languages (ko, en, ja): B2's select — a button opening a listbox of them, each in its own name.
  const picker = page.getByRole('banner').getByRole('button', { name: '언어, 한국어' });
  await picker.click();
  await expect(picker).toHaveAttribute('aria-expanded', 'true');
  const list = page.getByRole('listbox', { name: '언어' });
  await expect(list).toBeFocused();
  await expect(list.getByRole('option', { name: '한국어' })).toHaveAttribute('aria-selected', 'true');
  await list.getByRole('option', { name: 'English' }).click();
  await expect(page).toHaveURL(/\/en\/$/);
  await expect(page.locator('html')).toHaveAttribute('lang', 'en');
  expect(await page.evaluate(() => localStorage.getItem('larmu.lang'))).toBe('en');
  // By keys: ↓ opens it on the current language, ↑ moves, Enter goes — once the new page's script has run (it wires the picker,
  // then shows the moon button): a key pressed within the page's first few milliseconds raced it (release 0.2.4).
  await expect(page.locator('.lp-moon')).toBeVisible();
  await page.getByRole('banner').getByRole('button', { name: 'Language, English' }).focus();
  await page.keyboard.press('ArrowDown');
  await expect(page.getByRole('listbox', { name: 'Language' })).toBeFocused();
  await page.keyboard.press('ArrowUp');
  await page.keyboard.press('Enter');
  await expect(page.locator('html')).toHaveAttribute('lang', 'ko');
});

test('the language picker: a popover under its button on a wide screen, a bottom sheet on a phone; Escape gives focus back', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto('/');
  const picker = page.getByRole('banner').getByRole('button', { name: '언어, 한국어' });
  await picker.focus();
  await page.keyboard.press('Enter');
  const pop = page.locator('#pop-root .pop');
  await expect(pop).toBeVisible();
  const b = (await picker.boundingBox())!;
  // Once its 180 ms rise has ended: under the button, inside the window.
  await expect.poll(async () => (await pop.boundingBox())!.y).toBeGreaterThanOrEqual(b.y + b.height);
  expect((await pop.boundingBox())!.x + (await pop.boundingBox())!.width).toBeLessThanOrEqual(1440);
  await page.keyboard.press('Escape');
  await expect(pop).toHaveCount(0);
  await expect(picker).toBeFocused();
  await expect(picker).toHaveAttribute('aria-expanded', 'false');
  await page.setViewportSize({ width: 390, height: 844 });
  await picker.click();
  const sheet = page.locator('#pop-root .bsheet');
  await expect(sheet).toBeVisible();
  await expect(sheet.getByRole('heading', { name: '언어' })).toBeVisible();
  // Once its 260 ms rise has ended: on the bottom edge of the window.
  await expect.poll(async () => { const r = (await sheet.boundingBox())!; return Math.round(r.y + r.height); }).toBe(844);
  // A modal sheet (review 2026-12-09): the page behind it is inert, Tab and Shift+Tab stay between the list and its close button.
  for (const behind of ['main', '.lp-bar', '.lp-foot']) await expect(page.locator(behind)).toHaveAttribute('inert', '');
  await expect(page.getByRole('main')).toHaveCount(0); // out of the accessibility tree (aria-hidden with inert)
  // Nothing behind it takes focus.
  expect(await page.evaluate(() => { const a = document.querySelector<HTMLElement>('.lp-login')!; a.focus(); return document.activeElement === a; })).toBe(false);
  await expect(page.getByRole('dialog', { name: '언어' })).toBeVisible();
  await page.keyboard.press('Tab');
  await expect(sheet.getByRole('button', { name: '닫기' })).toBeFocused();
  await page.keyboard.press('Tab');
  await expect(sheet.getByRole('listbox')).toBeFocused();
  await page.keyboard.press('Shift+Tab');
  await expect(sheet.getByRole('button', { name: '닫기' })).toBeFocused();
  await expect(sheet).toBeVisible();
  await sheet.getByRole('button', { name: '닫기' }).click();
  await expect(page.locator('main')).not.toHaveAttribute('inert', '');
  await expect(sheet).toHaveCount(0);
  await expect(picker).toBeFocused();
});

test('the moon button: dark is every section under the night sky, saved as this browser’s choice like the app’s; again gives the morning sky', async ({ browser }) => {
  const context = await browser.newContext({ colorScheme: 'light', locale: 'ko-KR' });
  const page = await context.newPage();
  await page.goto('/?mock=out');
  expect(await s1(page, '#start')).toBe(DAY_S1);
  const moon = page.getByRole('button', { name: '어두운 화면' });
  await expect(moon).toHaveAttribute('aria-pressed', 'false');
  await moon.click();
  await expect(moon).toHaveAttribute('aria-pressed', 'true');
  await expect(page.locator('html')).toHaveAttribute('data-scheme', 'dark');
  expect(await page.evaluate(() => localStorage.getItem('larmu.scheme'))).toBe('dark');
  await expect.poll(() => s1(page, '#start')).toBe(NIGHT_S1);
  await expect.poll(() => s1(page, '.lp-sky-a')).toBe(NIGHT_S1);
  await page.reload();
  expect(await s1(page, '#start')).toBe(NIGHT_S1); // before the script: /scheme.js and the CSS
  await moon.click();
  await expect(moon).toHaveAttribute('aria-pressed', 'false');
  expect(await page.evaluate(() => localStorage.getItem('larmu.scheme'))).toBe('light');
  await expect.poll(() => s1(page, '#start')).toBe(DAY_S1);
  await context.close();
});

/** Relative luminance of a computed `rgb(…)` colour. */
const luminance = (c: string) => {
  const [r, g, b] = (c.match(/[\d.]+/g) ?? []).slice(0, 3).map(Number).map((v) => v / 255).map((v) => (v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4));
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
};
/** The titles' ink per morning sky stage (landing-sky.mjs MORNING_INK). */
const INK: Record<string, string> = { dawn: 'rgb(74, 36, 72)', 'first-light': 'rgb(38, 48, 106)', day: 'rgb(19, 58, 107)', night: 'rgb(59, 37, 89)' };
const skies = (page: Page) => page.locator('.lp-section[data-sky]').evaluateAll((els) => els.map((el) => {
  const h = el.querySelector('h1, h2');
  return { s1: getComputedStyle(el).getPropertyValue('--s1').trim(), s4: getComputedStyle(el).getPropertyValue('--s4').trim(), ink: h ? getComputedStyle(h).color : null,
    sky: (el as HTMLElement).dataset.sky ?? '' };
}));

test('light is the morning sky from the hero to the footer with B2’s dark text; dark is the night sky everywhere with its light text', async ({ browser }) => {
  for (const scheme of ['light', 'dark'] as const) {
    const context = await browser.newContext({ colorScheme: scheme, locale: 'ko-KR', viewport: { width: 1440, height: 900 } });
    const page = await context.newPage();
    await page.goto('/?mock=out');
    const all = await skies(page);
    expect(all).toHaveLength(11); // ten sections and the footer
    for (const [i, s] of all.entries()) {
      if (scheme === 'light') {
        expect(luminance(s.s1), `section ${i} overhead`).toBeGreaterThan(0.6);
        expect(luminance(s.s4), `section ${i} horizon`).toBeGreaterThan(0.6);
      } else expect(s.s1, `section ${i}`).toBe(NIGHT_S1);
      // Titles: light, the ink of the section's sky stage (landing-sky.mjs MORNING_INK); dark, B2's text.
      if (s.ink) expect(s.ink, `section ${i} title`).toBe(scheme === 'light' ? INK[s.sky] : 'rgb(244, 241, 251)');
    }
    await context.close();
  }
});

test('a choice pinned against the system’s: the stills are the pinned one’s from the start, and the moon button swaps them in place', async ({ browser }) => {
  const context = await browser.newContext({ colorScheme: 'light', reducedMotion: 'reduce', locale: 'ko-KR', viewport: { width: 1440, height: 900 } });
  await context.addInitScript(() => { if (!sessionStorage.getItem('seeded')) { localStorage.setItem('larmu.scheme', 'dark'); sessionStorage.setItem('seeded', '1'); } });
  const page = await context.newPage();
  const asked: string[] = [];
  page.on('request', (r) => { const m = /\/posters\/([\w-]+)\.webp/.exec(new URL(r.url()).pathname); if (m) asked.push(m[1]); });
  await page.goto('/?mock=out');
  const hero = page.locator('.lp-hero-still img');
  const shown = (img: HTMLImageElement) => new URL(img.currentSrc || 'about:blank').pathname;
  // Shown (.lp-pics) only once the pinned one is in: the dark still.
  await expect(page.locator('html')).toHaveClass(/\blp-pics\b/);
  expect(await hero.evaluate(shown)).toMatch(/\/hero-wide(-[\w-]+)?\.webp$/);
  expect(await hero.evaluate(shown)).not.toMatch(/light/);
  expect(await hero.evaluate((img: HTMLImageElement) => img.complete && img.naturalWidth > 0)).toBe(true);
  const still = page.locator('#features .lp-still');
  await still.scrollIntoViewIfNeeded();
  await expect.poll(() => still.evaluate(shown)).toMatch(/\/ch1(-[\w-]+)?\.webp$/);
  expect(asked.filter((n) => n.startsWith('ch1'))).toEqual(['ch1']); // the dark one only: the light one never asked for
  await page.getByRole('button', { name: '어두운 화면' }).click();
  await expect(page.locator('html')).toHaveAttribute('data-scheme', 'light');
  await expect.poll(() => still.evaluate(shown)).toMatch(/\/ch1-light(-[\w-]+)?\.webp$/);
  await expect.poll(() => hero.evaluate(shown)).toMatch(/\/hero-wide-light(-[\w-]+)?\.webp$/);
  await context.close();
});

test('with 3D, the phones show the app in the page’s light or dark: only that set is fetched, the other on a switch', async ({ browser }) => {
  const context = await browser.newContext({ colorScheme: 'light', locale: 'ko-KR', viewport: { width: 1440, height: 900 } });
  const page = await context.newPage();
  const errors: string[] = [];
  page.on('pageerror', (e) => errors.push(e.message));
  const screens: string[] = [];
  // The captures as images (the dev server also serves every imported picture as a module, `?import`, when the stage loads).
  page.on('request', (r) => { const m = /\/screens\/([\w-]+)\.webp/.exec(new URL(r.url()).pathname); if (m && r.resourceType() === 'image') screens.push(m[1]); });
  await page.goto('/?mock=out');
  await page.mouse.wheel(0, 600);
  await expect(page.locator('html')).toHaveClass(/\bgl-ready\b/, { timeout: 20_000 });
  expect(screens.filter((n) => n !== 'sched-ko').every((n) => n.endsWith('-light'))).toBe(true);
  expect(screens).toContain('today-light');
  await page.getByRole('button', { name: '어두운 화면' }).click();
  await expect.poll(() => screens.includes('today')).toBe(true);
  await page.waitForTimeout(300);
  expect(errors).toEqual([]);
  await context.close();
});

/*
 * A switch of light or dark never shows the other scheme's pictures (review 2026-12-09): the new ones are held back (here by a
 * slow or failing server) and meanwhile the stills are hidden and the phones' screens are off; a failure leaves an empty
 * place, or the stills instead of the 3D phones.
 */
const visibility = (loc: import('@playwright/test').Locator) => loc.evaluate((el) => getComputedStyle(el).visibility);
const darkScreen = (url: URL) => /\/screens\/(ring-group|ring-personal|group|together|members|today)\.webp$/.test(url.pathname) && !url.search.includes('import');

test('switching with the stills: the old picture is hidden at once, the new one shows when loaded; a failed one stays an empty place', async ({ browser }) => {
  const context = await browser.newContext({ colorScheme: 'light', reducedMotion: 'reduce', locale: 'ko-KR', viewport: { width: 1440, height: 900 } });
  const page = await context.newPage();
  await page.goto('/?mock=out');
  const still = page.locator('#features .lp-still');
  await still.scrollIntoViewIfNeeded();
  await expect.poll(() => still.evaluate((img: HTMLImageElement) => img.complete && /ch1-light/.test(img.currentSrc))).toBe(true);
  expect(await visibility(still)).toBe('visible');
  let release = () => {};
  const held = new Promise<void>((r) => { release = r; });
  await page.route((url) => url.pathname.endsWith('/posters/ch1.webp'), async (route) => { await held; await route.continue(); });
  await page.getByRole('button', { name: '어두운 화면' }).click();
  // At once and for as long as the dark picture is on its way: hidden, never the light one.
  await expect(page.locator('#features .lp-pic')).toHaveAttribute('data-wait', '');
  for (let i = 0; i < 5; i++) { expect(await visibility(still)).toBe('hidden'); await page.waitForTimeout(150); }
  release();
  await expect.poll(() => visibility(still)).toBe('visible');
  expect(await still.evaluate((img: HTMLImageElement) => new URL(img.currentSrc).pathname)).toMatch(/\/ch1\.webp$/);
  await context.close();
  // The dark one failing (a page that never had it): an empty place, not the light one.
  const failing = await browser.newContext({ colorScheme: 'light', reducedMotion: 'reduce', locale: 'ko-KR', viewport: { width: 1440, height: 900 } });
  const second = await failing.newPage();
  await second.route((url) => url.pathname.endsWith('/posters/ch1.webp'), (route) => route.abort());
  await second.goto('/?mock=out');
  const again = second.locator('#features .lp-still');
  await again.scrollIntoViewIfNeeded();
  await expect.poll(() => again.evaluate((img: HTMLImageElement) => img.complete && /ch1-light/.test(img.currentSrc))).toBe(true);
  await second.getByRole('button', { name: '어두운 화면' }).click();
  await expect(second.locator('html')).toHaveAttribute('data-scheme', 'dark');
  await second.waitForTimeout(800);
  expect(await visibility(again)).toBe('hidden');
  await expect(second.locator('#features .lp-pic')).toHaveAttribute('data-wait', '');
  await failing.close();
});

test('switching with 3D: the screens go off at once, light up with the new captures when all have loaded; a failure gives the stills', async ({ browser }) => {
  const context = await browser.newContext({ colorScheme: 'light', locale: 'ko-KR', viewport: { width: 1440, height: 900 } });
  const page = await context.newPage();
  const errors: string[] = [];
  page.on('pageerror', (e) => errors.push(e.message));
  await page.goto('/?mock=out');
  await page.mouse.wheel(0, 600);
  await expect(page.locator('html')).toHaveClass(/\bgl-ready\b/, { timeout: 20_000 });
  const gl = page.locator('.lp-gl');
  await expect(gl).toHaveAttribute('data-screens', 'light');
  let release = () => {};
  const held = new Promise<void>((r) => { release = r; });
  await page.route(darkScreen, async (route) => { await held; await route.continue(); });
  await page.getByRole('button', { name: '어두운 화면' }).click();
  await expect(gl).toHaveAttribute('data-screens', 'none'); // off at once: no light screens under the night sky
  await page.waitForTimeout(700);
  await expect(gl).toHaveAttribute('data-screens', 'none');
  release();
  await expect(gl).toHaveAttribute('data-screens', 'dark');
  expect(errors).toEqual([]);
  await context.close();
  // Starting dark, the light set failing on its first fetch: the stage gives way to the stills, the light ones.
  const failing = await browser.newContext({ colorScheme: 'dark', locale: 'ko-KR', viewport: { width: 1440, height: 900 } });
  const second = await failing.newPage();
  second.on('pageerror', (e) => errors.push(e.message));
  await second.goto('/?mock=out');
  await second.mouse.wheel(0, 600);
  await expect(second.locator('html')).toHaveClass(/\bgl-ready\b/, { timeout: 20_000 });
  await expect(second.locator('.lp-gl')).toHaveAttribute('data-screens', 'dark');
  await second.route((url) => url.pathname.endsWith('/screens/today-light.webp') && !url.search.includes('import'), (route) => route.abort());
  await second.getByRole('button', { name: '어두운 화면' }).click();
  await expect(second.locator('html')).toHaveClass(/\bstatic\b/);
  await expect(second.locator('.lp-stage')).toBeHidden();
  const hero = second.locator('.lp-hero-still img');
  await second.evaluate(() => window.scrollTo(0, 0));
  await expect.poll(() => visibility(hero)).toBe('visible');
  expect(await hero.evaluate((img: HTMLImageElement) => new URL(img.currentSrc).pathname)).toMatch(/\/hero-wide-light\.webp$/);
  expect(errors).toEqual([]);
  await failing.close();
});

test('the narrowest phones: without the wordmark the home link is still a 44 × 44 target with its name', async ({ page }) => {
  await page.setViewportSize({ width: 320, height: 640 });
  await page.goto('/');
  const home = page.getByRole('banner').getByRole('link', { name: 'Larmu' });
  const box = (await home.boundingBox())!;
  expect(box.width).toBeGreaterThanOrEqual(44);
  expect(box.height).toBeGreaterThanOrEqual(44);
  const bar = (await page.locator('.lp-bar-in').boundingBox())!;
  expect(bar.x + bar.width).toBeLessThanOrEqual(320);
});

test('the moon button has B2’s tooltip on hover and on keyboard focus', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto('/');
  const moon = page.getByRole('button', { name: '어두운 화면' });
  await moon.hover();
  await expect(page.locator('.tip')).toHaveText('어두운 화면');
  await page.mouse.move(700, 600);
  await expect(page.locator('.tip')).toHaveCount(0);
  await moon.focus();
  await page.keyboard.press('Shift+Tab');
  await page.keyboard.press('Tab');
  await expect(page.locator('.tip')).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(page.locator('.tip')).toHaveCount(0);
});

test('reduced motion: no smooth scrolling, no 3D; every section keeps its own sky and shows its still beside the text', async ({ browser }) => {
  const context = await browser.newContext({ reducedMotion: 'reduce', locale: 'ko-KR', viewport: { width: 1440, height: 900 } });
  const page = await context.newPage();
  const seen: string[] = [];
  page.on('request', (r) => seen.push(new URL(r.url()).pathname));
  await page.goto('/');
  await expect(page.locator('html')).toHaveClass(/\bstill\b/);
  await expect(page.locator('html')).toHaveClass(/\bstatic\b/);
  await expect(page.locator('.lp-stage')).toBeHidden();
  await expect(page.locator('.lp-sky')).toBeHidden();
  const still = page.locator('#features .lp-still');
  await still.scrollIntoViewIfNeeded();
  await expect.poll(() => still.evaluate((img: HTMLImageElement) => img.complete && img.naturalWidth > 0)).toBe(true);
  expect(await page.locator('#features').evaluate((el) => getComputedStyle(el).backgroundImage)).toMatch(/gradient/);
  await expect(page.getByRole('heading', { level: 2, name: '받을 알람만 켜세요' })).toHaveCSS('opacity', '1');
  await page.mouse.wheel(0, 1200);
  await page.waitForLoadState('networkidle');
  expect(seen.filter((p) => /three|\/stage\.ts|lenis/.test(p))).toEqual([]); // neither the 3D nor the smooth scrolling is fetched
  expect(await page.locator('html').getAttribute('class')).not.toMatch(/lenis/);
  await context.close();
});

test('with motion: the 3D stage starts after the page has painted and takes over from the stills, with no errors', async ({ page }) => {
  const errors: string[] = [];
  page.on('pageerror', (e) => errors.push(e.message));
  page.on('console', (m) => { if (m.type() === 'error' && !/Failed to load resource/.test(m.text())) errors.push(m.text()); });
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto('/');
  await expect(page.locator('html')).toHaveClass(/\bmotion\b/);
  await expect(page.locator('html')).toHaveClass(/\bhas3d\b/);
  await expect(page.locator('#top')).toHaveJSProperty('offsetTop', 0); // the hero under the stage, not below it
  await page.mouse.wheel(0, 600);
  await expect(page.locator('html')).toHaveClass(/\bgl-ready\b/, { timeout: 20_000 }); // headless Chrome draws WebGL (SwiftShader)
  await expect(page.locator('.lp-gl')).toHaveCSS('opacity', '1');
  await expect(page.locator('.lp-hero-still')).toHaveCSS('opacity', '0');
  await expect(page.locator('#features .lp-still')).toBeHidden();
  expect(errors).toEqual([]);
});

test('a WebGL context lost later: the stage gives way to the stills, as without WebGL', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto('/');
  await page.mouse.wheel(0, 600);
  await expect(page.locator('html')).toHaveClass(/\bgl-ready\b/, { timeout: 20_000 });
  await page.evaluate(() => {
    const c = document.querySelector<HTMLCanvasElement>('.lp-gl')!;
    (c.getContext('webgl2') ?? c.getContext('webgl'))!.getExtension('WEBGL_lose_context')!.loseContext();
  });
  await expect(page.locator('html')).toHaveClass(/\bstatic\b/);
  await expect(page.locator('html')).not.toHaveClass(/\b(gl-ready|has3d)\b/);
  await expect(page.locator('.lp-stage')).toBeHidden();
  await page.locator('#features').scrollIntoViewIfNeeded();
  await expect(page.locator('#features .lp-still')).toBeVisible();
});

test('no WebGL: no 3D chunk, the stills beside the text from the start', async ({ page }) => {
  await page.addInitScript(() => {
    const get = HTMLCanvasElement.prototype.getContext;
    HTMLCanvasElement.prototype.getContext = function (this: HTMLCanvasElement, type: string, ...rest: unknown[]) {
      return /webgl/.test(type) ? null : (get as (...a: unknown[]) => unknown).call(this, type, ...rest);
    } as typeof get;
  });
  const seen: string[] = [];
  page.on('request', (r) => seen.push(new URL(r.url()).pathname));
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto('/');
  await expect(page.locator('html')).toHaveClass(/\bmotion\b/);
  await expect(page.locator('html')).toHaveClass(/\bstatic\b/);
  await expect(page.locator('.lp-stage')).toBeHidden();
  await expect(page.locator('#top')).toHaveJSProperty('offsetTop', 0);
  await page.locator('#features').scrollIntoViewIfNeeded();
  await expect(page.locator('#features .lp-still')).toBeVisible();
  await page.waitForLoadState('networkidle');
  expect(seen.filter((p) => /three|\/stage\.ts/.test(p))).toEqual([]);
});

test('without script: the stills beside the text, the stage gone, the bar glass over every sky', async ({ browser }) => {
  const context = await browser.newContext({ javaScriptEnabled: false, locale: 'ko-KR', viewport: { width: 1440, height: 900 } });
  const page = await context.newPage();
  await page.goto('/');
  await expect(page.getByRole('heading', { level: 1, name: '그룹 알람 시간을 함께 정하세요' })).toBeVisible();
  await expect(page.locator('.lp-stage')).toBeHidden();
  await expect(page.locator('#top')).toHaveJSProperty('offsetTop', 0);
  const start = page.locator('#start');
  await start.scrollIntoViewIfNeeded();
  await expect(start.locator('.lp-still')).toBeVisible();
  expect((await start.evaluate((el) => getComputedStyle(el).gridTemplateColumns)).split(' ')).toHaveLength(2); // text | still
  // The bar is B2's floating bar from the start (nothing can tell it the page moved).
  expect(await page.locator('.lp-bar-in').evaluate((el) => getComputedStyle(el).backgroundColor)).not.toBe('rgba(0, 0, 0, 0)');
  // The language picker needs its script: the other languages are plain links instead.
  await expect(page.getByRole('banner').getByRole('button', { name: '언어, 한국어' })).toBeHidden();
  await expect(page.getByRole('banner').getByRole('link', { name: 'English' })).toBeVisible();
  await expect(page.getByRole('heading', { level: 2, name: '시작은 세 단계' })).toHaveCSS('opacity', '1');
  await context.close();
});

test('the skip link shows when focused, on B2’s inverse surface, and moves focus into the page', async ({ page }) => {
  await page.goto('/');
  await page.keyboard.press('Tab');
  const skip = page.getByRole('link', { name: '본문으로 건너뛰기' });
  await expect(skip).toBeFocused();
  await expect(skip).toBeInViewport();
  await expect(skip).toHaveCSS('background-color', 'rgb(27, 23, 51)'); // --b2-surface-inverse (light)
  await expect(skip).toHaveCSS('color', 'rgb(253, 244, 236)'); // --b2-text-inverse
  await page.keyboard.press('Enter');
  await page.keyboard.press('Tab');
  await expect(page.locator('.lp-hero').getByRole('link', { name: '웹에서 일정 관리' })).toBeFocused();
});

test('policy pages: both languages, linked back to the landing', async ({ page }) => {
  for (const [path, title] of [['/privacy', '개인정보처리방침'], ['/terms', '이용약관'], ['/support', '지원'], ['/en/privacy', 'Privacy Policy'],
    ['/en/terms', 'Terms of Service'], ['/en/support', 'Support']]) {
    await page.goto(path);
    await expect(page.getByRole('heading', { level: 1, name: title })).toBeVisible();
  }
  // The formal policy (docs/legal): a contents box whose links reach their sections, tables with row headers, the contact.
  await page.goto('/privacy');
  const toc = page.getByRole('navigation', { name: '목차' });
  await expect(toc.getByRole('link')).toHaveCount(15);
  await toc.getByRole('link', { name: '7. 국외 이전' }).click();
  await expect(page).toHaveURL(/\/privacy\/?#transfer$/);
  await expect(page.getByRole('heading', { level: 2, name: '7. 국외 이전' })).toBeInViewport();
  await expect(page.getByRole('rowheader', { name: '이전받는 자' }).first()).toBeVisible();
  await expect(page.getByRole('link', { name: 'jjyn0215@gmail.com' }).first()).toHaveAttribute('href', 'mailto:jjyn0215@gmail.com');
  await page.getByRole('link', { name: 'Larmu 홈으로' }).click();
  await expect(page).toHaveURL(/\/$/);
});

test('the account deletion link Play gets (/support/#delete) lands on its section below the bar, in each language', async ({ page }) => {
  for (const [path, title, inApp] of [['/support/#delete', 'Larmu 계정 삭제', '설정 > 내 데이터 > 계정 삭제'],
    ['/en/support/#delete', 'Delete your Larmu account', 'Settings > My data > Delete account'], ['/ja/support/#delete', 'Larmuアカウントの削除', '設定 > 自分のデータ > アカウントを削除']]) {
    await page.goto(path);
    const heading = page.getByRole('heading', { level: 2, name: title });
    await expect(heading).toBeInViewport();
    // Not under the sticky bar: the heading's top is below the bar's bottom.
    const bar = await page.locator('.site-top').boundingBox();
    expect((await heading.boundingBox())!.y).toBeGreaterThanOrEqual(bar!.y + bar!.height);
    const section = page.getByRole('region', { name: title });
    await expect(section.getByText(inApp, { exact: true })).toBeVisible();
    await expect(section.getByRole('link', { name: 'larmu.app/account' })).toHaveAttribute('href', '/account');
    await expect(section.getByRole('link', { name: /@/ })).toHaveAttribute('href', /^mailto:/);
  }
});

test('signed in, the landing goes to the schedules (history replaced); signed out it stays', async ({ page }) => {
  await page.goto('/?mock=1');
  await expect(page).toHaveURL(/\/schedules\?mock=1$/);
  await expect(page.getByRole('heading', { level: 1, name: '일정' })).toBeVisible();
  await page.goto('/?mock=out');
  await expect(page.getByRole('heading', { level: 1, name: '그룹 알람 시간을 함께 정하세요' })).toBeVisible();
});

/*
 * Google's sign-in button on the landing (user decision 2026-12-09), with the dev mock's stand-in for Google's button
 * (dev/mockLanding.ts: no call to Google): under the title in the left column on wide screens, after the actions on narrow ones,
 * the free plan's limit right before it; its sign-in opens the app signed in, a new Google account signs up in a dialog here.
 */
const googleButton = (page: Page) => page.locator('.lp-gsi').getByRole('button', { name: '지민(으)로 계속' });
test('Google’s button: under the title on the left (wide), after the actions (narrow); the limit right before it', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto('/?mock=out');
  await expect(googleButton(page)).toBeVisible();
  await expectGoogleButton(page.locator('.lp-gsi'), true);
  // Google's frame keeps a light scheme in a dark page too: no white box around its pill (landing.css).
  await expect(page.locator('.lp-gsi-slot')).toHaveCSS('color-scheme', 'light');
  const title = (await page.getByRole('heading', { level: 1 }).boundingBox())!;
  const gsi = (await page.locator('.lp-gsi').boundingBox())!;
  const side = (await page.locator('.lp-hero-side').boundingBox())!;
  expect(Math.abs(gsi.x - title.x)).toBeLessThanOrEqual(1); // the left column
  expect(gsi.y).toBeGreaterThanOrEqual(title.y + title.height - 1); // under the title
  expect(gsi.x + gsi.width).toBeLessThan(side.x);
  expect(gsi.y + gsi.height).toBeLessThanOrEqual(900);
  const limit = (await page.locator('.lp-gsi-limit').boundingBox())!;
  expect(limit.y).toBeLessThan((await googleButton(page).boundingBox())!.y);
  await expect(page.locator('.lp-gsi-limit')).toHaveText(/1곳까지/);
  await page.setViewportSize({ width: 390, height: 844 });
  const actions = (await page.locator('.lp-actions').boundingBox())!;
  const narrow = (await page.locator('.lp-gsi').boundingBox())!;
  expect(narrow.y).toBeGreaterThan(actions.y + actions.height - 1);
  expect(narrow.x + narrow.width).toBeLessThanOrEqual(390);
});

test('Google’s button signs in: the app opens signed in and says which browser this sign-in signed out', async ({ page }) => {
  await page.goto('/?mock=out&replaced=1');
  await googleButton(page).click();
  await expect(page).toHaveURL(/\/schedules\?mock$/);
  await expect(page.getByRole('navigation', { name: '관리 메뉴' })).toBeVisible();
  await expect(page.getByText(/Chrome \(Windows\)/).first()).toBeVisible();
  expect(await page.evaluate(() => sessionStorage.getItem('larmu:landingSignIn'))).toBeNull();
});

test('a Google account without Larmu signs up in a dialog on the landing, then the app opens', async ({ page, context }) => {
  await page.goto('/?mock=new');
  await googleButton(page).click();
  const dialog = page.getByRole('dialog', { name: '계정 만들기' });
  await expect(dialog).toBeVisible();
  const name = dialog.getByRole('textbox', { name: '표시 이름' });
  await expect(name).toHaveValue('지민');
  const [terms] = await Promise.all([context.waitForEvent('page'), dialog.getByRole('link', { name: '이용약관' }).click()]);
  await terms.waitForLoadState();
  expect(new URL(terms.url()).pathname).toBe('/terms/');
  await terms.close();
  await name.fill('');
  await dialog.getByRole('button', { name: '계정 만들기' }).click();
  await expect(dialog.getByRole('alert')).toHaveText('표시 이름을 입력해 주세요');
  await name.fill('새 이름');
  await dialog.getByRole('button', { name: '계정 만들기' }).click();
  await expect(page).toHaveURL(/\/schedules\?mock$/);
  await expect(page.getByText('계정을 만들었어요')).toBeVisible();
});

test('sign-up dialog: Escape or 취소 closes it with nothing made; the button stays', async ({ page }) => {
  await page.goto('/?mock=new');
  await googleButton(page).click();
  const dialog = page.getByRole('dialog', { name: '계정 만들기' });
  await expect(dialog).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(dialog).toHaveCount(0);
  await googleButton(page).click();
  await page.getByRole('dialog', { name: '계정 만들기' }).getByRole('button', { name: '취소' }).click();
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await expect(googleButton(page)).toBeVisible();
  await expect(page).toHaveURL(/\/\?mock=new$/);
});

test('Google not drawing its button: none shows, the page’s sign-in links stay', async ({ page }) => {
  await page.goto('/?mock=out&gis=off');
  await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
  await page.waitForTimeout(500);
  await expectGoogleButton(page.locator('.lp-gsi'), false);
  await expect(page.locator('.lp-hero').getByRole('link', { name: '웹에서 일정 관리' })).toBeVisible();
});

/*
 * The hero never moves for Google's button (release 0.2.4, user decision 2026-12-21): its place is laid out from the first paint,
 * unseen until Google drew the button, and kept when Google never does — before, the button came after the first paint and the
 * wide hero's text moved up by its height. Measured with the browser's layout-shift entries while the button comes late
 * (Google's answer 1.2 s after asking, as on a slow line) or never, on wide screens and a phone: the dev mock in every run, and in
 * a run with the landing's button on (VITE_LANDING_GIS=1) the real code with Google's stand-in, late or blocked. What moves from
 * 1 s on (the button's time: nothing else is still settling then) must be nothing; the whole page's score stays good (< 0.1).
 */
const shifts = (page: Page) => page.evaluate(() => new Promise<{ t: number; value: number }[]>((done) => {
  const all: { t: number; value: number }[] = [];
  new PerformanceObserver((list) => {
    for (const e of list.getEntries() as (PerformanceEntry & { value: number; hadRecentInput: boolean })[]) if (!e.hadRecentInput) all.push({ t: e.startTime, value: e.value });
  }).observe({ type: 'layout-shift', buffered: true });
  setTimeout(() => done(all), 3500);
}));
test('the hero keeps still for Google’s button: drawn late or never, wide or narrow, no layout shift', async ({ browser }) => {
  test.setTimeout(180_000);
  const late = (route: Route) => new Promise<void>((done) => { setTimeout(() => { void googleStandIn(route).then(done, done); }, 1_200); });
  const ways = [
    { name: 'mock, late', url: '/?mock=out&gisWait=1200', shows: true },
    { name: 'mock, never', url: '/?mock=out&gisWait=1200&gis=off', shows: false },
    ...(LANDING_GIS ? [
      { name: 'Google, late', url: '/', shows: true, route: late },
      { name: 'Google, blocked', url: '/', shows: false, route: (route: Route) => route.abort() },
    ] : []),
  ];
  for (const [width, height] of [[1440, 900], [1280, 800], [1024, 768], [390, 844]]) {
    for (const way of ways) {
      const at = `${width}×${height}, ${way.name}`;
      const context = await browser.newContext({ locale: 'ko-KR', viewport: { width, height } });
      const page = await context.newPage();
      if (way.route) await page.route('https://accounts.google.com/**', way.route);
      await page.goto(way.url);
      const moved = await shifts(page);
      const gsi = page.locator('.lp-gsi');
      if (way.shows) await expect(gsi.locator('.lp-gsi-slot iframe, .lp-gsi-slot .gis-mock').first()).toBeAttached();
      await expectGoogleButton(gsi, way.shows); // drawn where it can be seen, or waiting
      const sum = (from: number) => moved.filter((m) => m.t >= from).reduce((a, m) => a + m.value, 0);
      expect(sum(1_000), `${at}: moved when the button came`).toBeLessThan(0.01);
      expect(sum(0), `${at}: the page's whole score`).toBeLessThan(0.1);
      // The place is kept (shown or not): under the title (wide) or after the actions (narrow), the button's height and more.
      expect(await gsi.evaluate((el) => el.getBoundingClientRect().height), `${at}: the place is kept`).toBeGreaterThan(44);
      await context.close();
    }
  }
});

/*
 * The landing's Google button is off unless the build turns it on (VITE_LANDING_GIS=1: the release build has it since the privacy
 * policy names it, user decision 2026-12-09, deploy/README; this dev server has it when the run sets it, playwright.config.ts).
 * Off — with a client ID — opening the landing asks Google for nothing: no script, no frame, no FedCM account lookup. On, without
 * a mock, it asks Google for its button only, with the page's origin and no path. (A release build either way: e2e/caddy.spec.ts.)
 */
test('the Google button off: the landing asks Google for nothing — no script, frame or FedCM lookup', async ({ page }) => {
  test.skip(LANDING_GIS, 'a run with the landing’s Google button on (VITE_LANDING_GIS=1)');
  const away: string[] = [];
  const ours: string[] = [];
  page.on('request', (r) => { const url = new URL(r.url()); if (url.host !== '127.0.0.1:5199') away.push(url.href); else ours.push(url.pathname); });
  await page.route(/^https:\/\/([a-z0-9-]+\.)*(google|gstatic|googleapis)\.com\//, (route) => route.abort());
  await page.addInitScript(() => {
    const asked = { credentials: 0 };
    (window as unknown as { __asked: typeof asked }).__asked = asked;
    const get = navigator.credentials?.get?.bind(navigator.credentials);
    if (get) Object.defineProperty(navigator.credentials, 'get', { value: (o: unknown) => { asked.credentials++; return get(o as CredentialRequestOptions); } });
  });
  await page.goto('/');
  await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
  await page.waitForLoadState('networkidle');
  await page.waitForTimeout(1_000); // the signed-in check has answered: a button would have been started by now
  expect(away).toEqual([]);
  expect(ours.filter((p) => /\/src\/site\/landing\/signIn\.ts|\/src\/session\/(gis|fedcm|googleSignIn)\.ts/.test(p))).toEqual([]); // not even its code
  expect(await page.evaluate(() => (window as unknown as { __asked: { credentials: number } }).__asked.credentials)).toBe(0);
  await expect(page.locator('iframe')).toHaveCount(0);
  await expectGoogleButton(page.locator('.lp-gsi'), false);
  await expect(page.locator('script[src*="accounts.google.com"]')).toHaveCount(0);
  await expect(page.locator('.lp-hero').getByRole('link', { name: '웹에서 일정 관리' })).toBeVisible();
});

test('the Google button on: Google’s script and button only, sent the origin and no path; the button shows under the title', async ({ page }) => {
  test.skip(!LANDING_GIS, 'needs a run with the landing’s Google button on (VITE_LANDING_GIS=1)');
  const away: { url: string; referer: string | null }[] = [];
  page.on('request', (r) => { const url = new URL(r.url()); if (url.host !== '127.0.0.1:5199') away.push({ url: url.origin + url.pathname, referer: r.headers().referer ?? null }); });
  await page.goto('/');
  await expectGoogleButton(page.locator('.lp-gsi'), true); // the dev server has no API: the signed-in check says nothing, the landing stays
  await expect(page.locator('.lp-gsi-slot iframe')).toHaveAttribute('src', /^https:\/\/accounts\.google\.com\/gsi\/button/);
  await expect(page.locator('.lp-hero').getByRole('link', { name: '웹에서 일정 관리' })).toBeVisible();
  await page.waitForLoadState('networkidle');
  expect(away.every((r) => r.url.startsWith('https://accounts.google.com/gsi/')), JSON.stringify(away)).toBe(true);
  expect(away.find((r) => r.url === 'https://accounts.google.com/gsi/client')?.referer).toBe('http://127.0.0.1:5199/'); // strict-origin
  const config = await page.evaluate(() => (window as unknown as { __gisConfig: Record<string, unknown> }).__gisConfig);
  expect(config).toMatchObject({ client_id: 'e2e-client.apps.googleusercontent.com', use_fedcm_for_button: true, auto_select: false });
  // The policy pages keep no referrer and load nothing of Google.
  away.length = 0;
  await page.goto('/privacy/');
  await page.waitForLoadState('networkidle');
  expect(away).toEqual([]);
});

/*
 * A browser already known to be signed out (the session hint `out`, site/signedIn.ts): the landing does not ask the API and
 * calls its Google button check at once, inside startSite — before anything declared after that call exists (the TDZ the
 * plain-http e2e met, legal-b). The script must run to its end: the moon button shows, no page error.
 */
test('a browser known to be signed out: the landing stays without asking, its script runs to the end with no error', async ({ page }) => {
  const errors: string[] = [];
  const asked: string[] = [];
  page.on('pageerror', (e) => errors.push(e.message));
  page.on('request', (r) => { if (new URL(r.url()).pathname.startsWith('/api/')) asked.push(new URL(r.url()).pathname); });
  await page.addInitScript(() => localStorage.setItem('larmu.session', `out:${Date.now()}`));
  await page.goto('/');
  await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
  await expect(page.getByRole('button', { name: '어두운 화면' })).toBeVisible(); // shown after startSite returned
  if (LANDING_GIS) await expectGoogleButton(page.locator('.lp-gsi'), true); // the check ran, with its flag
  await page.waitForLoadState('networkidle');
  expect(errors).toEqual([]);
  expect(asked).toEqual([]); // known signed out: not asked
  await expect(page).toHaveURL(/\/$/);
});

test('the landing loads its own script only: no app entry, React, Firebase or ring worker', async ({ page }) => {
  const seen: string[] = [];
  page.on('request', (r) => seen.push(new URL(r.url()).pathname));
  await page.goto('/');
  await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
  await page.waitForLoadState('networkidle');
  expect(seen.some((p) => p === '/src/site/landing/landing.ts')).toBe(true);
  expect(seen.filter((p) => /main\.tsx|\/src\/app\/|react|firebase|ringTimer|\/src\/i18n\//.test(p))).toEqual([]);
});

test('on a phone the bar keeps the brand, the moon, the language and sign-in inside the window', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/');
  const bar = page.locator('.lp-bar-in');
  const box = (await bar.boundingBox())!;
  expect(box.x).toBeGreaterThanOrEqual(0);
  expect(box.x + box.width).toBeLessThanOrEqual(390);
  await expect(page.locator('.lp-nav')).toBeHidden();
  for (const el of [page.locator('.lp-brand'), page.getByRole('button', { name: '어두운 화면' }), page.locator('.lp-lang'), page.locator('.lp-login')]) {
    await expect(el).toBeInViewport();
  }
});

/*
 * The hero's text (heroText.ts, user decisions 2026-12-09): the title rises line by line, then the giant clock rolls to this
 * device's time (24-hour) and turns on the minute; titles in their morning sky's ink, the title's key word in two inks.
 */
const layoutShift = (page: Page) => page.evaluate(() => new Promise<number>((done) => {
  let sum = 0;
  new PerformanceObserver((list) => {
    for (const e of list.getEntries() as (PerformanceEntry & { value: number; hadRecentInput: boolean })[]) if (!e.hadRecentInput) sum += e.value;
  }).observe({ type: 'layout-shift', buffered: true });
  setTimeout(() => done(sum), 3500);
}));

test('the hero clock: this device’s time after the title has risen, turning on the minute; the texts as written, no layout shift', async ({ browser }) => {
  const context = await browser.newContext({ locale: 'ko-KR', timezoneId: 'Asia/Seoul', viewport: { width: 1440, height: 900 } });
  const page = await context.newPage();
  await page.clock.install({ time: new Date('2026-12-10T14:23:30+09:00') });
  await page.goto('/'); // signed out by the dev server's missing API; with VITE_LANDING_GIS=1 Google's stand-in shows in its kept place
  const clock = page.locator('.lp-giant');
  expect(await layoutShift(page)).toBeLessThan(0.01);
  await expect(clock).toHaveText('14:23');
  await expect(page.locator('.lp-giant .lp-roll')).toHaveCount(0); // text again after the roll
  await expect(page.locator('#hero-title .lp-line')).toHaveCount(0); // the title too, after its rise
  await expect(page.getByRole('heading', { level: 1, name: '그룹 알람 시간을 함께 정하세요' })).toBeVisible();
  await expect(clock).toHaveCSS('font-variant-numeric', 'tabular-nums');
  const width = (await clock.boundingBox())!.width;
  await page.clock.fastForward('00:31'); // past the minute
  await expect(clock).toHaveText('14:24');
  await expect(page.locator('.lp-giant .lp-roll')).toHaveCount(0);
  expect((await clock.boundingBox())!.width).toBe(width);
  // Back from a hidden tab (its timers asleep): set at once.
  await page.clock.setSystemTime(new Date('2026-12-10T21:07:10+09:00'));
  await page.evaluate(() => document.dispatchEvent(new Event('visibilitychange')));
  await expect(clock).toHaveText('21:07');
  await expect(page.locator('.lp-frame')).toHaveAttribute('aria-hidden', 'true'); // decoration: never announced
  expect(await page.locator('[aria-live]').evaluateAll((els) => els.filter((e) => e.closest('.lp-frame')).length)).toBe(0);
  await context.close();
});

test('the hero clock with reduced motion: the time at once and on the minute, nothing hidden, nothing rising', async ({ browser }) => {
  const context = await browser.newContext({ reducedMotion: 'reduce', locale: 'ja-JP', timezoneId: 'Asia/Tokyo', viewport: { width: 390, height: 844 } });
  const page = await context.newPage();
  await page.clock.install({ time: new Date('2026-12-10T05:59:50+09:00') });
  await page.goto('/ja/?mock=out');
  await expect(page.locator('.lp-giant')).toHaveText('05:59');
  await expect(page.locator('#hero-title')).toHaveCSS('visibility', 'visible');
  await page.clock.fastForward('00:11');
  await expect(page.locator('.lp-giant')).toHaveText('06:00');
  await expect(page.locator('.lp-giant .lp-roll, #hero-title .lp-line')).toHaveCount(0);
  await context.close();
});

test('without script the hero keeps the page’s 07:00 and its title, shown', async ({ browser }) => {
  const context = await browser.newContext({ javaScriptEnabled: false, locale: 'ko-KR' });
  const page = await context.newPage();
  await page.goto('/');
  await expect(page.locator('.lp-giant')).toHaveText('07:00');
  await expect(page.locator('.lp-giant')).toBeVisible();
  await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
  await context.close();
});

test('while the Japanese title rises (320 and 1440), the key word keeps its two inks — a line that is all of it too', async ({ browser }) => {
  for (const viewport of [{ width: 320, height: 640 }, { width: 1440, height: 900 }]) {
    const context = await browser.newContext({ locale: 'ja-JP', viewport });
    const page = await context.newPage();
    // The rise ten times slower, to look at it before it ends.
    const cdp = await context.newCDPSession(page);
    await cdp.send('Animation.enable');
    await cdp.send('Animation.setPlaybackRate', { playbackRate: 0.1 });
    await page.goto('/ja/');
    const lines = page.locator('#hero-title .lp-line');
    await expect.poll(() => lines.count(), { intervals: [20] }).toBeGreaterThan(1);
    const during = await page.locator('#hero-title').evaluate((title) => {
      const em = title.querySelector<HTMLElement>('.lp-line .lp-em');
      const own = Array.from(title.querySelectorAll('.lp-line')).find((l) => l.textContent === '一緒に'); // a line that is all of it
      return { rising: title.querySelectorAll('.lp-line').length, text: em?.textContent ?? null, gradient: em ? getComputedStyle(em).backgroundImage : '',
        fill: em ? getComputedStyle(em).color : '', ownLineKept: own ? own.querySelector('.lp-em') !== null : null };
    });
    expect(during.rising, `${viewport.width}`).toBeGreaterThan(1); // still rising
    expect(during.text, `${viewport.width}`).toBe('一緒に');
    expect(during.gradient, `${viewport.width}`).toMatch(/linear-gradient/);
    expect(during.fill, `${viewport.width}`).toBe('rgba(0, 0, 0, 0)');
    if (during.ownLineKept !== null) expect(during.ownLineKept, `${viewport.width}: its own line`).toBe(true);
    await context.close();
  }
});

test('titles in their morning sky’s ink (light) and B2’s text (dark); the title’s key word in two inks, in every language', async ({ browser }) => {
  for (const scheme of ['light', 'dark'] as const) {
    const context = await browser.newContext({ colorScheme: scheme, locale: 'ko-KR', viewport: { width: 1440, height: 900 } });
    const page = await context.newPage();
    await page.goto('/?mock=out');
    const ink = (sel: string) => page.locator(sel).evaluate((el) => getComputedStyle(el).color);
    if (scheme === 'light') {
      expect(await ink('#steps-title')).toBe('rgb(19, 58, 107)'); // day
      expect(await ink('#same-title')).toBe('rgb(74, 36, 72)'); // dawn
      expect(await ink('#faq-title')).toBe('rgb(59, 37, 89)'); // the web app's sky
    } else for (const sel of ['#steps-title', '#same-title', '#faq-title']) expect(await ink(sel)).toBe('rgb(244, 241, 251)');
    for (const [path, word] of [['/', '함께'], ['/en/', 'shared'], ['/ja/', '一緒に']]) {
      await page.goto(`${path}?mock=out`);
      const em = page.locator('#hero-title .lp-em');
      await expect(page.locator('#hero-title .lp-line')).toHaveCount(0); // the title is text again after its rise
      await expect(em).toHaveText(word);
      expect(await em.evaluate((el) => getComputedStyle(el).backgroundImage)).toMatch(/linear-gradient/);
    }
    await context.close();
  }
});
