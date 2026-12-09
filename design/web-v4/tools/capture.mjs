// Captures every prototype screen (1440 light, 1440 dark, 390 light) and builds one contact sheet per direction.
// Usage: node design/web-v4/tools/capture.mjs [--dirs a,b,c] [--screens list,week] [--out ~/device-runs/web-v4] [--base http://127.0.0.1:8765]
// Needs a static server at the worktree root (see design/web-v4/README.md) and Playwright (web/node_modules of the main tree).
import { createRequire } from 'node:module';
import { mkdirSync, writeFileSync, existsSync } from 'node:fs';
import { join } from 'node:path';
import { homedir } from 'node:os';

const arg = (k, d) => { const i = process.argv.indexOf('--' + k); return i > 0 ? process.argv[i + 1] : d; };
const pwPath = arg('playwright', '/home/devuser/projects/alarm/web/node_modules/.pnpm/playwright@1.64.1/node_modules/playwright');
const require = createRequire(import.meta.url);
const { chromium } = require(pwPath);

const BASE = arg('base', 'http://127.0.0.1:8765');
const OUT = arg('out', join(homedir(), 'device-runs/web-v4'));
const DIRS = arg('dirs', 'b2').split(','); // a, b, c live on the web-v4-design branch only (U6)
const SCREENS = [
  ['list', '일정 목록'], ['week', '주간'], ['edit/2', '편집 피크'], ['groups/g1', '그룹 상세'], ['devices', '기기'],
  ['account', '계정'], ['ring', '울림'], ['login', '로그인'], ['empty', '빈 상태'], ['error', '오류'],
].filter(([s]) => !arg('screens') || arg('screens').split(',').includes(s.split('/')[0]));
const ALL_VARIANTS = [
  { key: '1440-light', w: 1440, h: 900, theme: 'light' },
  { key: '1440-dark', w: 1440, h: 900, theme: 'dark' },
  { key: '1024-light', w: 1024, h: 768, theme: 'light' },
  { key: '390-light', w: 390, h: 844, theme: 'light' },
  { key: '390-dark', w: 390, h: 844, theme: 'dark' },
];
// --variants 1440-light,1440-dark,1024-light (default: the three of the first round)
const VARIANTS = ALL_VARIANTS.filter((v) => arg('variants', '1440-light,1440-dark,390-light').split(',').includes(v.key));
const NAMES = { a: 'A 계기판', b: 'B 새벽 하늘', b2: 'B2 새벽 하늘 재배치', c: 'C 작업대' };

const browser = await chromium.launch({ executablePath: existsSync('/usr/bin/google-chrome') ? '/usr/bin/google-chrome' : undefined, headless: true });
try {
  for (const d of DIRS) {
    const dir = join(OUT, d); mkdirSync(dir, { recursive: true });
    for (const v of VARIANTS) {
      const ctx = await browser.newContext({ viewport: { width: v.w, height: v.h }, deviceScaleFactor: 1, reducedMotion: 'reduce', colorScheme: v.theme });
      const page = await ctx.newPage();
      const errors = [];
      page.on('pageerror', (e) => errors.push(String(e)));
      page.on('console', (m) => { if (m.type() === 'error') errors.push(m.text()); });
      for (const [s] of SCREENS) {
        await page.goto(`${BASE}/design/web-v4/${d}/?capture=1&theme=${v.theme}&lang=ko&s=${s.replace('/', '-')}#/${s}`, { waitUntil: 'load' });
        await page.evaluate(() => document.fonts.ready);
        await page.waitForTimeout(250);
        const over = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
        if (over > 0) errors.push(`${s} ${v.key}: horizontal overflow ${over}px`);
        await page.screenshot({ path: join(dir, `${s.replace('/', '-')}__${v.key}.png`) });
      }
      if (errors.length) console.log(d, v.key, errors.join('\n  '));
      await ctx.close();
    }
    // contact sheet
    const rows = SCREENS.map(([s, label]) => `<tr><th>${label}<small>#/${s}</small></th>${VARIANTS.map((v) => `<td><img src="${d}/${s.replace('/', '-')}__${v.key}.png" style="height:${v.w === 390 ? 380 : 300}px"></td>`).join('')}</tr>`).join('');
    const html = `<!doctype html><meta charset="utf-8"><style>body{margin:0;padding:28px;background:#1d1d1b;color:#eee;font:14px/1.4 'Noto Sans JP',system-ui,sans-serif}h1{margin:0 0 16px;font-size:24px}table{border-collapse:collapse}th{text-align:left;vertical-align:top;padding:10px 14px 10px 0;width:110px;font-size:15px}th small{display:block;color:#999;font-weight:400;font-size:12px}td{padding:8px;vertical-align:top}img{display:block;border:1px solid #444}thead th{font-size:13px;color:#bbb;padding-bottom:4px}</style>
      <h1>Larmu 웹 v4 시안 ${NAMES[d]} (2026-12-09, 정적 프로토타입)</h1><table><thead><tr><th></th>${VARIANTS.map((v) => `<th>${v.key}</th>`).join('')}</tr></thead><tbody>${rows}</tbody></table>`;
    const sheetHtml = join(OUT, `sheet-${d}.html`); writeFileSync(sheetHtml, html);
    const ctx = await browser.newContext({ viewport: { width: 1400, height: 900 }, deviceScaleFactor: 1 });
    const page = await ctx.newPage();
    await page.goto('file://' + sheetHtml); await page.waitForTimeout(300);
    await page.screenshot({ path: join(OUT, `sheet-${d}.png`), fullPage: true });
    await ctx.close();
    console.log('sheet', join(OUT, `sheet-${d}.png`));
  }
} finally { await browser.close(); }
