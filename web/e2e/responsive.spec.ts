import { devices, expect, test, type Page } from '@playwright/test';
import { problems } from './layoutChecks';

/*
 * W6, on web v4 from V8 (docs/web-v4-plan.md 4.2 and 6.1): every screen of the v4 default (no `?ui=`, this spec's browser starts
 * with no kept choice: playwright.config.ts) at the widths of its frames — the tab bar under 600px, the rail to 1023px, the
 * sidebar from 1024px, the editor beside the list from 1024px and always from 1280px — against the mock API: nothing wider
 * than the window, every control big enough to touch (its press area, 44px; inline text links excepted) and named; and which
 * banner phones and tablets get (Chrome's device emulation: user agent, touch, screen size).
 */
const WIDTHS = [
  { width: 360, height: 740 }, // small Android phone
  { width: 390, height: 844 }, // iPhone
  { width: 599, height: 900 }, { width: 600, height: 900 }, // the tab bar / the rail
  { width: 768, height: 1024 }, // portrait tablet
  { width: 900, height: 1024 }, // iPadOS desktop mode
  { width: 1023, height: 900 }, { width: 1024, height: 900 }, // the rail / the sidebar (the editor beside the list from here)
  { width: 1279, height: 900 }, { width: 1280, height: 900 }, // the inspector's boundary (4.2)
  { width: 1440, height: 1000 }, // the design width
  { width: 640, height: 360 }, // a 1280×720 screen at 200% zoom (6.1)
];
/** The states below at the widths 6.1 and 4.2 name (360·390·600·768·900·1024·1280·1440) and 200% zoom. */
const FINAL_WIDTHS = [360, 390, 600, 640, 768, 900, 1024, 1280, 1440];
const RING_USER = '00000000-0000-4000-8000-00000000a11c';
/** This browser rings (the dev mock's ring-plan for `mock=e2e`): notifications allowed, the setting on. */
const ringOn = async (page: Page) => {
  await page.context().grantPermissions(['notifications']);
  await page.context().addInitScript((user) => { localStorage.setItem(`larmu.ring.on.${user}`, '1'); }, RING_USER);
};
/** The editor: the inspector beside the list (from 1024px) or a panel or the whole screen over the page. */
const editor = (page: Page, name: string) => page.getByRole('complementary', { name }).or(page.getByRole('dialog', { name }));
const row = (page: Page, name: string) => page.getByRole('list', { name: '일정' }).getByRole('button', { name });
const PAGES: {
  name: string; url: string | (() => string); ready(page: Page): Promise<unknown>; open?(page: Page): Promise<unknown>;
  /** Before the page loads (the context's permissions and storage). */
  prepare?(page: Page): Promise<unknown>;
  /** Only these widths (the states). */
  widths?: number[];
}[] = [
  { name: 'landing', url: '/', ready: (p) => p.getByRole('heading', { level: 1 }).waitFor() },
  { name: 'landing en', url: '/en/', ready: (p) => p.getByRole('heading', { level: 1 }).waitFor() },
  // Google's button under the title (user decision 2026-12-09; the dev mock draws a stand-in of Google's 400 px pill).
  { name: 'landing, Google button', url: '/?mock=out', ready: (p) => p.locator('.lp-gsi .gis-mock').waitFor() },
  { name: 'landing, sign-up', url: '/?mock=new', ready: (p) => p.locator('.lp-gsi .gis-mock').waitFor(),
    open: async (p) => { await p.locator('.lp-gsi .gis-mock').click(); await p.getByRole('dialog', { name: '계정 만들기' }).waitFor(); } },
  { name: 'policy page', url: '/privacy', ready: (p) => p.getByRole('heading', { level: 1 }).waitFor() },
  { name: 'sign-in', url: '/schedules?mock=out', ready: (p) => p.getByRole('button', { name: /Google/ }).first().waitFor() },
  { name: 'schedules', url: '/schedules?mock=1', ready: (p) => row(p, '출근 준비').waitFor() },
  {
    name: 'new alarm', url: '/schedules?mock=1', ready: (p) => row(p, '출근 준비').waitFor(),
    open: async (p) => { await p.keyboard.press('n'); await editor(p, '새 알람').waitFor(); },
  },
  {
    name: 'alarm editor', url: '/schedules?mock=1', ready: (p) => row(p, '출근 준비').waitFor(),
    open: async (p) => { await row(p, '출근 준비').click(); await editor(p, '알람 편집').waitFor(); },
  },
  { name: 'week', url: '/schedules?mock=1&view=calendar', ready: (p) => p.locator('.wk-grid, .wk-day').first().waitFor() },
  { name: 'groups', url: '/groups?mock=1', ready: (p) => p.getByRole('heading', { level: 1 }).waitFor() },
  { name: 'devices', url: '/devices?mock=1', ready: (p) => p.getByRole('heading', { level: 1 }).waitFor() },
  { name: 'account', url: '/account?mock=1', ready: (p) => p.getByRole('heading', { level: 1 }).waitFor() },
  { name: 'invite', url: '/invite?mock=out#e2e-token', ready: (p) => p.getByRole('heading', { level: 1 }).waitFor() },
  { name: 'invite preview', url: '/invite?mock=1#e2e-token-0123456789', ready: (p) => p.getByText('이 그룹의 알람 3개').waitFor() },
  // The states: bands, errors, empty states and the dialogs that ask.
  {
    name: 'missed band', widths: FINAL_WIDTHS, prepare: ringOn, url: () => `/groups?mock=e2e&ringAt=${Date.now() - 20 * 60_000}`,
    ready: (p) => p.getByText(/놓친 알람 1개/).waitFor(), open: (p) => p.getByRole('button', { name: '보기' }).click(),
  },
  {
    name: 'ringing screen', widths: FINAL_WIDTHS, prepare: ringOn, url: () => `/groups?mock=e2e&ringAt=${Date.now() + 1500}`,
    ready: (p) => p.getByRole('alertdialog').waitFor({ timeout: 10_000 }),
  },
  {
    name: 'unsaved changes', widths: FINAL_WIDTHS, url: '/schedules?mock=1', ready: (p) => row(p, '출근 준비').waitFor(),
    open: async (p) => {
      await row(p, '출근 준비').click(); // a personal alarm: its name can change
      await editor(p, '알람 편집').getByLabel('이름').fill('바뀐 이름');
      await p.keyboard.press('Escape');
      await p.getByRole('alertdialog', { name: '저장하지 않은 변경이 있어요' }).waitFor();
    },
  },
  { name: 'help', widths: FINAL_WIDTHS, url: '/schedules?mock=1', ready: (p) => row(p, '출근 준비').waitFor(),
    // In the top bar under 600px; from there in the menu of who is signed in, at the end of the rail or sidebar.
    open: async (p) => {
      const top = p.getByRole('banner').getByRole('button', { name: '도움말' });
      if (await top.isVisible()) await top.click();
      else { await p.locator('.side-end').getByRole('button').last().click(); await p.getByRole('menuitem', { name: '도움말' }).click(); }
      await p.getByRole('dialog', { name: '도움말' }).waitFor();
    } },
  { name: 'server down', widths: FINAL_WIDTHS, url: '/schedules?mock=down', ready: (p) => p.getByText('서버에 문제가 있어 불러오지 못했어요.').waitFor() },
  { name: 'offline', widths: FINAL_WIDTHS, url: '/groups?mock=1', ready: (p) => p.getByRole('heading', { level: 1 }).waitFor(),
    open: async (p) => { await p.context().setOffline(true); await p.getByText('오프라인이에요.').waitFor(); } },
  { name: 'invite gone', widths: FINAL_WIDTHS, url: '/invite?mock=gone#e2e-token-0123456789',
    ready: (p) => p.getByRole('heading', { name: '이 초대 링크를 쓸 수 없어요' }).waitFor() },
  { name: 'no groups', widths: FINAL_WIDTHS, url: '/groups?mock=nogroups', ready: (p) => p.getByRole('heading', { name: '가입한 그룹이 없어요' }).waitFor() },
];

