// Records the main B2 live flows with Playwright (webm per flow), keeps step frames, and measures frame intervals with a
// requestAnimationFrame logger in the page (headless Chrome in the LXC, while recording; read the numbers as a lower bound).
// Usage: node design/web-v4/tools/record-b2-live.mjs [--base http://127.0.0.1:8765] [--out ~/device-runs/web-v4/b2-live] [--only a,b]
import { createRequire } from 'node:module';
import { mkdirSync, renameSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { homedir } from 'node:os';

const arg = (k, d) => { const i = process.argv.indexOf('--' + k); return i > 0 ? process.argv[i + 1] : d; };
const require = createRequire(import.meta.url);
const { chromium } = require(arg('playwright', '/home/devuser/projects/alarm/web/node_modules/.pnpm/playwright@1.64.1/node_modules/playwright'));
const BASE = arg('base', 'http://127.0.0.1:8765') + '/design/web-v4/b2/';
const OUT = arg('out', join(homedir(), 'device-runs/web-v4/b2-live'));
const ONLY = arg('only', '').split(',').filter(Boolean);
mkdirSync(join(OUT, 'frames'), { recursive: true });

const FRAME_LOGGER = () => { window.__f = []; const tick = (t) => { window.__f.push(t); requestAnimationFrame(tick); }; requestAnimationFrame(tick); };
const wait = (p, ms) => p.waitForTimeout(ms);

const FLOWS = {
  '01-schedules': { w: 1440, h: 900, run: async (p, shot) => {
    await p.goto(BASE + '#/list'); await wait(p, 600); await shot('list');
    await p.click('[data-act="toggle"][data-id="5"]'); await wait(p, 500);
    await p.click('.mh .seg a[href="#/week"]'); await wait(p, 700); await shot('week');
    await p.click('.mh .seg a[href="#/list"]'); await wait(p, 500);
    await p.click('.row a[href="#/edit/2"]'); await wait(p, 600); await shot('inspector');
    await p.focus('#f-time-h'); await p.keyboard.press('ArrowUp'); await wait(p, 200); await p.keyboard.press('ArrowUp'); await wait(p, 300);
    await p.click('[data-act="day"][data-v="6"]'); await wait(p, 300);
    await p.click('#f-zone'); await wait(p, 300); await p.keyboard.type('뉴욕'); await wait(p, 300); await shot('zone-search'); await p.keyboard.press('Enter'); await wait(p, 400);
    await p.click('#f-sound'); await wait(p, 400); await p.click('[data-ui-play="1"]'); await wait(p, 600); await shot('sound-preview'); await p.keyboard.press('ArrowDown'); await wait(p, 200); await p.keyboard.press('Escape'); await wait(p, 400);
    await p.focus('#f-snooze'); for (let i = 0; i < 5; i++) { await p.keyboard.press('ArrowRight'); await wait(p, 80); }
    await p.click('[data-act="save"]'); await wait(p, 900); await shot('saved');
    await p.click('.row a[href="#/edit/4"]'); await wait(p, 600); await p.click('[data-act="del"]'); await wait(p, 900); await shot('deleted-toast');
    await p.click('#toast [data-act="undo"]'); await wait(p, 900); await shot('undo');
  } },
  '02-week-create-discard': { w: 1440, h: 900, run: async (p, shot) => {
    await p.goto(BASE + '#/week'); await wait(p, 700);
    await p.mouse.move(820, 520); await wait(p, 300); await shot('ghost');
    await p.mouse.click(820, 520); await wait(p, 700); await shot('new-from-grid');
    await p.fill('#f-name', '물 마시기'); await p.keyboard.press('Control+Enter'); await wait(p, 900); await shot('created');
    await p.click('.flag >> nth=3'); await wait(p, 600); await p.click('[data-act="day"][data-v="7"]'); await wait(p, 200); await p.keyboard.press('Escape'); await wait(p, 600); await shot('discard-confirm');
    await p.click('#m-yes'); await wait(p, 700); await shot('discarded');
  } },
  '03-groups': { w: 1440, h: 900, run: async (p, shot) => {
    await p.goto(BASE + '#/groups'); await wait(p, 600); await shot('list');
    await p.click('a[href="#/groups/g1"]'); await wait(p, 700); await shot('detail');
    await p.click('#gt-invites'); await wait(p, 500); await p.click('#g-invite'); await wait(p, 700); await shot('invite-created');
    await p.click('#g-copy'); await wait(p, 400); await p.click('[data-act="revoke"] >> nth=0'); await wait(p, 800); await shot('revoked');
    await p.click('#gt-members'); await wait(p, 500);
    await p.click('#role-u3'); await wait(p, 400); await shot('role-dropdown'); await p.keyboard.press('ArrowUp'); await p.keyboard.press('Enter'); await wait(p, 600);
    await p.click('#mm-u2'); await wait(p, 400); await shot('member-menu'); await p.keyboard.press('Enter'); await wait(p, 600); await shot('transfer-confirm'); await p.click('#m-yes'); await wait(p, 800); await shot('transferred');
    await p.click('#g-leave'); await wait(p, 500); await shot('leave-as-admin'); await p.click('#m-yes'); await wait(p, 900); await shot('left');
    await p.click('a[href="#/groups/g3"]'); await wait(p, 600); await p.click('#g-leave'); await wait(p, 500); await shot('close-and-leave'); await p.keyboard.press('Escape'); await wait(p, 400);
    await p.click('.nav a[href="#/groups"]'); await wait(p, 500); await p.click('a[href="#/groups/g5"]'); await wait(p, 600); await p.click('#g-leave'); await wait(p, 500); await shot('delete-alone'); await p.click('#m-yes'); await wait(p, 900);
    await p.click('a[href="#/groups/g4"]'); await wait(p, 600); await shot('closed-group');
  } },
  '04-devices': { w: 1440, h: 900, run: async (p, shot) => {
    await p.goto(BASE + '#/devices'); await wait(p, 600); await shot('devices');
    await p.click('#ring-sw'); await wait(p, 600); await p.click('#ring-sw'); await wait(p, 600); await shot('setup-1');
    await p.click('#m-yes'); await wait(p, 500); await p.click('#rs-allow'); await wait(p, 400); await shot('setup-2');
    await p.click('#m-yes'); await wait(p, 500); await p.click('#rs-test'); await wait(p, 600); await shot('setup-3'); await p.click('#m-yes'); await wait(p, 800);
    await p.click('#so-d4'); await wait(p, 500); await shot('signout-confirm'); await p.click('#m-yes'); await wait(p, 900); await shot('signed-out');
  } },
  '05-account': { w: 1440, h: 900, run: async (p, shot) => {
    await p.goto(BASE + '#/account'); await wait(p, 600); await shot('account');
    for (const v of ['en', 'ja', 'ko']) { await p.click('#s-lang'); await wait(p, 300); await p.click(`#pop-root [data-v="${v}"]`); await wait(p, 600); await shot('lang-' + v); }
    await p.click('#s-theme-dark'); await wait(p, 900); await shot('dark'); await p.click('#s-theme-light'); await wait(p, 900); await p.click('#s-theme-system'); await wait(p, 600);
    await p.click('#s-fmt-1'); await wait(p, 600); await shot('h12'); await p.click('#s-fmt-0'); await wait(p, 400);
    await p.click('#exp'); await wait(p, 400); await shot('exporting'); await wait(p, 1300);
    await p.click('#del-acc'); await wait(p, 500); await shot('delete-1'); await p.click('#m-yes'); await wait(p, 500); await p.keyboard.type('삭제'); await wait(p, 300); await shot('delete-2'); await p.click('#m-yes'); await wait(p, 1000); await shot('signed-out');
  } },
  '06-login': { w: 1440, h: 900, run: async (p, shot) => {
    await p.goto(BASE + '#/list'); await wait(p, 500); await p.evaluate(() => { location.hash = '#/login'; Proto.S.authed = false; Proto.render(); }); await wait(p, 700); await shot('login');
    await p.click('#g-btn'); await wait(p, 500); await shot('chooser'); await p.click('#ch-acc'); await wait(p, 600); await shot('signing'); await wait(p, 1500); await shot('in');
    await p.evaluate(() => { Proto.S.authed = false; location.hash = '#/login'; Proto.render(); }); await wait(p, 600);
    await p.click('#qr-scan'); await wait(p, 600); await shot('qr-scanned'); await p.click('#qr-approve'); await wait(p, 600); await shot('qr-approved'); await wait(p, 1500);
    await p.evaluate(() => { Proto.S.authed = false; location.hash = '#/login'; Proto.render(); }); await wait(p, 600); await p.click('[data-act="qr-expire"]'); await wait(p, 900); await shot('qr-renewed');
  } },
  '07-ringing': { w: 1440, h: 900, run: async (p, shot) => {
    await p.goto(BASE + '#/list'); await wait(p, 500); await p.click('#sim-btn'); await wait(p, 400); await p.click('#sim-ring'); await wait(p, 2500); await shot('ringing');
    await p.click('[data-act="snooze-inc"]', { force: true }); await wait(p, 200); await p.click('[data-act="snooze-inc"]', { force: true }); await wait(p, 300); await shot('snooze-7');
    await p.click('#ring-stop', { force: true }); await wait(p, 1500); await shot('hold'); await wait(p, 4200); await shot('next-alarm');
    await p.click('#ring-stop', { force: true }); await wait(p, 1200); await shot('done');
  } },
  '08-palette-bands-states': { w: 1440, h: 900, run: async (p, shot) => {
    await p.goto(BASE + '#/list'); await wait(p, 500);
    await p.keyboard.press('Control+k'); await wait(p, 400); await p.keyboard.type('스터디'); await wait(p, 300); await shot('palette'); await p.keyboard.press('Enter'); await wait(p, 700);
    await p.keyboard.press('Escape'); await wait(p, 500); await p.keyboard.press('Shift+?'); await wait(p, 500); await shot('help'); await p.keyboard.press('Escape'); await wait(p, 400);
    await p.click('#sim-btn'); await wait(p, 400); await p.click('#sim-missed'); await wait(p, 600); await p.click('#sim-offline'); await wait(p, 600); await shot('bands');
    await p.click('#sim-offline'); await wait(p, 600);
    for (const s of ['empty', 'error', 'loading']) { await p.click('#sim-st-' + s); await wait(p, 700); await shot('state-' + s); }
    await p.click('#sim-st-normal'); await wait(p, 500); await p.click('#sim-fast'); await wait(p, 5000); await shot('time-x60');
  } },
  '09-mobile': { w: 390, h: 844, run: async (p, shot) => {
    await p.goto(BASE + '#/list'); await wait(p, 600); await shot('list');
    await p.click('.row a[href="#/edit/3"]'); await wait(p, 700); await shot('editor');
    await p.click('#f-group'); await wait(p, 600); await shot('group-sheet'); await p.click('#pop-root [data-v="g3"]'); await wait(p, 600);
    await p.click('#f-sound'); await wait(p, 600); await shot('sound-sheet'); await p.click('#pop-root [data-ui-done]'); await wait(p, 600);
    await p.click('[data-act="save"]'); await wait(p, 900); await shot('saved');
    await p.click('.tabbar a[href="#/groups"]'); await wait(p, 600); await shot('groups');
  } },
  '10-reduced-motion': { w: 1440, h: 900, reduced: true, run: async (p, shot, rec) => {
    await p.goto(BASE + '#/list'); await wait(p, 500);
    rec.durations = await p.evaluate(() => { const g = (sel, prop) => { const e = document.querySelector(sel); return e ? getComputedStyle(e)[prop] : null; }; return { switchKnob: g('.switch i', 'transitionDuration'), view: g('[data-anim="view"]', 'transitionDuration'), skel: getComputedStyle(document.documentElement).getPropertyValue('--dur-shimmer').trim(), move: getComputedStyle(document.documentElement).getPropertyValue('--move').trim() }; });
    await p.click('[data-act="toggle"][data-id="5"]'); await wait(p, 300); await p.click('.row a[href="#/edit/2"]'); await wait(p, 400); await shot('editor');
    await p.click('#f-group'); await wait(p, 300); await shot('dropdown'); await p.keyboard.press('Escape');
    await p.click('[data-act="close"] >> nth=-1'); await wait(p, 400);
    await p.click('#sim-btn'); await wait(p, 200); await p.click('#sim-ring'); await wait(p, 1500); await shot('ringing-still');
  } },
};

const browser = await chromium.launch({ executablePath: '/usr/bin/google-chrome', args: ['--autoplay-policy=no-user-gesture-required'] });
const summary = [];
try {
  for (const [name, f] of Object.entries(FLOWS)) {
    if (ONLY.length && !ONLY.some((o) => name.startsWith(o))) continue;
    const ctx = await browser.newContext({ viewport: { width: f.w, height: f.h }, deviceScaleFactor: 1, reducedMotion: f.reduced ? 'reduce' : 'no-preference', recordVideo: { dir: join(OUT, 'tmp'), size: { width: f.w, height: f.h } } });
    await ctx.addInitScript(FRAME_LOGGER);
    const page = await ctx.newPage(); const errors = [];
    page.on('pageerror', (e) => errors.push(String(e))); page.on('console', (m) => { if (m.type() === 'error') errors.push(m.text()); });
    let n = 0; const shot = (label) => page.screenshot({ path: join(OUT, 'frames', `${name}__${String(++n).padStart(2, '0')}-${label}.png`) });
    const rec = {}; let failed = null;
    try { await f.run(page, shot, rec); } catch (e) { failed = String(e).split('\n')[0]; }
    const frames = await page.evaluate(() => window.__f || []).catch(() => []);
    const d = frames.slice(1).map((t, i) => t - frames[i]).filter((x) => x > 0).sort((a, b) => a - b);
    const q = (p) => (d.length ? d[Math.min(d.length - 1, Math.floor(p * d.length))] : 0);
    const stats = { frames: d.length, p50: +q(0.5).toFixed(1), p95: +q(0.95).toFixed(1), p99: +q(0.99).toFixed(1), max: +(d[d.length - 1] || 0).toFixed(1), over34: d.filter((x) => x > 34).length, over50: d.filter((x) => x > 50).length };
    const video = page.video(); await ctx.close();
    const vpath = join(OUT, `${name}.webm`); try { renameSync(await video.path(), vpath); } catch (e) { /* no video */ }
    summary.push({ flow: name, viewport: `${f.w}x${f.h}`, reducedMotion: !!f.reduced, steps: n, failed, errors: errors.slice(0, 5), ...stats, ...rec });
    console.log(name, failed ? 'FAILED ' + failed : 'ok', JSON.stringify(stats), errors.length ? errors.slice(0, 2) : '');
  }
} finally { await browser.close(); }
writeFileSync(join(OUT, 'summary.json'), JSON.stringify(summary, null, 2));
const md = ['| 흐름 | 화면 | 단계 캡처 | 프레임 | 중앙값 ms | 95% ms | 99% ms | 최대 ms | 34ms 초과 | 50ms 초과 | 결과 |', '| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |',
  ...summary.map((s) => `| ${s.flow} | ${s.viewport}${s.reducedMotion ? ' 모션 줄이기' : ''} | ${s.steps} | ${s.frames} | ${s.p50} | ${s.p95} | ${s.p99} | ${s.max} | ${s.over34} | ${s.over50} | ${s.failed ? '실패: ' + s.failed : s.errors.length ? '오류 ' + s.errors.length : '통과'} |`)];
writeFileSync(join(OUT, 'summary.md'), md.join('\n') + '\n');
console.log(md.join('\n'));
