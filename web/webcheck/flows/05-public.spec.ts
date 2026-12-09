import { axe, BASE, expect, pageProblems, test } from './support';

/* F90–F93: the public site — every page answers, its links resolve, no console/CSP errors, language menu, in-app browser notice. */
const PAGES = ['/', '/en/', '/ja/', '/privacy/', '/terms/', '/en/privacy/', '/en/terms/', '/support/', '/en/support/', '/ja/support/', '/login', '/login?lang=ja'];

test('F90 공개 페이지: 응답, 링크, axe, 넘침', async ({ page, ev, request }) => {
  ev.watch(page, 'public');
  const links = new Set<string>();
  for (const path of PAGES) {
    const r = await page.goto(path);
    await page.waitForLoadState('load'); await page.waitForTimeout(1500);
    ev.note(`${path}: ${r?.status()} title="${await page.title()}" csp=${(r?.headers()['content-security-policy'] ?? '').length > 0}`);
    for (const href of await page.locator('a[href]').evaluateAll((as) => as.map((a) => (a as HTMLAnchorElement).href))) if (href.startsWith(BASE)) links.add(href.split('#')[0]!);
    const v = await axe(page, ev, `public${path.replace(/[/?=]/g, '_')}`);
    ev.note(`${path} axe: ${v.map((x) => `${x.id}(${x.impact}:${x.nodes.length})`).join(',') || 'none'} problems=${JSON.stringify(await pageProblems(page))}`);
  }
  for (const href of links) {
    const r = await request.get(href);
    if (r.status() >= 400) ev.note(`broken link ${href}: ${r.status()}`);
  }
  ev.note(`internal links checked: ${links.size}`);
  // Assets that must be 404, never the app page (Caddy rules).
  for (const path of ['/assets/nope.js', '/site/nope.png', '/fonts/nope.woff2', '/.well-known/nope']) {
    const r = await request.get(path);
    ev.note(`${path}: ${r.status()} ${r.headers()['content-type']}`);
  }
});

test('F91 랜딩 언어 메뉴(ko→ja→en)와 /ja/ 정책 링크', async ({ page, ev }) => {
  ev.watch(page, 'lang');
  await page.goto('/');
  const menu = page.locator('.site-langs > summary, details.site-langs summary').first();
  if (await menu.count()) {
    await menu.click();
    await ev.shot(page, 'lang-menu-open');
    const ja = page.getByRole('link', { name: /日本語/ });
    ev.note(`ja link: ${await ja.count()}`);
    if (await ja.count()) { await ja.first().click(); await page.waitForLoadState(); ev.note(`after ja: ${page.url()} lang=${await page.locator('html').getAttribute('lang')}`); }
  } else ev.note('no language menu found');
  await page.goto('/ja/');
  const policy = await page.locator('footer a').evaluateAll((as) => as.map((a) => `${a.textContent?.trim()} → ${(a as HTMLAnchorElement).getAttribute('href')}`));
  ev.note(`ja footer: ${policy.join(' | ')}`);
  await ev.shot(page, 'ja-landing', { fullPage: true });
});

test('F92 인앱 브라우저(카카오톡)에서 로그인: 외부 브라우저 안내', async ({ browser, ev }) => {
  const ctx = await browser.newContext({ baseURL: BASE, userAgent: 'Mozilla/5.0 (Linux; Android 14; SM-S926N Build/UP1A.231005.007; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.6778.135 Mobile Safari/537.36 KAKAOTALK/10.8.0', viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true, locale: 'ko-KR' });
  const page = await ctx.newPage();
  ev.watch(page, 'inapp');
  await page.goto('/login');
  await page.waitForTimeout(1500);
  await ev.shot(page, 'inapp-login', { fullPage: true });
  ev.note(`in-app login: ${(await page.locator('body').innerText()).replace(/\s+/g, ' ').slice(0, 400)}`);
  await expect(page.getByRole('button', { name: /^Google/ })).toHaveCount(0);
  await ctx.close();
});

test('F93 운영 번들(app.prod.html) 로그인 화면: Firebase 설정이 들어간 진짜 버튼, CSP 위반 없음', async ({ page, ev }) => {
  ev.watch(page, 'prod');
  // swap-app.sh switches app.html; here the production page is opened by its own file name through Caddy's try_files.
  const r = await page.goto('/app.prod.html');
  ev.note(`/app.prod.html: ${r?.status()}`);
  await page.waitForTimeout(3000);
  await ev.shot(page, 'prod-login');
  ev.note(`prod login text: ${(await page.locator('body').innerText()).replace(/\s+/g, ' ').slice(0, 300)}`);
  const csp = await page.evaluate(() => (window as unknown as { __csp: unknown[] }).__csp);
  ev.note(`CSP violations: ${JSON.stringify(csp)}`);
});

test('F94 랜딩 단계 목록: 화면에 들어온 뒤의 글자 대비(스크롤 연출 이후)', async ({ browser, ev }) => {
  for (const motion of ['no-preference', 'reduce'] as const) {
    const ctx = await browser.newContext({ baseURL: BASE, reducedMotion: motion, viewport: { width: 1280, height: 860 }, locale: 'ko-KR' });
    const page = await ctx.newPage();
    ev.watch(page, `steps-${motion}`);
    await page.goto('/');
    await page.waitForTimeout(1500);
    for (let y = 0; y < 12; y++) { await page.mouse.wheel(0, 400); await page.waitForTimeout(250); }
    // Lenis moves the page continuously: no "stable" wait, the browser's own scroll instead.
    const out: string[] = [];
    for (const sel of ['ol > li > strong', '.lp-time']) {
      await page.evaluate((q) => document.querySelector(q)?.scrollIntoView({ block: 'center' }), sel);
      await page.waitForTimeout(2500);
      await ev.shot(page, `steps-${motion}-${sel.replace(/[^a-z]/g, '')}`);
      out.push(...await page.evaluate((q) => [...document.querySelectorAll(q)].slice(0, 3).map((e) => {
        const cs = getComputedStyle(e); const r = e.getBoundingClientRect();
        return `${q} "${(e.textContent ?? '').trim().slice(0, 20)}" color=${cs.color} opacity=${cs.opacity} top=${Math.round(r.top)}`;
      }), sel));
    }
    const colors = out;
    ev.note(`${motion}: ${colors.join(' | ')}`);
    const v = await axe(page, ev, `steps-${motion}`);
    ev.note(`${motion} axe after scroll: ${v.map((x) => `${x.id}(${x.nodes.length}) ${x.nodes.slice(0, 2).map((n) => n.summary.slice(70, 170)).join(' / ')}`).join(',') || 'none'}`);
    await ctx.close();
  }
});