test('the check itself finds a page wider than the window, a small control (its press area, not its box: 43 is short), a covered one and a nameless one', async ({ page }) => {
  await page.setViewportSize(WIDTHS[0]);
  await page.goto('/schedules?mock=out');
  await PAGES[0].ready(page);
  await page.evaluate(() => {
    const wide = Object.assign(document.createElement('div'), { textContent: 'wide' });
    wide.style.width = '900px';
    const small = Object.assign(document.createElement('button'), { textContent: 'x' });
    small.style.cssText = 'width:20px;height:20px;padding:0;min-width:0;min-height:0';
    const nameless = document.createElement('button');
    nameless.style.cssText = 'width:48px;height:48px';
    // 36 px to see with a 44 px press area (B2's small controls, U5): passes. The same without the hit area: too small.
    const sheet = new CSSStyleSheet();
    sheet.replaceSync('.hit36 { position: relative; } .hit36::after { content: ""; position: absolute; inset: min(0px, (100% - 44px) / 2) 0; }'); // ds.css's rule
    document.adoptedStyleSheets = [...document.adoptedStyleSheets, sheet];
    const roomy = Object.assign(document.createElement('button'), { textContent: 'hit', className: 'hit36' });
    roomy.style.cssText = 'width:80px;height:36px;padding:0;min-height:0;display:flex;margin:24px 0'; // a flex box like B2's buttons
    const tight = Object.assign(document.createElement('button'), { textContent: 'tight' });
    tight.style.cssText = 'width:80px;height:36px;padding:0;min-height:0;display:flex;margin:24px 0';
    // A hit area one pixel short of 44 (43): too small. A 48 px button with something over a part of it: covered.
    sheet.replaceSync(`${[...sheet.cssRules].map((r) => r.cssText).join(' ')} .hit43 { position: relative; } .hit43::after { content: ""; position: absolute; inset: min(0px, (100% - 43px) / 2) 0; }`);
    const short = Object.assign(document.createElement('button'), { textContent: 'short', className: 'hit43' });
    short.style.cssText = 'width:80px;height:36px;padding:0;min-height:0;display:flex;margin:24px 0';
    const holder = document.createElement('div');
    holder.style.cssText = 'position:relative;width:48px;margin:24px 0';
    const under = Object.assign(document.createElement('button'), { textContent: 'under' });
    under.style.cssText = 'width:48px;height:48px;padding:0;min-height:0;display:flex';
    const lid = document.createElement('div');
    lid.style.cssText = 'position:absolute;top:0;right:0;width:16px;height:48px;background:transparent';
    holder.append(under, lid);
    document.querySelector('main')!.append(wide, small, nameless, roomy, tight, short, holder);
  });
  const found = (await problems(page)).join('\n');
  expect(found).toMatch(/page scrolls sideways|wider than the window/);
  expect(found).toMatch(/smaller than 44px: button.* “x”/);
  expect(found).toMatch(/smaller than 44px: button.* “tight”/);
  expect(found).not.toMatch(/“hit”/);
  expect(found).toMatch(/smaller than 44px: button.hit43 “short”/);
  expect(found).toMatch(/covered: button. “under” 48×48/);
  expect(found).toMatch(/no name: button/);
});

