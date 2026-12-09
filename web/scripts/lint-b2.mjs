#!/usr/bin/env node
// Token lint for the web's B2 code (web v4 plan 1.1, V0; the static pass of design/web-v4/tools/lint-tokens.mjs): every
// declaration in the B2 stylesheets takes its colour, spacing, radius, type and motion values from the B2 tokens
// (`var(--b2-…)` naming a real token, generated/b2.css) or from a custom property the same file defines, or a neutral keyword (0, auto, inherit,
// transparent, …). Sizes (width, height, positions, borders' widths) may be raw, as in the design source. A var() of another
// token set (the app's --focus, --w-*, …) is a mistake here: B2 code and the old screens share a document until V9.
//
// Files: src/site/b2.css (the public site's B2 components), everything under src/ds/ (the v4 components, V1 on) and the v4
// catalogue's layout; v4 screen stylesheets join the list as they come. The computed pass (headless Chrome) is e2e work for V8 (plan 1.1).
// Usage: node scripts/lint-b2.mjs   (exit 1 with the list when a value is outside the tokens)
import { existsSync, readdirSync, readFileSync, statSync } from 'node:fs';
import { join, relative } from 'node:path';
import { fileURLToPath } from 'node:url';

const WEB = fileURLToPath(new URL('..', import.meta.url));
export const TARGETS = ['src/site/b2.css', 'src/ds', 'src/dev/catalogV4.css', 'src/v4/v4.css', 'src/v4/schedules.css', 'src/v4/groups.css', 'src/v4/devices.css', 'src/v4/ring.css', 'src/v4/login.css'];

/** Every B2 token name (ui-contract/b2-tokens.json): a `var(--b2-…)` that is none of them is a typo or a renamed local. */
const B2 = JSON.parse(readFileSync(fileURLToPath(new URL('../../ui-contract/b2-tokens.json', import.meta.url)), 'utf8'));
export const TOKEN_NAMES = new Set(Object.keys({ ...B2.type, ...B2.space, ...B2.radius, ...B2.size, ...B2.motion, ...B2.effect, ...B2.color.light, ...B2.shadow.light }));

/**
 * The stacking order's names (src/ds/layers.css, V6 review P1-2): `var(--layer-…)` is one of them, and a z-index is one of
 * them or a small number that orders parts inside one component (-1 to 9).
 */
export const LAYER_NAMES = new Set([...readFileSync(fileURLToPath(new URL('../src/ds/layers.css', import.meta.url)), 'utf8')
  .matchAll(/--(layer-[\w-]+)\s*:/g)].map((m) => m[1]));

const COLOR = /#[0-9a-fA-F]{3,8}\b|\b(?:rgba?|hsla?|hwb|lab|lch|oklab|oklch|color)\(|\b(?:white|black|red|green|blue|gray|grey|orange|yellow|purple|pink|silver|navy|teal|maroon)\b/;
const KEYWORDS = new Set(['0', 'auto', 'inherit', 'initial', 'unset', 'none', 'normal', 'transparent', 'currentcolor', 'linear', 'infinite', 'alternate', 'both', 'forwards']);

function splitTop(v) {
  const out = []; let depth = 0; let cur = '';
  for (const ch of v) {
    if (ch === '(') depth++;
    if (ch === ')') depth--;
    if (/\s/.test(ch) && depth === 0) { if (cur) out.push(cur); cur = ''; } else cur += ch;
  }
  if (cur) out.push(cur);
  return out;
}
const tokenish = (part) => KEYWORDS.has(part.toLowerCase()) || /^env\([\w-]+\)$/.test(part) || /^-?var\(--[\w-]+\)$/.test(part)
  || (/^calc\(/.test(part) && !/\d(px|rem|em|ms|s)\b/.test(part.replace(/var\([^)]*\)/g, '')));

/** Problems in one stylesheet: [kind, selector, declaration]. */
export function lintCss(text) {
  const problems = [];
  const css = text.replace(/\/\*[\s\S]*?\*\//g, '');
  const local = new Set([...css.matchAll(/(?:^|[;{\s])--([\w-]+)\s*:/g)].map((m) => m[1]));
  const check = (where, prop, value) => {
    prop = prop.trim().toLowerCase(); value = value.trim().replace(/\s*!important$/, '');
    if (prop.startsWith('--')) return; // a custom property's own definition (a local value for the rules below)
    const decl = `${prop}: ${value}`;
    for (const [, name] of value.matchAll(/var\(\s*--([\w-]+)/g)) {
      if (name.startsWith('layer-')) { if (!LAYER_NAMES.has(name)) problems.push(['unknown layer', where, decl]); continue; }
      if (name.startsWith('b2-') ? !TOKEN_NAMES.has(name.slice(3)) : !local.has(name)) problems.push([name.startsWith('b2-') ? 'unknown token' : 'foreign token', where, decl]);
    }
    if (prop === 'z-index' && !/^(var\(--layer-[\w-]+\)|-1|[0-9]|auto)$/.test(value)) problems.push(['layer', where, decl]);
    if (COLOR.test(value.replace(/var\(--[\w-]+\)/g, ''))) problems.push(['colour', where, decl]);
    const parts = splitTop(value.replace(/,/g, ' '));
    if (/^(padding|margin|gap|row-gap|column-gap)(-|$)/.test(prop)) { if (!parts.every(tokenish)) problems.push(['spacing', where, decl]); }
    else if (/^border(-[a-z]+)*-radius$/.test(prop)) { if (!parts.every((p) => tokenish(p) || p === '/')) problems.push(['radius', where, decl]); }
    else if (/^(font-size|font-weight|line-height|letter-spacing|font-family)$/.test(prop)) { if (!parts.every(tokenish)) problems.push(['type', where, decl]); }
    else if (prop === 'font') { if (!/^(inherit|var\(--)/.test(value)) problems.push(['type', where, decl]); }
    else if (/^(transition|animation)(-duration|-delay|-timing-function)?$/.test(prop)) {
      if (/(^|[\s(,])-?\d*\.?\d+m?s\b|cubic-bezier\(|\bease(-in|-out|-in-out)?\b/.test(value.replace(/var\([^)]*\)/g, '').replace(/calc\([^)]*\)/g, ''))) problems.push(['motion', where, decl]);
    }
  };
  for (const m of css.matchAll(/([^{}]+)\{([^{}]*)\}/g)) {
    const where = m[1].trim().split('\n').pop().trim();
    for (const d of m[2].split(';')) { const i = d.indexOf(':'); if (i > 0) check(where, d.slice(0, i), d.slice(i + 1)); }
  }
  return problems;
}

/** The stylesheets under the targets that exist (src/ds arrives in V1). */
export function targetFiles(web = WEB, targets = TARGETS) {
  const out = [];
  const walk = (p) => {
    if (!existsSync(p)) return;
    if (statSync(p).isDirectory()) for (const f of readdirSync(p).sort()) walk(join(p, f));
    else if (p.endsWith('.css')) out.push(p);
  };
  for (const t of targets) walk(join(web, t));
  return out;
}

export function lintB2(web = WEB, targets = TARGETS) {
  return targetFiles(web, targets).flatMap((f) => lintCss(readFileSync(f, 'utf8')).map((p) => [relative(web, f), ...p]));
}

if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) {
  const files = targetFiles();
  const problems = lintB2();
  for (const [file, kind, where, decl] of problems) console.log(`${file}  ${kind}  ${where}  ${decl}`);
  console.log(`lint-b2: ${files.length} file(s), ${problems.length} value(s) outside the B2 tokens`);
  process.exit(problems.length ? 1 : 0);
}
