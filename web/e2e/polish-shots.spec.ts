import { test, type Browser, type BrowserContext, type CDPSession, type Page } from '@playwright/test';
import { mkdirSync, writeFileSync } from 'node:fs';

/*
 * Before/after captures of the signed-in frame (web polish 2026-12-03) against the mock API: the screens the polish changed at
 * 1280, 1024 and 390 px, light and dark, ko and ja, as `<dir>/design/<screen>__<width>__<scheme>__<lang>.png` (the web check's
 * contact-sheet names), and the open and close frames of the dialog, the peek, the sheet and the drawer as
 * `<dir>/motion/<name>/NNN.jpg` with the animations that ran. Only with `LARMU_POLISH_SHOTS=<dir>`; skipped otherwise.
 */
const DIR = process.env.LARMU_POLISH_SHOTS?.replace(/\/$/, '') ?? null;
const ME = 'a0000000-0000-4000-8000-000000000001'; // 출근 준비 (personal)
const FAMILY = 'a0000000-0000-4000-8000-000000000002'; // 가족 아침 식사 (group, 민아)
const G1 = '00000000-0000-4000-8000-000000000001';
const RING_USER = '00000000-0000-4000-8000-00000000a11c';
const WIDTHS = [1280, 1024, 390] as const;
const height = (w: number) => (w === 390 ? 844 : 860);

type Shot = { name: string; url: () => string; ring?: boolean; widths?: readonly number[]; act?(page: Page, width: number): Promise<unknown> };

const settle = (page: Page, ms = 450) => page.waitForTimeout(ms);
const heading = (page: Page) => page.locator('#main h1').first().waitFor({ timeout: 15_000 });

const SHOTS: Shot[] = [
  { name: 'a01-schedules', url: () => '/schedules?mock=1' },
  { name: 'a02-peek-personal', url: () => `/schedules?mock=1&peek=${ME}`, act: (p) => p.locator('.peek-title').waitFor() },
  { name: 'a03-peek-group', url: () => `/schedules?mock=1&peek=${FAMILY}`, act: (p) => p.locator('.peek-title').waitFor() },
  { name: 'a04-peek-h12', url: () => `/schedules?mock=1&h12=1&peek=${ME}`, act: (p) => p.locator('.peek-title').waitFor() },
  { name: 'a05-calendar', url: () => '/schedules?mock=1&view=calendar' },
  {
    name: 'a06-nav-open', url: () => '/schedules?mock=1', act: async (p, w) => {
      if (w === 390) return p.locator('.web-top button[aria-controls]').first().click();
      // The account menu where there is one (after); before, the footer as it was.
      const menu = p.locator('.me-menu-btn');
      if (await menu.count()) await menu.click();
      else if (w === 1024) await p.locator('.web-nav a').first().hover();
    },
  },
  { name: 'a07-invites', url: () => `/groups?mock=1&g=${G1}&tab=members`, act: async (p) => {
    await p.locator('.inv-make button').first().click();
    await p.locator('.link-box').waitFor();
  } },
  { name: 'a08-bands', ring: true, url: () => `/groups?mock=e2e&ringAt=${Date.now() - 20 * 60_000}`, act: (p) => p.locator('.wband').first().waitFor({ timeout: 10_000 }) },
  { name: 'a09-devices-ring-on', ring: true, url: () => '/devices?mock=1' },
  { name: 'a10-conflict', url: () => `/schedules?mock=conflict&peek=${FAMILY}`, act: (p) => conflict(p) },
  { name: 'a11-conflict-mine', url: () => `/schedules?mock=conflict-mine&peek=${ME}`, act: (p) => conflict(p) },
  { name: 'a12-ring-setup', url: () => '/devices?mock=1&ring=setup', act: (p) => p.getByRole('alertdialog').waitFor() },
  { name: 'p04-login', url: () => '/schedules?mock=out' },
  // After only: several bands at once (a missed alarm, offline and the page's sound when it is locked), as they stack and
  // opened: the missed alarm is required and always open, offline the first of the others, the rest behind “{n}개 더 보기”.
  // The folded nav's brand under the pointer.
  { name: 'a13-bands-stack', ring: true, url: () => `/groups?mock=e2e&ringAt=${Date.now() - 20 * 60_000}`, act: async (p) => {
    await p.locator('.wband').first().waitFor({ timeout: 10_000 });
    await p.context().setOffline(true);
    await p.locator('.band-slot[data-band="offline"]:not([hidden])').waitFor({ timeout: 10_000 });
  } },
  { name: 'a14-bands-open', ring: true, url: () => `/groups?mock=e2e&ringAt=${Date.now() - 20 * 60_000}`, act: async (p) => {
    await p.locator('.wband').first().waitFor({ timeout: 10_000 });
    await p.context().setOffline(true);
    await p.locator('.band-slot[data-band="offline"]:not([hidden])').waitFor({ timeout: 10_000 });
    if (await p.locator('.bands-more').count()) await p.locator('.bands-more').click();
  } },
  { name: 'a15-rail-hover', widths: [1024], url: () => '/schedules?mock=1', act: (p) => p.locator('.rail-toggle').hover() },
];

