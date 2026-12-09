// Short recordings and stills of each text effect (design/landing-text-fx) against a dev server: ~/device-runs/landing-text-fx.
import { createRequire } from 'node:module';
import { renameSync, mkdirSync } from 'node:fs';
const require = createRequire(new URL('../../web/node_modules/@playwright/test/package.json', import.meta.url));
const { chromium } = require('@playwright/test');
const BASE = process.argv[2] ?? 'http://127.0.0.1:5299';
const OUT = process.env.HOME + '/device-runs/landing-text-fx';
mkdirSync(OUT + '/video', { recursive: true });
const b = await chromium.launch({ channel: 'chrome', headless: true });
async function record(name, path, { w = 1440, h = 900, scheme = 'light', run }) {
  const size = w > 800 ? { width: 960, height: Math.round(h * 960 / w) } : { width: w, height: h };
  const ctx = await b.newContext({ viewport: { width: w, height: h }, colorScheme: scheme, recordVideo: { dir: OUT + '/video', size } });
  const p = await ctx.newPage();
  await p.goto(BASE + path, { waitUntil: 'domcontentloaded' });
  await run(p);
  const v = p.video(); await ctx.close();
  renameSync(await v.path(), `${OUT}/video/${name}.webm`);
  console.log('video', name);
}
async function stills(name, path, { w = 1440, h = 900, scheme = 'light', at = ['#top'] }) {
  const ctx = await b.newContext({ viewport: { width: w, height: h }, colorScheme: scheme, reducedMotion: 'reduce' });
  const p = await ctx.newPage();
  await p.goto(BASE + path, { waitUntil: 'load' });
  await p.waitForTimeout(900);
  for (const sel of at) {
    await p.evaluate((s) => { const el = document.querySelector(s); window.scrollTo({ top: el ? el.closest('section,footer').getBoundingClientRect().top + scrollY : 0, behavior: 'instant' }); }, sel);
    await p.waitForTimeout(400);
    await p.screenshot({ path: `${OUT}/${name}-${sel.replace(/[#.]/g, '')}.png` });
  }
  await ctx.close();
  console.log('stills', name);
}
const wait = (ms) => (p) => p.waitForTimeout(ms);
const scroll = (total, steps, then = 600) => async (p) => { await p.waitForTimeout(900); for (let i = 0; i < steps; i++) { await p.mouse.wheel(0, total / steps); await p.waitForTimeout(90); } await p.waitForTimeout(then); };
await record('01-lines-ko-1440', '/?mock=out&fx=lines', { run: wait(2600) });
await record('01-lines-ja-390', '/ja/?mock=out&fx=lines', { w: 390, h: 844, run: wait(2600) });
await record('02-roll-ko-1440', '/?mock=out&fx=roll', { run: wait(3200) });
await record('02-lines-roll-ko-1440', '/?mock=out&fx=lines,roll', { run: wait(4200) });
await record('03-fill-ko-1440', '/?mock=out&fx=fill', { run: scroll(1300, 26) });
await record('03-fill-ja-390', '/ja/?mock=out&fx=fill', { w: 390, h: 844, run: scroll(1500, 26) });
await record('00-all-ko-1440-dark', '/?mock=out&fx=all', { scheme: 'dark', run: wait(4200) });
const SECTIONS = ['#top', '#features', '#choose-title', '#start', '#download', '#faq'];
await stills('04-ink-off-ko-1440', '/?mock=out&fx=', { at: SECTIONS });
await stills('04-ink-on-ko-1440', '/?mock=out&fx=ink', { at: SECTIONS });
for (const [lang, path] of [['ko', '/'], ['en', '/en/'], ['ja', '/ja/']]) for (const scheme of ['light', 'dark']) {
  await stills(`05-grad-${lang}-${scheme}-1440`, `${path}?mock=out&fx=grad`, { scheme });
  await stills(`05-grad-${lang}-${scheme}-390`, `${path}?mock=out&fx=grad`, { scheme, w: 390, h: 844 });
}
await stills('06-glow-off-ko-dark-1440', '/?mock=out&fx=', { scheme: 'dark', at: ['#top', '#features', '#download'] });
await stills('06-glow-on-ko-dark-1440', '/?mock=out&fx=glow', { scheme: 'dark', at: ['#top', '#features', '#download'] });
await b.close();
