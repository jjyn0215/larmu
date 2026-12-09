import { expect, test, type Page } from '@playwright/test';
import { readFileSync } from 'node:fs';
import { googleStandIn } from './gisStub';

/*
 * The landing (design/web-v3/landing-motion/claude3, user decision 2026-12-02) in the dev server: the chapters in both
 * languages on the app's sky, the bar and its anchors, the way to sign in with the site's language, the download buttons that
 * wait for their addresses, light or dark, reduced motion, the policy pages, someone signed in going to their schedules, and
 * none of the app on the landing (its own script only).
 */
const tokens = JSON.parse(readFileSync(new URL('../../ui-contract/tokens.json', import.meta.url), 'utf8'));
/** A token colour as the browser computes a registered `<color>` property. */
const rgb = (hex: string) => `rgb(${[1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16)).join(', ')})`;
const NIGHT_S1 = rgb(tokens.sky.stages.night.s1);
const DAY_S1 = rgb(tokens.sky.stages.day.s1);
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

test('the bar: its anchors go to their chapters; clear over the top, the glass tab bar once the page moves, in the theme under it', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto('/');
  const bar = page.locator('.lp-bar');
  await expect(bar).not.toHaveAttribute('data-scrolled', '');
  await page.getByRole('navigation', { name: '페이지 안내' }).getByRole('link', { name: '시작하기' }).click();
  await expect.poll(() => page.locator('#start').evaluate((el) => Math.abs(el.getBoundingClientRect().top) <= 1)).toBe(true);
  await expect(bar).toHaveAttribute('data-scrolled', '');
  await expect(bar).toHaveAttribute('data-theme', 'light'); // the day sky's dark ink
  expect(await page.locator('.lp-bar-in').evaluate((el) => getComputedStyle(el).backdropFilter)).toMatch(/blur/);
  await page.getByRole('navigation', { name: '페이지 안내' }).getByRole('link', { name: '다운로드' }).click();
  await expect.poll(() => page.locator('#download').evaluate((el) => Math.abs(el.getBoundingClientRect().top) <= 1)).toBe(true);
  await expect(bar).toHaveAttribute('data-theme', 'dark');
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
  expect(await page.evaluate(() => document.activeElement?.className)).toBe('lp-btn');
});

test('the language link goes to the other language and becomes the app’s language', async ({ page }) => {
  await page.goto('/');
  // Three languages (ko, en, ja): the bar's language is a menu of them, each in its own name.
  await page.getByRole('banner').locator('summary').click();
  await page.getByRole('banner').getByRole('link', { name: 'English' }).click();
  await expect(page).toHaveURL(/\/en\/$/);
  await expect(page.locator('html')).toHaveAttribute('lang', 'en');
  expect(await page.evaluate(() => localStorage.getItem('larmu.lang'))).toBe('en');
  await page.getByRole('banner').locator('summary').click();
  await page.getByRole('banner').getByRole('link', { name: '한국어' }).click();
  await expect(page.locator('html')).toHaveAttribute('lang', 'ko');
});

test('the moon button: dark is every section under the night sky, saved as this browser’s choice like the app’s; again gives light', async ({ browser }) => {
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
  // The bar keeps the dark theme over the day sky: its glass is there from the start.
  expect(await page.locator('.lp-bar-in').evaluate((el) => getComputedStyle(el).backgroundColor)).not.toBe('rgba(0, 0, 0, 0)');
  await expect(page.getByRole('heading', { level: 2, name: '시작은 세 단계' })).toHaveCSS('opacity', '1');
  await context.close();
});

test('the skip link shows when focused, in the dark theme’s colours, and moves focus into the page', async ({ page }) => {
  await page.goto('/');
  await page.keyboard.press('Tab');
  const skip = page.getByRole('link', { name: '본문으로 건너뛰기' });
  await expect(skip).toBeFocused();
  await expect(skip).toBeInViewport();
  await expect(skip).toHaveCSS('background-color', 'rgb(255, 211, 176)'); // --accent
  await expect(skip).toHaveCSS('color', 'rgb(26, 28, 59)'); // --on-accent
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
  await expect(page.locator('.lp-gsi')).toBeHidden();
  await expect(page.locator('.lp-hero').getByRole('link', { name: '웹에서 일정 관리' })).toBeVisible();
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
  await expect(page.locator('.lp-gsi')).toBeHidden();
  await expect(page.locator('script[src*="accounts.google.com"]')).toHaveCount(0);
  await expect(page.locator('.lp-hero').getByRole('link', { name: '웹에서 일정 관리' })).toBeVisible();
});

test('the Google button on: Google’s script and button only, sent the origin and no path; the button shows under the title', async ({ page }) => {
  test.skip(!LANDING_GIS, 'needs a run with the landing’s Google button on (VITE_LANDING_GIS=1)');
  const away: { url: string; referer: string | null }[] = [];
  page.on('request', (r) => { const url = new URL(r.url()); if (url.host !== '127.0.0.1:5199') away.push({ url: url.origin + url.pathname, referer: r.headers().referer ?? null }); });
  await page.goto('/');
  await expect(page.locator('.lp-gsi')).toBeVisible(); // the dev server has no API: the signed-in check says nothing, the landing stays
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
  if (LANDING_GIS) await expect(page.locator('.lp-gsi')).toBeVisible(); // the check ran, with its flag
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
