// Renders the stills from the 3D scene itself (so the first paint and the no-3D view match the WebGL frames), then writes
// src/posters/*.webp and posters.css. Needs `pnpm build && pnpm preview` running and Chrome with SwiftShader.
// Playwright comes from the repo's web/ install (this prototype does not depend on it).
import { createRequire } from 'node:module';
import { writeFileSync } from 'node:fs';
const require = createRequire(new URL('../../../../../web/node_modules/.pnpm/playwright-core@1.64.1/node_modules/x.js', import.meta.url));
const { chromium } = require('playwright-core');
const BASE = process.env.BASE || 'http://127.0.0.1:4318/';
const OUT = new URL('../src/posters/', import.meta.url);
const jobs = [
  { name: 'hero-wide', q: 'hero', w: 1440, h: 900 },
  { name: 'hero-narrow', q: 'hero', w: 390, h: 844 },
  { name: 'ch1', q: 'ch1', w: 1440, h: 900 },
  { name: 'ch2', q: 'ch2', w: 1440, h: 900 },
  { name: 'ch3', q: 'ch3', w: 1440, h: 900 },
  { name: 'ch4', q: 'ch4', w: 1440, h: 900 },
];
const browser = await chromium.launch({ executablePath: '/usr/bin/google-chrome',
  args: ['--headless=new', '--no-sandbox', '--use-angle=swiftshader', '--enable-unsafe-swiftshader', '--ignore-gpu-blocklist'] });
const rects = {};
for (const j of jobs) {
  const ctx = await browser.newContext({ viewport: { width: j.w, height: j.h }, deviceScaleFactor: 2 });
  const page = await ctx.newPage();
  await page.goto(`${BASE}?poster=${j.q}`, { waitUntil: 'load' });
  await page.waitForFunction(() => window.__poster, null, { timeout: 90000 });
  const res = await page.evaluate(async () => {
    const { rect, png } = window.__poster;
    const img = new Image();
    img.src = png;
    await img.decode();
    const pad = 0.01;
    const x = Math.max(0, rect.x - pad), y = Math.max(0, rect.y - pad);
    const w = Math.min(1 - x, rect.w + pad * 2), h = Math.min(1 - y, rect.h + pad * 2);
    const c = document.createElement('canvas');
    c.width = Math.round(w * img.width); c.height = Math.round(h * img.height);
    c.getContext('2d').drawImage(img, x * img.width, y * img.height, c.width, c.height, 0, 0, c.width, c.height);
    return { rect: { x, y, w, h }, data: c.toDataURL('image/webp', 0.86), size: [c.width, c.height] };
  });
  writeFileSync(new URL(`${j.name}.webp`, OUT), Buffer.from(res.data.split(',')[1], 'base64'));
  rects[j.name] = res.rect;
  console.log(j.name, res.size, JSON.stringify(res.rect));
  await ctx.close();
}
await browser.close();
const v = (r) => `--px: ${r.x.toFixed(4)}; --py: ${r.y.toFixed(4)}; --pw: ${r.w.toFixed(4)}; --ph: ${r.h.toFixed(4)};`;
writeFileSync(new URL('posters.css', OUT), `/* Written by scripts/posters.mjs: where the hero still sits, as fractions of the first screen (same place as the
   3D phone's first frame). */
.hero-still { ${v(rects['hero-wide'])} }
@media (max-aspect-ratio: 11/10) { .hero-still { ${v(rects['hero-narrow'])} } }
`);
