import { mkdirSync, writeFileSync } from 'node:fs';
import type { CDPSession, Page } from '@playwright/test';
import { seedDesigner } from './seed';
import { BASE, loginBudget, RUN, test, type Evidence } from './support';
import { existsSync } from 'node:fs';

/*
 * Motion (no human eye): for each transition, the browser's own frames (CDP screencast) saved as a strip, the animations
 * that ran (document.getAnimations at +60 ms: property, duration, easing), and the frame gaps measured by
 * requestAnimationFrame (a gap > 50 ms is a dropped stretch). Once with motion allowed, once with “reduce”.
 */
const OUT = `${RUN}/motion`;

async function record(page: Page, cdp: CDPSession, ev: Evidence, name: string, act: () => Promise<void>, ms = 900) {
  const dir = `${OUT}/${name}`; mkdirSync(dir, { recursive: true });
  const frames: { t: number; data: string }[] = [];
  const onFrame = (f: { data: string; metadata: { timestamp?: number }; sessionId: number }) => {
    frames.push({ t: f.metadata.timestamp ?? Date.now() / 1000, data: f.data });
    void cdp.send('Page.screencastFrameAck', { sessionId: f.sessionId }).catch(() => {});
  };
  cdp.on('Page.screencastFrame', onFrame);
  await cdp.send('Page.startScreencast', { format: 'jpeg', quality: 60, everyNthFrame: 1 });
  await page.evaluate(() => {
    const w = window as unknown as { __gaps: number[]; __raf: boolean };
    w.__gaps = []; w.__raf = true;
    let last = performance.now();
    const tick = (now: number) => { w.__gaps.push(now - last); last = now; if (w.__raf) requestAnimationFrame(tick); };
    requestAnimationFrame(tick);
  });
  await act();
  await page.waitForTimeout(60);
  const anims = await page.evaluate(() => document.getAnimations().map((a) => {
    const e = a.effect as KeyframeEffect | null;
    const timing = e?.getComputedTiming();
    const target = e?.target as Element | null;
    return { type: a.constructor.name, name: (a as CSSAnimation).animationName ?? (a as CSSTransition).transitionProperty ?? '', duration: timing?.duration, easing: e?.getTiming().easing,
      target: target ? `${target.tagName.toLowerCase()}.${[...target.classList].join('.')}` : '' };
  }));
  await page.waitForTimeout(ms);
  const gaps = await page.evaluate(() => { const w = window as unknown as { __gaps: number[]; __raf: boolean }; w.__raf = false; return w.__gaps; });
  await cdp.send('Page.stopScreencast');
  cdp.off('Page.screencastFrame', onFrame);
  frames.forEach((f, i) => writeFileSync(`${dir}/${String(i).padStart(3, '0')}.jpg`, Buffer.from(f.data, 'base64')));
  const long = gaps.filter((g) => g > 50);
  const summary = { name, frames: frames.length, animations: anims, rafFrames: gaps.length, maxGapMs: Math.round(Math.max(0, ...gaps)), gapsOver50: long.length, gapsOver50List: long.map(Math.round) };
  writeFileSync(`${dir}/summary.json`, JSON.stringify(summary, null, 1));
  ev.note(`${name}: anims=${anims.map((a) => `${a.type}:${a.name}@${a.target} ${a.duration}ms ${a.easing}`).join(' ; ') || 'none'} frames=${frames.length} maxGap=${summary.maxGapMs}ms >50ms=${long.length}`);
  return summary;
}

for (const motion of ['no-preference', 'reduce'] as const) for (const width of [1280, 390]) {
  test(`motion ${motion} ${width}`, async ({ browser, ev }) => {
    test.setTimeout(180_000);
    const seed = await seedDesigner();
    const state = `${RUN}/state/${seed.owner}.json`;
    const context = await browser.newContext({ ...(existsSync(state) ? { storageState: state } : {}), baseURL: BASE, viewport: { width, height: width === 390 ? 844 : 860 }, reducedMotion: motion, locale: 'ko-KR', timezoneId: 'Asia/Seoul',
      recordVideo: { dir: `${OUT}/video-${motion}-${width}`, size: { width, height: width === 390 ? 844 : 860 } } });
    await context.addInitScript(([s]) => { localStorage.setItem('webcheck:subject', s); localStorage.setItem('larmu.lang', 'ko'); }, [seed.owner]);
    const page = await context.newPage();
    ev.watch(page, `motion-${motion}-${width}`);
    const cdp = await context.newCDPSession(page);
    const tag = `${motion}-${width}`;
    await page.goto('/schedules');
    await page.locator('.login-panel button, #main h1').first().waitFor({ timeout: 15_000 });
    if (await page.locator('.login-panel button').count()) {
      await loginBudget();
      await page.locator('.login-panel button').first().click();
      await page.locator('#main h1').waitFor({ timeout: 20_000 });
      await page.waitForTimeout(1000);
      await context.storageState({ path: state });
      await page.goto('/schedules');
    }
    await page.waitForTimeout(1500);
    if (width === 390) {
      await record(page, cdp, ev, `${tag}-nav-drawer-open`, () => page.locator('header button').first().click());
      await record(page, cdp, ev, `${tag}-nav-to-groups`, () => page.getByRole('link', { name: '그룹' }).first().click());
    } else {
      await record(page, cdp, ev, `${tag}-nav-to-groups`, () => page.getByRole('link', { name: '그룹' }).first().click());
    }
    await page.goto('/schedules');
    await page.waitForTimeout(1200);
    const rowOpen = width === 390 ? page.locator('.si-open').first() : page.getByRole('button', { name: /아침 기상 사이드 피크로 열기/ }).first();
    await record(page, cdp, ev, `${tag}-peek-open`, () => rowOpen.click());
    await record(page, cdp, ev, `${tag}-peek-close`, () => page.keyboard.press('Escape'));
    // A toast: switch an alarm off and on again.
    const sw = page.getByRole('switch', { name: /비타민 먹기/ }).first();
    if (await sw.count()) {
      await record(page, cdp, ev, `${tag}-toast`, () => sw.click(), 1500);
      await page.waitForTimeout(800);
      await sw.click();
      await page.waitForTimeout(1500);
    }
    await page.goto(`/groups?g=${seed.groupId}&tab=members`);
    await page.waitForTimeout(1500);
    const roleBtn = page.getByRole('button', { name: /역할: .* 바꾸기/ }).first();
    if (await roleBtn.count()) {
      await record(page, cdp, ev, `${tag}-menu-open`, () => roleBtn.click());
      await record(page, cdp, ev, `${tag}-menu-close`, () => page.keyboard.press('Escape'));
    }
    await page.goto('/devices');
    await page.waitForTimeout(1500);
    const ringSwitch = page.getByRole('switch', { name: '이 브라우저에서 울리기' });
    if (await ringSwitch.count()) {
      await record(page, cdp, ev, `${tag}-dialog-open`, () => ringSwitch.click());
      await record(page, cdp, ev, `${tag}-dialog-close`, () => page.keyboard.press('Escape'));
    }
    await page.goto('/account');
    await page.waitForTimeout(1200);
    await record(page, cdp, ev, `${tag}-delete-expand`, () => page.locator('.danger-zone button').first().click(), 1500);
    await context.close();
  });
}
