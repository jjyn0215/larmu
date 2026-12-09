// Token lint for the B2 design system. Two passes:
//  1. static: every declaration in b2/*.css (except tokens.css) and every style="" in b2/*.js must take colour, spacing,
//     radius, type and motion values from tokens (var(--...)), or a neutral keyword (0, auto, inherit, transparent, ...).
//  2. computed: open every B2 screen (light/dark, 1440/390, plus open pickers, the dialog and system.html) in Chromium and
//     check each visible element's computed colours, font size and weight, padding, gap and corner radii against the
//     values the tokens resolve to in that element's theme. Brand marks drawn by others (the Google "G") are skipped.
// Usage: node design/web-v4/tools/lint-tokens.mjs [--base http://127.0.0.1:8765] [--static-only]
import { readFileSync, readdirSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { createRequire } from 'node:module';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const arg = (k, d) => { const i = process.argv.indexOf('--' + k); return i > 0 ? process.argv[i + 1] : d; };
const b2 = join(root, 'b2');
const problems = [];

/* ---------------- 1. static ---------------- */
const COLOR = /#[0-9a-fA-F]{3,8}\b|\b(?:rgba?|hsla?|hwb|lab|lch|oklab|oklch|color)\(|\b(?:white|black|red|green|blue|gray|grey|orange|yellow|purple|pink|silver|navy|teal|maroon)\b/;
const KEYWORDS = new Set(['0', 'auto', 'inherit', 'initial', 'unset', 'none', 'normal', 'transparent', 'currentcolor', 'linear', 'infinite', 'alternate', 'both', 'forwards']);
function splitTop(v) { const out = []; let depth = 0; let cur = ''; for (const ch of v) { if (ch === '(') depth++; if (ch === ')') depth--; if (/\s/.test(ch) && depth === 0) { if (cur) out.push(cur); cur = ''; } else cur += ch; } if (cur) out.push(cur); return out; }
const tokenish = (part) => KEYWORDS.has(part.toLowerCase()) || /^env\([\w-]+\)$/.test(part) || /^-?var\(--[\w-]+\)$/.test(part) || (/^calc\(/.test(part) && !/\d(px|rem|em|ms|s)\b/.test(part.replace(/var\([^)]*\)/g, '')));
function checkDecl(file, where, prop, value) {
  prop = prop.trim().toLowerCase(); value = value.trim().replace(/\s*!important$/, '');
  if (prop.startsWith('--')) return; // custom property definitions (e.g. --val: 14% for the slider fill)
  if (COLOR.test(value.replace(/var\(--[\w-]+\)/g, ''))) problems.push(['static', 'colour', file, where, `${prop}: ${value}`]);
  const parts = splitTop(value.replace(/,/g, ' '));
  if (/^(padding|margin|gap|row-gap|column-gap)(-|$)/.test(prop)) { for (const p of parts) if (!tokenish(p)) problems.push(['static', 'spacing', file, where, `${prop}: ${value}`]); }
  else if (/^border(-[a-z]+)*-radius$/.test(prop)) { for (const p of parts) if (!tokenish(p) && p !== '/') problems.push(['static', 'radius', file, where, `${prop}: ${value}`]); }
  else if (/^(font-size|font-weight|line-height|letter-spacing|font-family)$/.test(prop)) { if (!parts.every(tokenish)) problems.push(['static', 'type', file, where, `${prop}: ${value}`]); }
  else if (prop === 'font') { if (!/^(inherit|var\(--)/.test(value)) problems.push(['static', 'type', file, where, `${prop}: ${value}`]); }
  else if (/^(transition|animation)(-duration|-delay|-timing-function)?$/.test(prop)) { if (/(^|[\s(,])-?\d*\.?\d+m?s\b|cubic-bezier\(|\bease(-in|-out|-in-out)?\b/.test(value.replace(/var\([^)]*\)/g, '').replace(/calc\([^)]*\)/g, ''))) problems.push(['static', 'motion', file, where, `${prop}: ${value}`]); }
}
function lintCss(file, text) {
  text = text.replace(/\/\*[\s\S]*?\*\//g, '');
  const re = /([^{}]+)\{([^{}]*)\}/g; let m;
  while ((m = re.exec(text))) {
    const sel = m[1].trim().split('\n').pop().trim();
    if (/^(from|to|\d+%)/.test(sel) && /@keyframes/.test(text.slice(Math.max(0, m.index - 200), m.index))) { /* keyframe steps still checked below */ }
    for (const d of m[2].split(';')) { const i = d.indexOf(':'); if (i > 0) checkDecl(file, sel, d.slice(0, i), d.slice(i + 1)); }
  }
}
function lintJs(file, text) {
  for (const m of text.matchAll(/style="([^"]*)"/g)) for (const d of m[1].split(';')) { const i = d.indexOf(':'); if (i > 0 && !/\$\{/.test(m[1])) checkDecl(file, 'style=""', d.slice(0, i), d.slice(i + 1)); }
  const code = text.replace(/\/\*[\s\S]*?\*\//g, '').replace(/^\s*\/\/.*$/gm, '');
  for (const m of code.matchAll(/#[0-9a-fA-F]{6}\b|#[0-9a-fA-F]{3}\b(?![\w-])/g)) { const ctx = code.slice(Math.max(0, m.index - 12), m.index); if (!/(href|data-go|go:)\s*[=:]\s*['"`]?$|['"`]#\/?$/.test(ctx)) problems.push(['static', 'colour', file, 'js', m[0]]); }
}
let staticFiles = 0;
for (const f of readdirSync(b2)) {
  if (f === 'tokens.css') continue;
  const text = readFileSync(join(b2, f), 'utf8');
  if (f.endsWith('.css')) { lintCss('b2/' + f, text); staticFiles++; }
  if (f.endsWith('.js')) { lintJs('b2/' + f, text); staticFiles++; }
}
const staticCount = problems.length;
console.log(`static: ${staticFiles} files, ${staticCount} value(s) outside the tokens`);

/* ---------------- 2. computed ---------------- */
let runtimeChecked = 0;
if (!process.argv.includes('--static-only')) {
  const require = createRequire(import.meta.url);
  const { chromium } = require(arg('playwright', '/home/devuser/projects/alarm/web/node_modules/.pnpm/playwright@1.64.1/node_modules/playwright'));
  const BASE = arg('base', 'http://127.0.0.1:8765') + '/design/web-v4/b2/';
  const tokenNames = [...readFileSync(join(b2, 'tokens.css'), 'utf8').matchAll(/(--[\w-]+)\s*:/g)].map((m) => m[1]);
  const SCREENS = ['list', 'week', 'edit/2', 'edit/7', 'groups', 'groups/g1', 'groups/g4', 'devices', 'account', 'ring', 'login', 'empty', 'error', 'loading'];
  const OPEN = { list: ['key:Control+k', 'key:?'], 'edit/2': ['#f-group', '#f-zone', '#f-sound'], 'edit/7': ['#f-date'], 'groups/g1': ['#mm-u2', '#role-u2', '#g-leave'], devices: ['#ring-sw', '#so-d1'], account: ['#s-lang', '#del-acc', '#s-zone'], login: ['#l-lang', '#g-btn'], ring: ['#ring-stop'] };
  const browser = await chromium.launch({ executablePath: '/usr/bin/google-chrome' });
  const audit = async (page, label) => {
    const res = await page.evaluate(({ tokenNames }) => {
      const allowed = {};
      const resolve = (theme) => {
        if (allowed[theme]) return allowed[theme];
        const host = document.createElement('div'); host.setAttribute('data-theme', theme); host.style.position = 'absolute'; host.style.visibility = 'hidden';
        const p = document.createElement('div'); host.appendChild(p); document.body.appendChild(host);
        const A = { color: new Set(['rgba(0, 0, 0, 0)']), len: new Set(['0px']), fs: new Set(), fw: new Set(), radius: new Set(['0px']) };
        const colorsIn = (s) => (s.match(/rgba?\([^)]*\)|color\([^)]*\)/g) || []);
        for (const n of tokenNames) {
          p.style.cssText = 'color: rgb(1, 2, 3)'; p.style.color = `var(${n})`; const c = getComputedStyle(p).color; if (c !== 'rgb(1, 2, 3)') A.color.add(c);
          p.style.cssText = ''; p.style.boxShadow = `var(${n})`; colorsIn(getComputedStyle(p).boxShadow).forEach((x) => A.color.add(x));
          p.style.cssText = ''; p.style.paddingLeft = `var(${n})`; const l = getComputedStyle(p).paddingLeft; if (/^\d/.test(l)) A.len.add(l);
          p.style.cssText = 'font-size: 3px'; p.style.fontSize = `var(${n})`; const f = getComputedStyle(p).fontSize; if (f !== '3px') A.fs.add(f);
          p.style.cssText = 'font-weight: 123'; p.style.fontWeight = `var(${n})`; const w = getComputedStyle(p).fontWeight; if (w !== '123') A.fw.add(w);
          p.style.cssText = ''; p.style.borderTopLeftRadius = `var(${n})`; const r = getComputedStyle(p).borderTopLeftRadius; if (r !== '0px') A.radius.add(r);
        }
        host.remove(); allowed[theme] = A; return A;
      };
      const out = []; let n = 0;
      const skip = (el) => el.closest('#proto-tool, .google svg, .gmark svg, .vh, [hidden]') || el.closest('.sky');
      for (const el of document.querySelectorAll('body *')) {
        if (skip(el)) continue;
        const cs = getComputedStyle(el); if (cs.display === 'none' || cs.visibility === 'hidden') continue;
        const r = el.getBoundingClientRect(); if (!r.width && !r.height && !(el instanceof SVGElement)) continue;
        const theme = el.closest('[data-theme]').getAttribute('data-theme'); const A = resolve(theme); n++;
        const name = el.tagName.toLowerCase() + (el.id ? '#' + el.id : '') + (typeof el.className === 'string' && el.className ? '.' + el.className.trim().split(/\s+/).join('.') : '');
        const bad = (kind, prop, v) => out.push([kind, name, prop, v]);
        const isSvg = el instanceof SVGElement && el.tagName !== 'svg';
        if (!isSvg) {
          if (!A.color.has(cs.color)) bad('colour', 'color', cs.color);
          if (!A.color.has(cs.backgroundColor)) bad('colour', 'background-color', cs.backgroundColor);
          for (const s of ['Top', 'Right', 'Bottom', 'Left']) if (parseFloat(cs['border' + s + 'Width']) > 0 && cs['border' + s + 'Style'] !== 'none' && !A.color.has(cs['border' + s + 'Color'])) bad('colour', 'border-color', cs['border' + s + 'Color']);
          if (cs.outlineStyle !== 'none' && parseFloat(cs.outlineWidth) > 0 && !A.color.has(cs.outlineColor)) bad('colour', 'outline-color', cs.outlineColor);
          for (const c of (cs.backgroundImage.match(/rgba?\([^)]*\)/g) || [])) if (!A.color.has(c)) bad('colour', 'background-image', c);
          for (const c of (cs.boxShadow.match(/rgba?\([^)]*\)/g) || [])) if (!A.color.has(c)) bad('colour', 'box-shadow', c);
          if (el.childNodes.length && [...el.childNodes].some((x) => x.nodeType === 3 && x.textContent.trim())) {
            if (!A.fs.has(cs.fontSize)) bad('type', 'font-size', cs.fontSize);
            if (!A.fw.has(cs.fontWeight)) bad('type', 'font-weight', cs.fontWeight);
          }
          for (const s of ['Top', 'Right', 'Bottom', 'Left']) if (!A.len.has(cs['padding' + s])) bad('spacing', 'padding-' + s.toLowerCase(), cs['padding' + s]);
          if (/flex|grid/.test(cs.display)) for (const g of ['rowGap', 'columnGap']) if (cs[g] !== 'normal' && !A.len.has(cs[g])) bad('spacing', g, cs[g]);
          for (const c of ['TopLeft', 'TopRight', 'BottomRight', 'BottomLeft']) { const v = cs['border' + c + 'Radius']; if (!v.split(' ').every((x) => A.radius.has(x))) bad('radius', 'border-radius', v); }
        } else {
          const tag = el.tagName.toLowerCase();
          const shapes = ['path', 'circle', 'rect', 'ellipse', 'polygon', 'polyline', 'line', 'text'];
          for (const prop of ['fill', 'stroke']) {
            if (!shapes.includes(tag) || (prop === 'fill' && ['line', 'polyline'].includes(tag))) continue;
            if (prop === 'stroke' && parseFloat(cs.strokeWidth) === 0) continue;
            const v = cs[prop]; if (v === 'none' || v.startsWith('url(')) continue; if (!A.color.has(v)) bad('colour', prop, v);
          }
          if (el.tagName === 'stop' && !A.color.has(cs.stopColor)) bad('colour', 'stop-color', cs.stopColor);
          if (el.tagName === 'text') { if (!A.fs.has(cs.fontSize)) bad('type', 'font-size', cs.fontSize); if (!A.fw.has(cs.fontWeight)) bad('type', 'font-weight', cs.fontWeight); }
        }
      }
      return { n, out };
    }, { tokenNames });
    if (label !== 'selftest') runtimeChecked += res.n;
    for (const [kind, name, prop, v] of res.out) problems.push(['computed', kind, label, name, `${prop}: ${v}`]);
  };
  for (const [w, h] of [[1440, 900], [390, 844]]) for (const theme of ['light', 'dark']) {
    const ctx = await browser.newContext({ viewport: { width: w, height: h }, reducedMotion: 'reduce' }); const page = await ctx.newPage();
    for (const s of SCREENS) {
      await page.goto(`${BASE}?capture=1&theme=${theme}&s=${s.replace('/', '-')}#/${s}`); await page.evaluate(() => document.fonts.ready);
      await audit(page, `${s} ${w} ${theme}`);
      for (const sel of OPEN[s] || []) {
        if (sel.startsWith('key:')) { await page.keyboard.press(sel.slice(4)); }
        else { if (!(await page.$(sel))) continue; await page.click(sel, { force: true }); }
        await page.waitForTimeout(120);
        await audit(page, `${s} ${w} ${theme} open ${sel}`);
        await page.keyboard.press('Escape'); await page.waitForTimeout(50);
      }
    }
    await ctx.close();
  }
  { // self-test: a planted element with off-token values must be caught, or the lint is blind
    const ctx = await browser.newContext({ viewport: { width: 1440, height: 900 } }); const page = await ctx.newPage();
    await page.goto(`${BASE}?capture=1&s=selftest#/list`); await page.evaluate(() => document.fonts.ready);
    await page.evaluate(() => { const d = document.createElement('div'); d.id = 'planted'; d.textContent = 'x'; d.style.cssText = 'padding:13px;color:rgb(1,2,3);font-size:15px;border-radius:5px'; document.querySelector('.main').appendChild(d); });
    const before = problems.length; await audit(page, 'selftest');
    const caught = problems.splice(before).filter((p) => p[3].startsWith('div#planted')).length;
    console.log(`self-test: planted element caught on ${caught} values (expect >= 4)`);
    if (caught < 4) { console.log('FAIL: lint did not catch the planted values'); process.exit(2); }
    await ctx.close();
  }
  for (const w of [1440, 390]) {
    const ctx = await browser.newContext({ viewport: { width: w, height: 900 }, reducedMotion: 'reduce' }); const page = await ctx.newPage();
    await page.goto(`${BASE}system.html?capture=1`); await page.evaluate(() => document.fonts.ready); await audit(page, `system ${w}`);
    await ctx.close();
  }
  await browser.close();
  console.log(`computed: ${runtimeChecked} element checks, ${problems.length - staticCount} value(s) outside the tokens`);
}

const uniq = new Map();
for (const p of problems) { const k = p.slice(1).join(' | ').replace(/ (1440|390) (light|dark)/, ''); if (!uniq.has(k)) uniq.set(k, p); }
for (const p of [...uniq.values()].slice(0, 80)) console.log('  ' + p.join(' | '));
if (uniq.size > 80) console.log(`  ... ${uniq.size - 80} more`);
console.log(problems.length ? `FAIL: ${problems.length} (${uniq.size} distinct)` : 'OK: 0 values outside the tokens');
process.exit(problems.length ? 1 : 0);
