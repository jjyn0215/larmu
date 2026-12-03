import { mkdirSync } from 'node:fs';
import { personal, rule } from './seed';
import { BASE, loginBudget, Phone, RUN, sid, test } from './support';

/* Design captures of the web ringing screen (it needs a real ring): ko/ja × light/dark at 1280 and 390, all on one alarm minute. */
const OUT = `${RUN}/design`;
const COMBOS = [['ko', 'light', 1280], ['ko', 'dark', 390], ['ja', 'light', 390], ['ja', 'dark', 1280], ['ko', 'dark', 1280], ['ja', 'light', 1280]] as const;

test('ring screen captures', async ({ browser, ev }) => {
  test.setTimeout(10 * 60_000);
  mkdirSync(OUT, { recursive: true });
  const pages = [];
  const phones: { phone: Phone; lang: string }[] = [];
  for (const [lang, scheme, width] of COMBOS) {
    const who = sid(`ringd-${lang}-${scheme}-${width}`);
    phones.push({ phone: await Phone.enrolled(who, 'Sora'), lang });
    const ctx = await browser.newContext({ baseURL: BASE, viewport: { width, height: width === 390 ? 844 : 860 }, colorScheme: scheme,
      locale: lang === 'ko' ? 'ko-KR' : 'ja-JP', timezoneId: 'Asia/Seoul', reducedMotion: 'reduce' });
    await ctx.grantPermissions(['notifications'], { origin: BASE });
    await ctx.addInitScript(([s, l]) => { localStorage.setItem('webcheck:subject', s); localStorage.setItem('webcheck:name', 'Sora'); localStorage.setItem('larmu.lang', l); }, [who, lang]);
    const page = await ctx.newPage();
    ev.watch(page, who);
    await page.goto(`/login?lang=${lang}`);
    await loginBudget();
    await page.locator('.login-panel button').first().click();
    const signup = page.locator('input.field');
    const inside = page.getByRole('button', { name: /로그아웃|ログアウト|메뉴 열기|メニューを開く/ });
    await signup.or(inside).first().waitFor({ timeout: 20_000 });
    if (await signup.count()) { await page.locator('.head-acts button').last().click(); }
    await inside.first().waitFor({ timeout: 20_000 });
    await page.goto('/devices');
    await page.locator('.wring-panel [role="switch"]').first().click();
    for (let step = 0; step < 6; step++) {
      await page.waitForTimeout(600);
      const dlg = page.locator('[role=dialog], [role=alertdialog]').first();
      if (!(await dlg.count())) break;
      await dlg.locator('button').last().click();
      if (step === 2) await page.waitForTimeout(1500);
    }
    await page.goto('/schedules');
    await page.locator('#main h1').click();
    pages.push({ page, name: `${lang}-${scheme}-${width}`, lang, scheme, width });
  }
  // Every tab is ready: one alarm per person, all on the same minute (at least 70 s ahead).
  const target = Math.ceil((Date.now() + 70_000) / 60_000) * 60_000;
  const d = new Date(target + 9 * 3_600_000);
  const time = `${String(d.getUTCHours()).padStart(2, '0')}:${String(d.getUTCMinutes()).padStart(2, '0')}`;
  for (const { phone, lang } of phones) await personal(phone, lang === 'ko' ? '출근 준비' : '出勤準備', rule(time, 0, { startDate: d.toISOString().slice(0, 10) }));
  ev.note(`alarm at ${time}`);
  await pages[0]!.page.waitForTimeout(Math.max(0, target - Date.now()) + 6_000);
  for (const p of pages) await p.page.screenshot({ path: `${OUT}/a12-ringing__${p.width}__${p.scheme}__${p.lang}.png` });
  ev.note(`captured ${pages.length}`);
});
