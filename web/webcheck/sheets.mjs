#!/usr/bin/env node
// Contact sheets from $RUN/design/<screen>__<width>__<scheme>__<lang>.png (90-design.spec.ts) and motion strips from
// $RUN/motion/<name>/*.jpg (80-motion.spec.ts): one HTML page each, rendered to PNG with the installed Chrome.
// Usage: node webcheck/sheets.mjs <run dir>
import { readdirSync, writeFileSync, existsSync, mkdirSync, statSync } from 'node:fs';
import { chromium } from '@playwright/test';

const run = process.argv[2];
if (!run) throw new Error('run dir');
const out = `${run}/sheets`; mkdirSync(out, { recursive: true });
const design = `${run}/design`;
const files = existsSync(design) ? readdirSync(design).filter((f) => f.endsWith('.png')) : [];
const parsed = files.map((f) => { const [screen, width, scheme, lang] = f.replace(/\.png$/, '').split('__'); return { f, screen, width: Number(width), scheme, lang }; });
const screens = [...new Set(parsed.map((p) => p.screen))].sort();
const rows = [['ko', 'light'], ['ko', 'dark'], ['ja', 'light'], ['ja', 'dark']];
const widths = [1280, 1024, 390];
const css = `body{margin:0;padding:24px;background:#2a2622;color:#f3efe9;font:14px system-ui}h1{font-size:20px;margin:0 0 12px}
table{border-collapse:collapse}td,th{vertical-align:top;padding:6px;border:1px solid #514a43}th{font-weight:600;text-align:left}
img{display:block;background:#fff}.c1280 img{width:420px}.c1024 img{width:336px}.c390 img{width:160px}.miss{color:#c9a;font-size:12px}`;
const browser = await chromium.launch({ channel: 'chrome' });
const page = await browser.newPage({ viewport: { width: 1200, height: 800 }, deviceScaleFactor: 1 });
const index = [];
for (const s of screens) {
  const cells = rows.map(([lang, scheme]) => `<tr><th>${lang}<br>${scheme}</th>${widths.map((w) => {
    const p = parsed.find((x) => x.screen === s && x.lang === lang && x.scheme === scheme && x.width === w);
    return `<td class="c${w}">${p ? `<img src="file://${design}/${p.f}">` : '<span class="miss">없음</span>'}</td>`;
  }).join('')}</tr>`).join('');
  const html = `<!doctype html><meta charset=utf-8><style>${css}</style><h1>${s}</h1><table><tr><th></th>${widths.map((w) => `<th>${w}px</th>`).join('')}</tr>${cells}</table>`;
  const file = `${out}/${s}.html`;
  writeFileSync(file, html);
  await page.goto(`file://${file}`);
  await page.waitForLoadState('load');
  await page.screenshot({ path: `${out}/${s}.png`, fullPage: true });
  index.push(`<li><a href="${s}.png">${s}</a></li>`);
}
// Motion strips: every frame of each transition in a row (first 24).
const motion = `${run}/motion`;
if (existsSync(motion)) {
  const names = readdirSync(motion).filter((d) => statSync(`${motion}/${d}`).isDirectory() && !d.startsWith('video'));
  const body = names.sort().map((n) => {
    const frames = readdirSync(`${motion}/${n}`).filter((f) => f.endsWith('.jpg')).sort().slice(0, 24);
    return `<h2 style="font-size:14px;margin:16px 0 4px">${n} (${frames.length} frames)</h2><div style="display:flex;gap:4px;flex-wrap:wrap">${frames.map((f) => `<img src="file://${motion}/${n}/${f}" style="width:${n.includes('-390') ? 90 : 180}px">`).join('')}</div>`;
  }).join('');
  writeFileSync(`${out}/motion.html`, `<!doctype html><meta charset=utf-8><style>${css}</style><h1>motion strips</h1>${body}`);
  await page.goto(`file://${out}/motion.html`);
  await page.screenshot({ path: `${out}/motion.png`, fullPage: true });
  index.push('<li><a href="motion.png">motion</a></li>');
}
writeFileSync(`${out}/index.html`, `<!doctype html><meta charset=utf-8><ul>${index.join('')}</ul>`);
await browser.close();
console.log(`${screens.length} sheets in ${out}`);
