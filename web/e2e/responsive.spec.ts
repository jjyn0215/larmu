import { devices, expect, test, type Page } from '@playwright/test';

/*
 * W6: every screen at 768px and below (the design's narrow layout, `NARROW` in platform/media.ts) against the mock API —
 * nothing wider than the window, every control big enough to touch (44px, inline text links excepted) and named — and which
 * banner phones and tablets get (Chrome's device emulation: user agent, touch, screen size).
 */
const WIDTHS = [
  { width: 360, height: 740 }, // small Android phone
  { width: 390, height: 844 }, // iPhone
  { width: 599, height: 900 }, { width: 600, height: 900 }, // web v2: the 16 / 24px gutter
  { width: 768, height: 1024 }, // the old breakpoint (portrait tablet)
  { width: 900, height: 1024 }, // web v2 design width (iPadOS desktop mode)
  { width: 1023, height: 900 }, { width: 1024, height: 900 }, // web v2: drawer / folded nav
  { width: 1199, height: 900 }, { width: 1200, height: 900 }, // web v2: folded / wide nav
  { width: 1440, height: 1000 }, // web v2 design width
];
const PAGES: { name: string; url: string; ready(page: Page): Promise<unknown>; open?(page: Page): Promise<unknown> }[] = [
  { name: 'landing', url: '/', ready: (p) => p.getByRole('heading', { level: 1 }).waitFor() },
  { name: 'landing en', url: '/en/', ready: (p) => p.getByRole('heading', { level: 1 }).waitFor() },
  { name: 'policy page', url: '/privacy', ready: (p) => p.getByRole('heading', { level: 1 }).waitFor() },
  { name: 'sign-in', url: '/schedules?mock=out', ready: (p) => p.getByRole('button', { name: /Google/ }).first().waitFor() },
  { name: 'schedules', url: '/schedules?mock=1', ready: (p) => p.getByRole('heading', { level: 1 }).waitFor() },
  {
    name: 'schedule editor', url: '/schedules?mock=1', ready: (p) => p.getByRole('heading', { level: 1 }).waitFor(),
    open: (p) => p.getByRole('button', { name: '새 개인 일정' }).first().click(),
  },
  {
    name: 'schedule peek', url: '/schedules?mock=1', ready: (p) => p.getByRole('heading', { level: 1 }).waitFor(),
    open: (p) => p.getByRole('button', { name: /사이드 피크로 열기/ }).first().click(),
  },
  { name: 'week', url: '/schedules?mock=1&view=calendar', ready: (p) => p.getByRole('list', { name: '이번 주 일정' }).waitFor() },
  { name: 'groups', url: '/groups?mock=1', ready: (p) => p.getByRole('heading', { level: 1 }).waitFor() },
  { name: 'devices', url: '/devices?mock=1', ready: (p) => p.getByRole('heading', { level: 1 }).waitFor() },
  { name: 'account', url: '/account?mock=1', ready: (p) => p.getByRole('heading', { level: 1 }).waitFor() },
  { name: 'invite', url: '/invite?mock=out#e2e-token', ready: (p) => p.getByRole('heading', { level: 1 }).waitFor() },
  { name: 'invite preview', url: '/invite?mock=1#e2e-token-0123456789', ready: (p) => p.getByRole('heading', { name: '이 그룹의 알람 3개' }).waitFor() },
];

/** What on the page breaks the narrow layout: wider than the window, too small to touch, or without a name. */
function problems(page: Page) {
  return page.evaluate(() => {
    const vw = window.innerWidth;
    const out: string[] = [];
    const label = (el: Element) => `${el.tagName.toLowerCase()}${el.id ? '#' + el.id : ''}.${[...el.classList].join('.')} “${(el.textContent ?? '').trim().slice(0, 30)}”`;
    const shown = (el: Element) => {
      const r = el.getBoundingClientRect();
      const s = getComputedStyle(el);
      return r.width > 0 && r.height > 0 && s.visibility !== 'hidden' && s.display !== 'none' && !el.closest('[hidden], [aria-hidden="true"]');
    };
    const scrolls = (el: Element) => {
      for (let a = el.parentElement; a; a = a.parentElement) if (/(auto|scroll|hidden|clip)/.test(getComputedStyle(a).overflowX) && a !== document.documentElement && a !== document.body) return true;
      return false;
    };
    if (document.documentElement.scrollWidth > vw + 1) out.push(`page scrolls sideways: ${document.documentElement.scrollWidth} > ${vw}`);
    for (const el of document.querySelectorAll('body *')) {
      if (!shown(el) || el.closest('.skip-link')) continue;
      const r = el.getBoundingClientRect();
      if ((r.right > vw + 1 || r.left < -1) && !scrolls(el)) out.push(`wider than the window: ${label(el)} [${Math.round(r.left)}, ${Math.round(r.right)}]`);
    }
    const controls = 'button, a[href], input:not([type=hidden]), select, textarea, [role=button], [role=switch], [role=tab], [role=menuitem], [role=radio], [role=checkbox], [role=option]';
    for (const el of document.querySelectorAll(controls)) {
      if (!shown(el) || el.closest('.skip-link')) continue;
      const r = el.getBoundingClientRect();
      // WCAG 2.5.8: a link inside a sentence may stay the size of its text.
      const inline = el.tagName === 'A' && getComputedStyle(el).display === 'inline' && el.parentElement?.closest('p, li') !== null;
      const box = el.closest('label') ?? el; // a checkbox or radio is touched through its label
      const b = box.getBoundingClientRect();
      if (!inline && (Math.max(r.height, b.height) < 44 - 0.5 || Math.max(r.width, b.width) < 44 - 0.5)) out.push(`smaller than 44px: ${label(el)} ${Math.round(r.width)}×${Math.round(r.height)}`);
      const named = el.getAttribute('aria-label') || el.getAttribute('aria-labelledby') || el.getAttribute('title') || (el.textContent ?? '').trim()
        || (el as HTMLInputElement).labels?.length || el.querySelector('img[alt]:not([alt=""])');
      if (!named) out.push(`no name: ${label(el)}`);
    }
    return out;
  });
}

test('the check itself finds a page wider than the window, a small control and a nameless one', async ({ page }) => {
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
    document.querySelector('main')!.append(wide, small, nameless);
  });
  const found = (await problems(page)).join('\n');
  expect(found).toMatch(/page scrolls sideways|wider than the window/);
  expect(found).toMatch(/smaller than 44px: button.* “x”/);
  expect(found).toMatch(/no name: button/);
});

for (const size of WIDTHS) {
  for (const p of PAGES) {
    test(`${size.width}px · ${p.name}: fits, touchable, named`, async ({ page }) => {
      await page.setViewportSize(size);
      await page.goto(p.url);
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
  test(`${device}: the ${want === 'mobile' ? 'phone' : 'tablet'} banner, no ringing setting`, async ({ browser }) => {
    const { defaultBrowserType: _engine, ...descriptor } = devices[device];
    const context = await browser.newContext({ ...descriptor, locale: 'ko-KR' });
    await context.addInitScript(asReal(real), real);
    const page = await context.newPage();
    await page.goto('/devices?mock=1');
    await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
    await expect(page.getByRole('note')).toHaveAttribute('data-state', want);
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
  await expect(page.getByRole('note')).not.toHaveAttribute('data-state', /mobile|tablet/);
  await expect(page.getByRole('switch', { name: /이 브라우저에서 울리기/ })).toHaveCount(1); // what the phones above lack
  await context.close();
});