for (const size of WIDTHS) {
  for (const p of PAGES) {
    if (p.widths && !p.widths.includes(size.width)) continue;
    test(`${size.width}px${size.height < 560 ? `×${size.height}` : ''} · ${p.name}: fits, touchable, named`, async ({ page }) => {
      await page.setViewportSize(size);
      await p.prepare?.(page);
      await page.goto(typeof p.url === 'string' ? p.url : p.url());
      await p.ready(page);
      if (p.open) { await p.open(page); await page.waitForTimeout(700); } // the sheet's entrance has settled
      await page.waitForTimeout(300); // lazily loaded panels and the plan read
      expect(await problems(page)).toEqual([]);
    });
  }
}

/**
 * What real devices report where Chrome's emulation does not (it gives every `isMobile` device UA Client Hints mobile=true and
 * makes any `hasTouch` page touch-only): Chrome on Android tablets says mobile=false, Safari has no Client Hints, iPadOS in
 * its default desktop mode reports a Mac with touch points, a touch PC's primary pointer is its mouse.
 */
type Real = { mobile?: boolean | null; platform?: string; touchPoints?: number };
const BANNERS: { device: string; real: Real; want: string }[] = [
  { device: 'Pixel 7', real: {}, want: 'mobile' },
  { device: 'iPhone 15', real: { mobile: null, platform: 'iPhone' }, want: 'mobile' },
  { device: 'Galaxy Tab S9', real: { mobile: false }, want: 'tablet' },
  { device: 'iPad Pro 11', real: { mobile: null, platform: 'MacIntel', touchPoints: 5 }, want: 'tablet' },
  { device: 'iPad Mini', real: { mobile: null, platform: 'iPad' }, want: 'tablet' },
];
const asReal = (real: Real) => (o: Real) => {
  const set = (name: string, value: unknown) => Object.defineProperty(Navigator.prototype, name, { get: () => value, configurable: true });
  if (o.mobile !== undefined) set('userAgentData', o.mobile === null ? undefined : { mobile: o.mobile, brands: [], platform: '' });
  if (o.platform) set('platform', o.platform);
  if (o.touchPoints !== undefined) set('maxTouchPoints', o.touchPoints);
};

