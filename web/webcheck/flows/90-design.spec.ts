import { mkdirSync } from 'node:fs';
import type { Page } from '@playwright/test';
import { seedDesigner } from './seed';
import { BASE, Evidence, loginBudget, pageProblems, RUN, sid, test } from './support';
import { existsSync } from 'node:fs';

/*
 * Design captures for the contact sheets (sheets.mjs): every screen at 1280, 1024 and 390, light and dark, ko and ja, as
 * `<screen>__<width>__<scheme>__<lang>.png` under $RUN/design/. Also each capture's layout problems (problems.jsonl).
 */
const OUT = `${RUN}/design`;
mkdirSync(OUT, { recursive: true });
const WIDTHS = [1280, 1024, 390];
const SCHEMES = ['light', 'dark'] as const;
const LANGS = ['ko', 'ja'] as const;

async function cap(page: Page, ev: Evidence, screen: string, width: number, scheme: string, lang: string, full = false) {
  await page.waitForTimeout(700);
  const file = `${OUT}/${screen}__${width}__${scheme}__${lang}.png`;
  await page.screenshot({ path: file, fullPage: full });
  const pr = await pageProblems(page);
  if (pr.rawKeys.length || pr.bad.length || pr.overflow > 1 || pr.wide.length || pr.clipped.length) {
    ev.events.push({ at: new Date().toISOString(), page: `${screen}@${width}/${scheme}/${lang}`, kind: 'layout', text: JSON.stringify(pr) });
  }
}

for (const lang of LANGS) for (const scheme of SCHEMES) for (const width of WIDTHS) {
  test(`design ${lang} ${scheme} ${width}`, async ({ browser, ev }) => {
    test.setTimeout(240_000);
    const seed = await seedDesigner();
    const state = `${RUN}/state/${seed.owner}.json`;
    const context = await browser.newContext({ ...(existsSync(state) ? { storageState: state } : {}), baseURL: BASE, viewport: { width, height: width === 390 ? 844 : 860 }, colorScheme: scheme,
      locale: lang === 'ko' ? 'ko-KR' : 'ja-JP', timezoneId: 'Asia/Seoul', reducedMotion: 'reduce' });
    await context.addInitScript(([s, l]) => { localStorage.setItem('webcheck:subject', s); localStorage.setItem('webcheck:name', s); localStorage.setItem('larmu.lang', l); }, [seed.owner, lang]);
    const page = await context.newPage();
    ev.watch(page, `${lang}-${scheme}-${width}`);
    const site = lang === 'ko' ? '' : `/${lang}`;
    // Public site.
    await page.goto(`${site}/`);
    await page.waitForLoadState('networkidle');
    await cap(page, ev, 'p01-landing', width, scheme, lang);
    await cap(page, ev, 'p01-landing-full', width, scheme, lang, true);
    await page.goto(`${site}/support/`);
    await cap(page, ev, 'p02-support', width, scheme, lang, true);
    await page.goto('/privacy/');
    await cap(page, ev, 'p03-privacy', width, scheme, lang);
    // Signed in (the harness's Google), or still signed in from the last capture.
    await page.goto('/schedules');
    await page.locator('.login-panel button, nav.sidenav, [aria-label="관리 메뉴"], #main h1').first().waitFor({ timeout: 15_000 });
    if (await page.locator('.login-panel button').count()) {
      await loginBudget();
      await page.locator('.login-panel button').first().click();
      await page.locator('#main h1').waitFor({ timeout: 20_000 });
      await page.waitForTimeout(1000);
      await context.storageState({ path: state });
      await page.goto('/schedules');
    }
    await page.locator('#main h1').waitFor();
    await page.waitForTimeout(1500);
    await cap(page, ev, 'a01-schedules', width, scheme, lang);
    await cap(page, ev, 'a01-schedules-full', width, scheme, lang, true);
    await page.goto(`/schedules?peek=${seed.alarms.wake}`);
    await page.waitForTimeout(1500);
    await cap(page, ev, 'a02-peek-edit', width, scheme, lang);
    await page.goto(`/schedules?peek=${seed.alarms.family}`);
    await page.waitForTimeout(1500);
    await cap(page, ev, 'a03-peek-group', width, scheme, lang);
    await page.goto('/schedules?peek=new');
    await page.waitForTimeout(1200);
    await cap(page, ev, 'a04-peek-new', width, scheme, lang);
    await page.goto('/schedules?view=calendar');
    await page.waitForTimeout(1500);
    await cap(page, ev, 'a05-calendar', width, scheme, lang, true);
    for (const tab of ['status', 'members', 'alarms']) {
      await page.goto(`/groups?g=${seed.groupId}${tab === 'status' ? '' : `&tab=${tab}`}`);
      await page.waitForTimeout(1500);
      await cap(page, ev, `a06-groups-${tab}`, width, scheme, lang, true);
    }
    await page.goto('/devices');
    await page.waitForTimeout(1500);
    await cap(page, ev, 'a07-devices', width, scheme, lang, true);
    const ringSwitch = page.locator('.wring-panel [role="switch"], .wring-panel input[type="checkbox"]').first();
    if (await ringSwitch.count()) {
      await ringSwitch.click();
      await page.waitForTimeout(900);
      if (await page.locator('[role=dialog], [role=alertdialog]').count()) {
        await cap(page, ev, 'a08-ring-setup', width, scheme, lang);
        await page.keyboard.press('Escape');
      }
    }
    await page.goto('/account');
    await page.waitForTimeout(1500);
    await cap(page, ev, 'a09-account', width, scheme, lang, true);
    const del = page.locator('.danger-zone button').first();
    if (await del.count()) {
      await del.click();
      await page.waitForTimeout(1500);
      await page.locator('.danger-zone').scrollIntoViewIfNeeded();
      await cap(page, ev, 'a10-delete-open', width, scheme, lang);
    }
    // Menus and the side nav at 390 (the drawer).
    if (width === 390) {
      await page.goto('/schedules');
      await page.waitForTimeout(1000);
      const menu = page.locator('header button').first();
      await menu.click();
      await page.waitForTimeout(800);
      await cap(page, ev, 'a11-nav-drawer', width, scheme, lang);
    }
    // Signed out: the sign-in page (empty states and sign-up: 91-empty.spec.ts).
    const empty = await browser.newContext({ baseURL: BASE, viewport: { width, height: width === 390 ? 844 : 860 }, colorScheme: scheme,
      locale: lang === 'ko' ? 'ko-KR' : 'ja-JP', timezoneId: 'Asia/Seoul', reducedMotion: 'reduce' });
    await empty.addInitScript((l) => { localStorage.setItem('larmu.lang', l); }, lang);
    const e = await empty.newPage();
    ev.watch(e, `signed-out-${lang}-${scheme}-${width}`);
    await e.goto(`/login?lang=${lang}`);
    await e.locator('.login-panel button').first().waitFor();
    await cap(e, ev, 'p04-login', width, scheme, lang);
    await empty.close();
    await context.close();
  });
}
