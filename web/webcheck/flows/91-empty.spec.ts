import { mkdirSync } from 'node:fs';
import type { Page } from '@playwright/test';
import { BASE, loginBudget, pageProblems, RUN, sid, test, type Evidence } from './support';

/* Design captures of a new account: the sign-up step and the empty schedules, groups and devices (1280 and 390, light/dark, ko/ja). */
const OUT = `${RUN}/design`;
mkdirSync(OUT, { recursive: true });
async function cap(page: Page, ev: Evidence, screen: string, width: number, scheme: string, lang: string) {
  await page.waitForTimeout(700);
  await page.screenshot({ path: `${OUT}/${screen}__${width}__${scheme}__${lang}.png` });
  const pr = await pageProblems(page);
  if (pr.rawKeys.filter((k) => k !== 'dev.invalid').length || pr.bad.length || pr.overflow > 1 || pr.wide.length || pr.clipped.length) {
    ev.events.push({ at: new Date().toISOString(), page: `${screen}@${width}/${scheme}/${lang}`, kind: 'layout', text: JSON.stringify(pr) });
  }
}

for (const lang of ['ko', 'ja'] as const) for (const scheme of ['light', 'dark'] as const) for (const width of [1280, 390]) {
  test(`empty ${lang} ${scheme} ${width}`, async ({ browser, ev }) => {
    const ctx = await browser.newContext({ baseURL: BASE, viewport: { width, height: width === 390 ? 844 : 860 }, colorScheme: scheme,
      locale: lang === 'ko' ? 'ko-KR' : 'ja-JP', timezoneId: 'Asia/Seoul', reducedMotion: 'reduce' });
    const who = sid(`new-${lang}-${scheme}-${width}`);
    await ctx.addInitScript(([s, l]) => { localStorage.setItem('webcheck:subject', s); localStorage.setItem('webcheck:name', 'Sora'); localStorage.setItem('larmu.lang', l); }, [who, lang]);
    const page = await ctx.newPage();
    ev.watch(page, `new-${lang}-${scheme}-${width}`);
    await page.goto(`/login?lang=${lang}`);
    await loginBudget(2);
    await page.locator('.login-panel button').first().click();
    const signup = page.locator('input.field');
    const inside = page.getByRole('button', { name: /로그아웃|ログアウト|메뉴 열기|メニューを開く/ });
    await signup.or(inside).first().waitFor({ timeout: 20_000 });
    await cap(page, ev, 'p05-signup', width, scheme, lang);
    await page.locator('.head-acts button').last().click();
    await inside.first().waitFor({ timeout: 20_000 });
    await page.waitForTimeout(1200);
    await cap(page, ev, 'e01-schedules-empty', width, scheme, lang);
    await page.goto('/groups');
    await inside.first().waitFor();
    await page.waitForTimeout(1200);
    await cap(page, ev, 'e02-groups-empty', width, scheme, lang);
    await page.goto('/devices');
    await inside.first().waitFor();
    await page.waitForTimeout(1200);
    await cap(page, ev, 'e03-devices-empty', width, scheme, lang);
    await ctx.close();
  });
}
