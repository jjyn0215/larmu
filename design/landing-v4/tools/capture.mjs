// Landing captures for design/landing-v4 (before and after): every combination of width (1440, 1024, 390), scheme (light,
// dark) and language (ko, ja), one shot per scroll position (the hero, each chapter, download, questions, the footer), then a
// contact sheet per combination and one overview. Needs a static server over a built `web/dist` (python3 -m http.server is
// enough: `/ja/` serves ja/index.html) and Chrome; Playwright comes from web/'s install.
//
//   node design/landing-v4/tools/capture.mjs --base http://127.0.0.1:8767 --out ~/device-runs/landing-v4/after
//
// Options: --widths 1440,390 --schemes light --langs ko (subsets), --wait 1400 (ms after each scroll).
import { createRequire } from 'node:module';
import { mkdirSync } from 'node:fs';
import { join } from 'node:path';

const require = createRequire(new URL('../../../web/node_modules/@playwright/test/package.json', import.meta.url));
const { chromium } = require('@playwright/test');

const arg = (name, fallback) => {
  const i = process.argv.indexOf(`--${name}`);
  return i > 0 ? process.argv[i + 1] : fallback;
};
const BASE = arg('base', 'http://127.0.0.1:8767');
const OUT = arg('out', join(process.env.HOME, 'device-runs/landing-v4/after'));
const WIDTHS = arg('widths', '1440,1024,390').split(',').map(Number);
const SCHEMES = arg('schemes', 'light,dark').split(',');
const LANGS = arg('langs', 'ko,ja').split(',');
const WAIT = Number(arg('wait', '1400'));
const HEIGHT = { 1440: 900, 1024: 768, 390: 844 };

/** Scroll positions: a selector whose top goes to the top of the window (the footer: the bottom of the page). */
const STOPS = [
  ['01-hero', '#top'], ['02-same', '#features'], ['03-choose', '#choose-title'], ['04-own', '#own-title'], ['05-offline', '#offline-title'],
  ['06-web', '#web-title'], ['07-steps', '#start'], ['08-scenes', '#scenes-title'], ['09-download', '#download'], ['10-faq', '#faq'], ['11-footer', 'END'],
];

mkdirSync(OUT, { recursive: true });
const browser = await chromium.launch({ channel: 'chrome', headless: true });
const shots = [];
for (const lang of LANGS) for (const scheme of SCHEMES) for (const width of WIDTHS) {
  const ctx = await browser.newContext({ viewport: { width, height: HEIGHT[width] ?? 900 }, colorScheme: scheme, locale: lang === 'ja' ? 'ja-JP' : 'ko-KR', deviceScaleFactor: 1 });
  const page = await ctx.newPage();
  const errors = [];
  page.on('pageerror', (e) => errors.push(e.message));
  await page.goto(`${BASE}${lang === 'ko' ? '/' : `/${lang}/`}`, { waitUntil: 'load' });
  await page.waitForTimeout(800);
  // Start the 3D stage (it waits for idle or the first scroll) and let it draw.
  await page.mouse.wheel(0, 2);
  await page.waitForFunction(() => document.documentElement.classList.contains('gl-ready') || document.documentElement.classList.contains('static'), null, { timeout: 30_000 }).catch(() => {});
  for (const [name, sel] of STOPS) {
    await page.evaluate((s) => {
      const y = s === 'END' ? document.documentElement.scrollHeight : (() => {
        const el = document.querySelector(s);
        const section = el?.closest('section, footer') ?? el;
        return section ? section.getBoundingClientRect().top + window.scrollY : 0;
      })();
      window.scrollTo({ top: y, behavior: 'instant' });
    }, sel);
    await page.waitForTimeout(WAIT);
    const file = join(OUT, `${lang}-${scheme}-${width}-${name}.png`);
    await page.screenshot({ path: file });
    shots.push({ lang, scheme, width, name, file });
  }
  if (errors.length) console.log(lang, scheme, width, 'page errors:', errors);
  await ctx.close();
}
await browser.close();
console.log(`${shots.length} shots in ${OUT}`);
