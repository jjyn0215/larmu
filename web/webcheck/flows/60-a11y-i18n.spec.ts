import { axe, pageProblems, person, sid, signIn, test } from './support';
import { seedDesigner } from './seed';

/* F60–F65: languages ko/en/ja (raw keys, overflow), dark, 200% zoom (640 CSS px), keyboard only, focus rings, axe on every page. */
const PAGES = ['/schedules', '/schedules?view=calendar', '/groups', '/devices', '/account'];

for (const lang of ['ko', 'en', 'ja'] as const) {
  test(`F60 언어 ${lang}: 모든 화면에 원문 키, undefined, 가로 넘침 없음, axe`, async ({ browser, ev }) => {
    const seed = await seedDesigner();
    const p = await person(browser, ev, seed.owner, '김하늘', { locale: lang === 'ko' ? 'ko-KR' : lang === 'ja' ? 'ja-JP' : 'en-US' });
    await p.context.addInitScript((l) => localStorage.setItem('larmu.lang', l), lang);
    await signIn(p, ev);
    for (const path of PAGES) {
      await p.page.goto(path);
      await p.page.locator('#main h1').waitFor();
      await p.page.waitForTimeout(1200);
      const problems = await pageProblems(p.page);
      const v = await axe(p.page, ev, `${lang}${path.replace(/[/?=]/g, '_')}`);
      ev.note(`${lang} ${path}: h1="${await p.page.locator('#main h1').innerText()}" problems=${JSON.stringify(problems)} axe=${v.map((x) => `${x.id}(${x.impact}:${x.nodes.length})`).join(',')}`);
    }
    await p.context.close();
  });
}

test('F61 200% 확대(1280 창 = CSS 640px): 넘침, 겹침', async ({ browser, ev }) => {
  const seed = await seedDesigner();
  const p = await person(browser, ev, seed.owner, '김하늘', { viewport: { width: 640, height: 430 } });
  await signIn(p, ev);
  for (const path of PAGES) {
    await p.page.goto(path);
    await p.page.locator('#main h1').waitFor();
    await p.page.waitForTimeout(1000);
    await ev.shot(p.page, `zoom200${path.replace(/[/?=]/g, '_')}`, { fullPage: true });
    ev.note(`zoom ${path}: ${JSON.stringify(await pageProblems(p.page))}`);
  }
  await p.page.goto('/schedules');
  await p.page.getByRole('button', { name: /아침 기상 사이드 피크로 열기/ }).first().click();
  await p.page.waitForTimeout(800);
  await ev.shot(p.page, 'zoom200-peek', { fullPage: true });
  ev.note(`zoom peek: ${JSON.stringify(await pageProblems(p.page))}`);
  await p.context.close();
});

test('F62 키보드만: 건너뛰기 링크, 탭 순서, 포커스 링, 피크 열고 Esc로 닫기, 포커스 복귀', async ({ browser, ev }) => {
  const seed = await seedDesigner();
  const p = await person(browser, ev, seed.owner, '김하늘');
  await signIn(p, ev);
  await p.page.goto('/schedules');
  await p.page.locator('#main h1').waitFor();
  await p.page.waitForTimeout(1000);
  const seen: string[] = [];
  const noRing: string[] = [];
  for (let i = 0; i < 28; i++) {
    await p.page.keyboard.press('Tab');
    const info = await p.page.evaluate(() => {
      const e = document.activeElement as HTMLElement | null;
      if (!e || e === document.body) return null;
      const cs = getComputedStyle(e);
      const ring = (cs.outlineStyle !== 'none' && parseFloat(cs.outlineWidth) > 0) || cs.boxShadow !== 'none';
      const name = (e.getAttribute('aria-label') ?? e.textContent ?? '').trim().replace(/\s+/g, ' ').slice(0, 40);
      return { tag: e.tagName.toLowerCase(), role: e.getAttribute('role'), name, ring, visible: e.getBoundingClientRect().width > 0 };
    });
    if (!info) continue;
    seen.push(`${info.tag}${info.role ? `[${info.role}]` : ''} ${info.name}`);
    if (!info.ring) noRing.push(`${info.tag} ${info.name}`);
    if (i === 0) await ev.shot(p.page, 'first-tab');
    if (i === 6) await ev.shot(p.page, 'tab-7');
  }
  ev.note(`tab order: ${seen.join(' → ')}`);
  ev.note(`focus without a visible ring: ${noRing.join(' | ') || 'none'}`);
  const open = p.page.getByRole('button', { name: /아침 기상 사이드 피크로 열기/ }).first();
  await open.focus();
  await p.page.keyboard.press('Enter');
  await p.page.waitForTimeout(800);
  ev.note(`focus inside peek after open: ${await p.page.evaluate(() => (document.activeElement?.closest('[role="region"], [role="dialog"]')?.getAttribute('aria-label')) ?? document.activeElement?.tagName)}`);
  await ev.shot(p.page, 'peek-by-keyboard');
  await p.page.keyboard.press('Escape');
  await p.page.waitForTimeout(600);
  ev.note(`focus after Esc: ${await p.page.evaluate(() => (document.activeElement?.getAttribute('aria-label') ?? document.activeElement?.textContent ?? '').trim().slice(0, 60))}`);
  await p.context.close();
});

test('F63 다크(시스템), 고정 라이트/다크 전환, 다른 탭이 따라오는지', async ({ browser, ev }) => {
  const seed = await seedDesigner();
  const p = await person(browser, ev, seed.owner, '김하늘', { colorScheme: 'dark' });
  await signIn(p, ev);
  await p.page.goto('/account');
  await p.page.waitForTimeout(1000);
  await ev.shot(p.page, 'dark-system', { fullPage: true });
  const other = await p.context.newPage();
  await other.goto('/schedules');
  await p.page.getByRole('radio', { name: '밝게' }).or(p.page.getByRole('button', { name: '밝게' })).first().click();
  await p.page.waitForTimeout(800);
  ev.note(`after light: this=${await p.page.evaluate(() => document.documentElement.dataset.scheme)} other=${await other.evaluate(() => document.documentElement.dataset.scheme)}`);
  await ev.shot(other, 'other-tab-light');
  await p.page.getByRole('radio', { name: '시스템' }).or(p.page.getByRole('button', { name: /시스템/ })).first().click().catch(() => {});
  await p.context.close();
});