async function conflict(page: Page) {
  await page.locator('.peek-title').waitFor();
  const name = page.locator('.peek input.field').first();
  await name.fill(`${await name.inputValue()} 2`);
  await page.locator('.peek-save .btn-primary, .peek-save button').last().click();
  await page.getByRole('alertdialog').waitFor({ timeout: 10_000 });
}

async function context(browser: Browser, width: number, scheme: 'light' | 'dark', lang: string, ring = false, reducedMotion: 'reduce' | 'no-preference' = 'no-preference') {
  const ctx = await browser.newContext({ viewport: { width, height: height(width) }, colorScheme: scheme, reducedMotion, locale: lang === 'ja' ? 'ja-JP' : 'ko-KR', timezoneId: 'Asia/Seoul' });
  await ctx.addInitScript(([l, user, on]) => {
    localStorage.setItem('larmu.lang', l);
    if (on) localStorage.setItem(`larmu.ring.on.${user}`, '1');
  }, [lang, RING_USER, ring ? '1' : ''] as const);
  if (ring) await ctx.grantPermissions(['notifications']);
  return ctx;
}

test.describe('polish shots', () => {
  test.skip(!DIR, 'LARMU_POLISH_SHOTS=<dir> takes the captures');
  test.describe.configure({ timeout: 600_000 });

  for (const lang of ['ko', 'ja']) for (const scheme of ['light', 'dark'] as const) {
    test(`design ${lang} ${scheme}`, async ({ browser }) => {
      mkdirSync(`${DIR}/design`, { recursive: true });
      for (const width of WIDTHS) {
        for (const shot of SHOTS) {
          if (shot.widths && !shot.widths.includes(width)) continue;
          const ctx = await context(browser, width, scheme, lang, shot.ring);
          const page = await ctx.newPage();
          try {
            await page.goto(shot.url());
            if (shot.name.startsWith('p')) await page.locator('main button').first().waitFor({ timeout: 15_000 });
            else await heading(page);
            await settle(page, 700);
            await shot.act?.(page, width);
            await settle(page);
            await page.screenshot({ path: `${DIR}/design/${shot.name}__${width}__${scheme}__${lang}.png` });
          } catch (e) {
            writeFileSync(`${DIR}/design/${shot.name}__${width}__${scheme}__${lang}.err.txt`, String(e));
          } finally {
            await ctx.close();
          }
        }
      }
    });
  }

  for (const motion of ['no-preference', 'reduce'] as const) for (const width of [1280, 390]) {
    test(`motion ${motion} ${width}`, async ({ browser }) => {
      const ctx = await context(browser, width, 'light', 'ko', false, motion);
      const page = await ctx.newPage();
      const cdp = await ctx.newCDPSession(page);
      const tag = `${motion}-${width}`;
      await page.goto('/schedules?mock=1');
      await heading(page);
      await settle(page, 900);
      const open = page.locator(`[data-peek-open="${ME}"], .si-open`).first();
      await record(ctx, page, cdp, `${tag}-peek-open`, () => open.click());
      await record(ctx, page, cdp, `${tag}-peek-close`, () => page.locator('.peek-top button').first().click());
      await settle(page);
      if (width === 390) await page.locator('.web-top button[aria-controls]').first().click().then(() => settle(page));
      await record(ctx, page, cdp, `${tag}-help-open`, () => page.locator('.top-help, .nav-btn').first().click());
      await record(ctx, page, cdp, `${tag}-help-close`, () => page.keyboard.press('Escape'));
      if (width === 390) {
        await record(ctx, page, cdp, `${tag}-drawer-open`, () => page.locator('.web-top button[aria-controls]').first().click());
        await record(ctx, page, cdp, `${tag}-drawer-close`, () => page.keyboard.press('Escape'));
      }
      await ctx.close();
    });
  }
});

async function record(_ctx: BrowserContext, page: Page, cdp: CDPSession, name: string, act: () => Promise<unknown>, ms = 700) {
  const dir = `${DIR}/motion/${name}`;
  mkdirSync(dir, { recursive: true });
  const frames: string[] = [];
  const onFrame = (f: { data: string; sessionId: number }) => {
    frames.push(f.data);
    void cdp.send('Page.screencastFrameAck', { sessionId: f.sessionId }).catch(() => {});
  };
  cdp.on('Page.screencastFrame', onFrame);
  await cdp.send('Page.startScreencast', { format: 'jpeg', quality: 60, everyNthFrame: 1 });
  await page.waitForTimeout(80);
  await act();
  await page.waitForTimeout(40);
  const anims = await page.evaluate(() => document.getAnimations().map((a) => {
    const e = a.effect as KeyframeEffect | null;
    const target = e?.target as Element | null;
    return `${(a as CSSAnimation).animationName ?? ''} ${e?.getComputedTiming().duration}ms @${target ? `${target.tagName.toLowerCase()}.${[...target.classList].join('.')}` : ''}`;
  }));
  await page.waitForTimeout(ms);
  await cdp.send('Page.stopScreencast');
  cdp.off('Page.screencastFrame', onFrame);
  frames.forEach((data, i) => writeFileSync(`${dir}/${String(i).padStart(3, '0')}.jpg`, Buffer.from(data, 'base64')));
  writeFileSync(`${dir}/summary.json`, JSON.stringify({ name, frames: frames.length, animations: anims }, null, 1));
}
