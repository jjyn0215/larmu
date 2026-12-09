// B2 design-system captures: every screen at 1440/390 light/dark, the open pickers (popover from 600 up, bottom sheet under 600),
// the dialog, and system.html full page; then one contact sheet.
// Usage: node design/web-v4/tools/capture-b2-system.mjs [--base http://127.0.0.1:8765] [--out ~/device-runs/web-v4/b2-system]
import { createRequire } from 'node:module';
import { mkdirSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { homedir } from 'node:os';

const arg = (k, d) => { const i = process.argv.indexOf('--' + k); return i > 0 ? process.argv[i + 1] : d; };
const require = createRequire(import.meta.url);
const { chromium } = require(arg('playwright', '/home/devuser/projects/alarm/web/node_modules/.pnpm/playwright@1.64.1/node_modules/playwright'));
const BASE = arg('base', 'http://127.0.0.1:8765') + '/design/web-v4/b2/';
const OUT = arg('out', join(homedir(), 'device-runs/web-v4/b2-system'));
mkdirSync(join(OUT, 'shots'), { recursive: true });
const SCREENS = [['list', '일정 목록'], ['week', '주간'], ['edit/2', '편집'], ['edit/7', '편집(한 번, 날짜)'], ['groups', '그룹 목록'], ['groups/g1', '그룹 상세'], ['groups/g4', '닫힌 그룹'], ['devices', '기기'], ['account', '계정'], ['ring', '울림'], ['login', '로그인'], ['empty', '빈 상태'], ['error', '오류'], ['loading', '로딩']];
const VARIANTS = [['1440-light', 1440, 900, 'light'], ['1440-dark', 1440, 900, 'dark'], ['390-light', 390, 844, 'light'], ['390-dark', 390, 844, 'dark']];
const OPEN = [['edit/2', '#f-group', '그룹 드롭다운'], ['edit/2', '#f-zone', '시간대 콤보박스'], ['edit/2', '#f-sound', '소리 목록'], ['edit/7', '#f-date', '날짜 선택'], ['groups/g1', '#mm-u2', '멤버 메뉴'], ['groups/g1', '#g-leave', '나가기 확인'], ['devices', '#ring-sw', '울림 켜기 1단계'], ['account', '#del-acc', '대화상자']];
const file = (s, v) => `shots/${s.replace('/', '-')}__${v}.png`;

const browser = await chromium.launch({ executablePath: '/usr/bin/google-chrome' });
const errors = [];
try {
  for (const [key, w, h, theme] of VARIANTS) {
    const ctx = await browser.newContext({ viewport: { width: w, height: h }, reducedMotion: 'reduce', colorScheme: theme });
    const page = await ctx.newPage();
    page.on('pageerror', (e) => errors.push(`${key}: ${e}`));
    for (const [s] of SCREENS) {
      await page.goto(`${BASE}?capture=1&theme=${theme}&s=${s.replace('/', '-')}#/${s}`); await page.evaluate(() => document.fonts.ready); await page.waitForTimeout(200);
      await page.screenshot({ path: join(OUT, file(s, key)) });
    }
    for (const [s, sel, label] of OPEN) {
      await page.goto(`${BASE}?capture=1&theme=${theme}&s=o${sel.slice(1)}#/${s}`); await page.evaluate(() => document.fonts.ready);
      await page.click(sel, { force: true }); await page.waitForTimeout(250);
      if (sel === '#f-zone') { await page.keyboard.type('뉴'); await page.waitForTimeout(100); }
      if (sel === '#f-group') { await page.keyboard.press('ArrowDown'); }
      await page.screenshot({ path: join(OUT, file('open-' + sel.slice(1), key)) });
    }
    await ctx.close();
  }
  for (const w of [1440, 390]) {
    const ctx = await browser.newContext({ viewport: { width: w, height: 900 }, reducedMotion: 'reduce' });
    const page = await ctx.newPage(); page.on('pageerror', (e) => errors.push(`system ${w}: ${e}`));
    await page.goto(`${BASE}system.html?capture=1`); await page.evaluate(() => document.fonts.ready); await page.waitForTimeout(300);
    await page.screenshot({ path: join(OUT, `system-${w}.png`), fullPage: true });
    await ctx.close();
  }
  const img = (f, w) => `<img src="${f}" style="height:${w === 390 ? 380 : 300}px">`;
  const rows = [...SCREENS.map(([s, l]) => [l, `#/${s}`, (v) => file(s, v)]), ...OPEN.map(([s, sel, l]) => [l, `#/${s} ${sel}`, (v) => file('open-' + sel.slice(1), v)])]
    .map(([l, sub, f]) => `<tr><th>${l}<small>${sub}</small></th>${VARIANTS.map(([k, w]) => `<td>${img(f(k), w)}</td>`).join('')}</tr>`).join('');
  const html = `<!doctype html><meta charset="utf-8"><style>body{margin:0;padding:28px;background:#1d1d1b;color:#eee;font:14px/1.4 'Noto Sans JP',system-ui,sans-serif}h1{margin:0 0 16px;font-size:24px}table{border-collapse:collapse}th{text-align:left;vertical-align:top;padding:10px 14px 10px 0;width:120px;font-size:15px}th small{display:block;color:#999;font-weight:400;font-size:12px}td{padding:8px;vertical-align:top}img{display:block;border:1px solid #444}thead th{font-size:13px;color:#bbb}</style>
    <h1>Larmu 웹 v4 B2 디자인 시스템 적용 화면과 열린 상태 (2026-12-09)</h1><table><thead><tr><th></th>${VARIANTS.map(([k]) => `<th>${k}</th>`).join('')}</tr></thead><tbody>${rows}</tbody></table>`;
  writeFileSync(join(OUT, 'sheet-b2-system.html'), html);
  const ctx = await browser.newContext({ viewport: { width: 1600, height: 900 } }); const page = await ctx.newPage();
  await page.goto('file://' + join(OUT, 'sheet-b2-system.html')); await page.waitForTimeout(400);
  await page.screenshot({ path: join(OUT, 'sheet-b2-system.png'), fullPage: true });
  await ctx.close();
} finally { await browser.close(); }
console.log(errors.length ? errors.join('\n') : 'no page errors');
console.log('sheet', join(OUT, 'sheet-b2-system.png'));