for (const { device, real, want } of BANNERS) {
  test(`${device}: a ${want === 'mobile' ? 'phone' : 'tablet'} — no ringing setting, and no line about it on every page (web polish)`, async ({ browser }) => {
    const { defaultBrowserType: _engine, ...descriptor } = devices[device];
    const context = await browser.newContext({ ...descriptor, locale: 'ko-KR' });
    await context.addInitScript(asReal(real), real);
    const page = await context.newPage();
    await page.goto('/devices?mock=1');
    await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
    await expect(page.getByRole('note', { name: '이 브라우저의 울림' })).toHaveCount(0);
    await expect(page.getByRole('switch', { name: /이 브라우저에서 울리기/ })).toHaveCount(0);
    await context.close();
  });
}

test('a touch-screen PC whose primary pointer is a mouse keeps the ringing setting', async ({ browser }) => {
  const real = { mobile: false, touchPoints: 10 };
  const context = await browser.newContext({ viewport: { width: 1280, height: 800 }, locale: 'ko-KR' });
  await context.addInitScript(asReal(real), real);
  const page = await context.newPage();
  await page.goto('/devices?mock=1');
  await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
  await expect(page.getByRole('switch', { name: /이 브라우저에서 울리기/ })).toHaveCount(1); // what the phones above lack
  await context.close();
});

for (const size of [{ width: 640, height: 360 }, { width: 1280, height: 560 }]) {
  test(`${size.width}×${size.height} (200% zoom, or short): the frame does not hold the page — the list scrolls to its end under no bar; nothing wider than the window`, async ({ page }) => {
    await page.setViewportSize(size);
    await page.goto('/schedules?mock=1');
    await row(page, '출근 준비').waitFor();
    const last = page.getByRole('list', { name: '일정' }).getByRole('button').last();
    await last.scrollIntoViewIfNeeded();
    // Its middle is its own: no bar or rail stays drawn over the page's end.
    expect(await last.evaluate((el) => { const r = el.getBoundingClientRect(); return el.contains(document.elementFromPoint(r.x + r.width / 2, r.y + r.height / 2)); })).toBe(true);
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(size.width);
    expect(await problems(page)).toEqual([]);
  });
}
