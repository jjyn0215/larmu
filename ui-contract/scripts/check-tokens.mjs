#!/usr/bin/env node
// Compares ui-contract/tokens.json with its design sources (m4-m5-plan 2.3: once at migration, again on every design change):
//   css/tokens.css      every custom property per block (:root, data-sky, data-theme, no-blur), every data-sky/data-theme
//                       block (one only tokens.css has fails) and the @property initial values
//   js/motion.js        SPRINGS [response, damping]
//   css/app.css·web.css the set of backdrop-filter blur radii, and per backdrop role the selectors with its radius and saturate(%)
//   contrast            text tokens on each stage's sky, glow and glass at WCAG AA 4.5:1 (no design source: a token rule)
//   js/core.js          sky stage start times (phaseOf): each stage's `from`, in clockwise order, covering the whole day
// Values are compared after normalising whitespace, quotes and number spelling (.20 = 0.2), so formatting never hides a change.
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('../../', import.meta.url));
const read = (p) => readFileSync(root + p, 'utf8');

export function norm(value) {
  return String(value).toLowerCase().replace(/['"]/g, '').replace(/\s+/g, ' ').replace(/\s*([,()])\s*/g, '$1').trim()
    .replace(/#[0-9a-f]{3,8}\b|-?\d*\.?\d+/g, (m) => (m.startsWith('#') ? m : String(Number(m))));
}

export function parseCss(css) {
  const text = css.replace(/\/\*[\s\S]*?\*\//g, '');
  const blocks = {};
  for (const m of text.matchAll(/([^{}]+)\{([^{}]*)\}/g)) {
    const selector = m[1].trim().replace(/\s+/g, ' ');
    const decls = blocks[selector] || (blocks[selector] = {});
    for (const d of m[2].split(';')) {
      const i = d.indexOf(':');
      if (i > 0) decls[d.slice(0, i).trim()] = d.slice(i + 1).trim();
    }
  }
  return blocks;
}

const px = (n) => `${n}px`;
const shadow = (s) => `0 ${s.y}px ${s.blur}px ${s.color}`;

/** Expected CSS blocks (custom property → value) from tokens.json, keyed like tokens.css selectors. */
export function expectedBlocks(t) {
  const rootVars = { '--font': t.typography.font.join(', ') };
  for (const [k, v] of Object.entries(t.typography.size)) rootVars[`--${k}`] = v.maxPx == null ? `${v.rem}rem` : `min(${v.rem}rem, ${v.maxPx}px)`;
  for (const [k, v] of Object.entries(t.typography.weight)) rootVars[`--${k}`] = String(v);
  for (const group of [t.spacing, t.radius, t.size]) for (const [k, v] of Object.entries(group)) rootVars[`--${k}`] = px(v);
  for (const [k, v] of Object.entries(t.motion.easing)) rootVars[`--${k}`] = `cubic-bezier(${v.join(', ')})`;
  const blocks = { ':root': rootVars };
  for (const [name, s] of Object.entries(t.sky.stages)) {
    blocks[`.skyhost[data-sky='${name}']`] = Object.fromEntries(['s1', 's2', 's3', 's4', 'glow', 'stars'].map((k) => [`--${k}`, String(s[k])]));
  }
  for (const [name, th] of Object.entries(t.theme.themes)) {
    const vars = { 'color-scheme': name };
    for (const [k, v] of Object.entries(th.colors)) vars[`--${k}`] = v;
    for (const [k, v] of Object.entries(th.shadows)) vars[`--${k}`] = shadow(v);
    blocks[`.skyhost[data-theme='${name}']`] = vars;
  }
  blocks["html[data-noblur='1'] .skyhost"] = Object.fromEntries(Object.entries(t.theme.noBlur).map(([k, v]) => [`--${k}`, `var(--${v})`]));
  return blocks;
}

export function initialValue(t, k) {
  const { initial } = t.interpolation;
  if (k in initial && k !== 'sky' && k !== 'theme') return initial[k];
  const sky = t.sky.stages[initial.sky];
  return k in sky ? sky[k] : t.theme.themes[initial.theme].colors[k];
}

export function check(tokens, sources) {
  const problems = [];
  const css = parseCss(sources.tokensCss);
  let compared = 0;
  const expected = expectedBlocks(tokens);
  // A sky stage or theme that only tokens.css has (new block) is a difference too, not just values in known blocks.
  for (const selector of Object.keys(css)) {
    if (/\[data-(sky|theme)=/.test(selector) && !(selector in expected)) problems.push(`${selector}: block in tokens.css, missing from tokens.json`);
  }
  for (const [selector, want] of Object.entries(expected)) {
    const have = Object.fromEntries(Object.entries(css[selector] || {}).filter(([k]) => k.startsWith('--') || k in want));
    for (const k of new Set([...Object.keys(want), ...Object.keys(have)])) {
      compared++;
      if (!(k in have)) problems.push(`${selector} ${k}: in tokens.json, not in tokens.css`);
      else if (!(k in want)) problems.push(`${selector} ${k}: in tokens.css, missing from tokens.json`);
      else if (norm(have[k]) !== norm(want[k])) problems.push(`${selector} ${k}: tokens.css ${have[k]} ≠ tokens.json ${want[k]}`);
    }
  }
  // @property registrations: the animated set; initial values = initial sky + theme unless overridden.
  const registered = {};
  for (const m of sources.tokensCss.matchAll(/@property\s+--([\w-]+)\s*\{[^}]*initial-value:\s*([^;]+);/g)) registered[m[1]] = m[2].trim();
  const { animated } = tokens.interpolation;
  for (const k of new Set([...animated, ...Object.keys(registered)])) {
    compared++;
    const want = initialValue(tokens, k);
    if (!(k in registered)) problems.push(`@property --${k}: animated in tokens.json, not registered in tokens.css`);
    else if (!animated.includes(k)) problems.push(`@property --${k}: registered in tokens.css, not animated in tokens.json`);
    else if (norm(registered[k]) !== norm(want)) problems.push(`@property --${k}: initial ${registered[k]} ≠ ${want}`);
  }
  // Springs.
  const springSrc = sources.motionJs.slice(sources.motionJs.indexOf('const SPRINGS = {'));
  const springs = {};
  for (const m of springSrc.slice(0, springSrc.indexOf('};')).matchAll(/(\w+):\s*\[([\d.]+),\s*([\d.]+)\]/g)) springs[m[1]] = [Number(m[2]), Number(m[3])];
  for (const k of new Set([...Object.keys(springs), ...Object.keys(tokens.motion.springs)])) {
    compared++;
    const s = tokens.motion.springs[k];
    if (!s) problems.push(`spring ${k}: in motion.js, missing from tokens.json`);
    else if (!springs[k]) problems.push(`spring ${k}: in tokens.json, not in motion.js`);
    else if (s.response !== springs[k][0] || s.damping !== springs[k][1]) problems.push(`spring ${k}: motion.js ${springs[k]} ≠ ${s.response},${s.damping}`);
  }
  // Blur radii: same set of values as the backdrop-filter radii used by the design CSS.
  const radii = new Set([...sources.appCss.matchAll(/backdrop-filter:\s*blur\((\d+)px\)/g)].map((m) => Number(m[1])));
  const blur = new Set(Object.values(tokens.blur));
  compared++;
  if ([...radii].some((r) => !blur.has(r)) || [...blur].some((r) => !radii.has(r))) {
    problems.push(`blur radii: design css ${[...radii].sort((a, b) => a - b)} ≠ tokens.json ${[...blur].sort((a, b) => a - b)}`);
  }
  for (const p of checkBackdrop(tokens, sources.appCss)) { compared++; if (p) problems.push(p); }
  for (const p of checkSkyStarts(tokens, sources.coreJs)) { compared++; if (p) problems.push(p); }
  for (const p of checkContrast(tokens).results) { compared++; if (p) problems.push(p); }
  for (const p of checkTabBar(tokens)) { compared++; if (p) problems.push(p); }
  return { problems, compared };
}

/** Text tokens that sit on the sky and on glass (design/final 대비 표: ink 3종, accent-ink, 상태 색). */
export const CONTRAST_TEXT = ['ink', 'ink-2', 'ink-3', 'accent-ink', 'warn', 'danger', 'ok', 'group'];
export const CONTRAST_MIN = 4.5;

export function parseColor(css) {
  const s = String(css).trim();
  let m = /^#([0-9a-f]{6})$/i.exec(s);
  if (m) return [0, 2, 4].map((i) => parseInt(m[1].slice(i, i + 2), 16)).concat(1);
  m = /^rgba?\(\s*([\d.]+)\s*,\s*([\d.]+)\s*,\s*([\d.]+)\s*(?:,\s*([\d.]+)\s*)?\)$/i.exec(s);
  if (m) return [Number(m[1]), Number(m[2]), Number(m[3]), m[4] == null ? 1 : Number(m[4])];
  throw new Error(`unsupported colour ${css}`);
}

/** Source-over in sRGB (what the browser and Android draw): `top` with its alpha over an opaque `bottom`. */
export function over(top, bottom) {
  const a = top[3];
  return [0, 1, 2].map((i) => top[i] * a + bottom[i] * (1 - a)).concat(1);
}

export function contrast(a, b) {
  const lum = (c) => {
    const [r, g, bl] = c.slice(0, 3).map((v) => { const x = v / 255; return x <= 0.04045 ? x / 12.92 : ((x + 0.055) / 1.055) ** 2.4; });
    return 0.2126 * r + 0.7152 * g + 0.0722 * bl;
  };
  const [hi, lo] = [lum(a), lum(b)].sort((x, y) => y - x);
  return (hi + 0.05) / (lo + 0.05);
}

/**
 * L7 (P5 review): every text token of a stage's theme against that stage's sky — the four stops and the bottom glow at
 * full strength over s4 (worst case) — and against glass (blurred and solid, normal and strong) laid over each of them.
 * Always-dark is the night stage with the dark theme, so it is covered by night.
 */
export function checkContrast(tokens) {
  const results = [];
  let worst = { ratio: Infinity, label: '' };
  for (const [name, stage] of Object.entries(tokens.sky.stages)) {
    const colors = tokens.theme.themes[stage.theme].colors;
    const stops = ['s1', 's2', 's3', 's4'].map((k) => [k, parseColor(stage[k])]);
    const skies = [...stops, ['s4+glow', over(parseColor(stage.glow), parseColor(stage.s4))]];
    const backgrounds = [...skies];
    for (const glass of ['glass', 'glass-solid', 'glass-strong', 'glass-strong-solid']) {
      for (const [k, sky] of skies) backgrounds.push([`${glass} over ${k}`, over(parseColor(colors[glass]), sky)]);
    }
    for (const text of CONTRAST_TEXT) {
      for (const [where, bg] of backgrounds) {
        const ratio = contrast(over(parseColor(colors[text]), bg), bg);
        const label = `${name} (${stage.theme}) ${text} on ${where}`;
        if (ratio < worst.ratio) worst = { ratio, label };
        results.push(ratio < CONTRAST_MIN ? `contrast ${label}: ${ratio.toFixed(2)} < ${CONTRAST_MIN}` : null);
      }
    }
  }
  return { results, worst };
}

/** The tab bar's selection must show against the bar itself (2026-12-03: white seg-on on the white light bar hid it). */
export const TAB_ON_MIN = 1.25;

/**
 * The tab bar (css `.tabs`, `.tab`, `.tab-ind`) on every stage's sky, with blur and without (`bar`, `bar-solid`): the
 * unselected label (`tab-ink`) and the selected one (`ink` on `tab-on`) keep text contrast, and the selected tab's fill
 * (`tab-on`) differs from the bar by at least [TAB_ON_MIN].
 */
export function checkTabBar(tokens) {
  const results = [];
  for (const [name, stage] of Object.entries(tokens.sky.stages)) {
    const colors = tokens.theme.themes[stage.theme].colors;
    const skies = [...['s1', 's2', 's3', 's4'].map((k) => [k, parseColor(stage[k])]), ['s4+glow', over(parseColor(stage.glow), parseColor(stage.s4))]];
    for (const bar of ['bar', 'bar-solid']) {
      for (const [k, sky] of skies) {
        const bg = over(parseColor(colors[bar]), sky);
        const on = over(parseColor(colors['tab-on']), bg);
        const label = `${name} (${stage.theme}) tab bar (${bar} over ${k})`;
        const off = contrast(over(parseColor(colors['tab-ink']), bg), bg);
        const sel = contrast(over(parseColor(colors.ink), on), on);
        const fill = contrast(on, bg);
        results.push(off < CONTRAST_MIN ? `contrast ${label} tab-ink: ${off.toFixed(2)} < ${CONTRAST_MIN}` : null);
        results.push(sel < CONTRAST_MIN ? `contrast ${label} ink on tab-on: ${sel.toFixed(2)} < ${CONTRAST_MIN}` : null);
        results.push(fill < TAB_ON_MIN ? `contrast ${label} tab-on against the bar: ${fill.toFixed(2)} < ${TAB_ON_MIN}` : null);
      }
    }
  }
  return results;
}

const HHMM = /^([01][0-9]|2[0-3]):([0-5][0-9])$/;
const minutes = (hhmm) => { const m = HHMM.exec(hhmm); return m ? Number(m[1]) * 60 + Number(m[2]) : null; };

/**
 * The design's stage boundaries (js/core.js `LA.phaseOf(h)`): `if (h >= A && h < B) return 'stage'` lines and a final
 * `return 'stage'` for the rest of the day, which then starts where the last range ends.
 */
export function designSkyStarts(coreJs) {
  const at = coreJs.indexOf('LA.phaseOf = function');
  if (at < 0) throw new Error('design/final/js/core.js: LA.phaseOf not found');
  const body = coreJs.slice(at, coreJs.indexOf('};', at));
  const starts = {};
  let lastEnd = null;
  for (const m of body.matchAll(/if\s*\(h\s*>=\s*(\d+)\s*&&\s*h\s*<\s*(\d+)\)\s*return\s*'(\w+)'/g)) {
    starts[m[3]] = Number(m[1]) * 60;
    lastEnd = Math.max(lastEnd ?? 0, Number(m[2]) * 60);
  }
  const rest = [...body.matchAll(/^\s*return\s*'(\w+)'/gm)].pop();
  if (rest && lastEnd !== null) starts[rest[1]] = lastEnd;
  return starts;
}

/** Each sky stage's `from` (HH:mm): the design's start, unique, and the stages in time order are `order` (clockwise path). */
export function checkSkyStarts(tokens, coreJs) {
  const results = [];
  const stages = tokens.sky.stages;
  const design = designSkyStarts(coreJs);
  for (const name of new Set([...Object.keys(stages), ...Object.keys(design)])) {
    const from = stages[name]?.from;
    if (!(name in stages)) { results.push(`sky ${name}: a stage in core.js phaseOf, missing from tokens.json`); continue; }
    if (minutes(from) === null) { results.push(`sky ${name}: from ${JSON.stringify(from)} is not HH:mm`); continue; }
    if (!(name in design)) results.push(`sky ${name}: no start in core.js phaseOf`);
    else if (minutes(from) !== design[name]) results.push(`sky ${name}: core.js starts it at ${design[name] / 60}:00 ≠ tokens.json from ${from}`);
    else results.push(null);
  }
  const byTime = Object.keys(stages).filter((n) => minutes(stages[n].from) !== null).sort((a, b) => minutes(stages[a].from) - minutes(stages[b].from));
  if (new Set(byTime.map((n) => stages[n].from)).size !== byTime.length) results.push('sky: two stages start at the same time');
  const order = tokens.sky.order;
  const rotated = order.slice(order.indexOf(byTime[0])).concat(order.slice(0, order.indexOf(byTime[0])));
  results.push(byTime.length === order.length && rotated.join() === byTime.join() ? null : `sky: order ${order} is not the stages in time order ${byTime}`);
  return results;
}

/** CSS rules that blur their backdrop: selector → { blur px, saturate % (100 when absent) }. `none` is not a filter. */
export function backdropRules(css) {
  const out = {};
  for (const [selector, decls] of Object.entries(parseCss(css))) {
    const v = decls['backdrop-filter'];
    if (!v || v.trim() === 'none') continue;
    const blur = /blur\((\d+(?:\.\d+)?)px\)/.exec(v);
    const sat = /saturate\((\d+(?:\.\d+)?)%\)/.exec(v);
    out[selector] = { blur: blur ? Number(blur[1]) : null, saturate: sat ? Number(sat[1]) : 100, value: v };
  }
  return out;
}

/** L2: each backdrop role names the selectors that use it, and those rules use the role's radius and saturate(%). */
export function checkBackdrop(tokens, css) {
  const results = [];
  const rules = backdropRules(css);
  const roles = tokens.backdrop || {};
  const owner = {};
  for (const [role, r] of Object.entries(roles)) {
    if (!(r.blur in tokens.blur)) { results.push(`backdrop ${role}: blur ${r.blur} is not a blur token`); continue; }
    const want = { blur: tokens.blur[r.blur], saturate: r.saturate ?? 100 };
    for (const selector of r.selectors) {
      if (owner[selector]) results.push(`backdrop ${selector}: in both ${owner[selector]} and ${role}`);
      owner[selector] = role;
      const have = rules[selector];
      if (!have) results.push(`backdrop ${role} ${selector}: no backdrop-filter rule in design css`);
      else if (have.blur !== want.blur || have.saturate !== want.saturate) {
        results.push(`backdrop ${role} ${selector}: design css ${have.value} ≠ blur(${want.blur}px) saturate(${want.saturate}%)`);
      } else results.push(null);
    }
  }
  for (const selector of Object.keys(rules)) if (!owner[selector]) results.push(`backdrop ${selector}: design css blurs it, no role in tokens.json`);
  for (const k of Object.keys(tokens.blur)) if (!Object.values(roles).some((r) => r.blur === k)) results.push(`blur ${k}: no backdrop role uses it`);
  return results;
}

/** The orb index a group shows (tokens.json orb.fallback): the stored colour when valid, else from the group ID. */
export function orbIndex(color, groupId, size) {
  if (Number.isInteger(color) && color >= 0 && color < size) return color;
  const hex = groupId.replace(/[^0-9a-f]/gi, '').slice(-4) || '0';
  return parseInt(hex, 16) % size;
}

/** Group orbs (A6): the palette equals the design's social.js ORBS, and every example follows the fallback rule. */
export function checkOrb(tokens, socialJs) {
  const results = [];
  const m = socialJs.match(/const ORBS = (\[\[[^;]*\]\]);/);
  if (!m) return ['orb: design/final/js/social.js has no ORBS'];
  const design = JSON.parse(m[1].replace(/'/g, '"'));
  const palette = tokens.orb?.palette ?? [];
  if (JSON.stringify(design.map((o) => o.map((c) => c.toUpperCase()))) !== JSON.stringify(palette.map((o) => o.map((c) => c.toUpperCase())))) {
    results.push(`orb.palette ≠ social.js ORBS: ${JSON.stringify(design)}`);
  }
  for (const e of tokens.orb?.examples ?? []) {
    const got = orbIndex(e.color, e.groupId, palette.length);
    if (got !== e.index) results.push(`orb example ${e.groupId}/${e.color}: rule gives ${got}, tokens.json says ${e.index}`);
  }
  if (!(tokens.orb?.examples ?? []).length) results.push('orb: no examples');
  return results;
}

function main() {
  const tokens = JSON.parse(read('ui-contract/tokens.json'));
  const { problems, compared } = check(tokens, {
    tokensCss: read('design/final/css/tokens.css'),
    motionJs: read('design/final/js/motion.js'),
    appCss: read('design/final/css/app.css') + read('design/final/css/web.css'),
    coreJs: read('design/final/js/core.js'),
  });
  problems.push(...checkOrb(tokens, read('design/final/js/social.js')));
  if (problems.length) {
    problems.forEach((p) => console.error(p));
    console.error(`${problems.length} difference(s) between ui-contract/tokens.json and design/final`);
    process.exit(1);
  }
  const { worst } = checkContrast(tokens);
  console.log(`ui-contract/tokens.json matches design/final (${compared} values: tokens.css, motion.js springs, blur radii, sky starts, orb palette and rule, contrast ≥ ${CONTRAST_MIN} — lowest ${worst.ratio.toFixed(2)}: ${worst.label})`);
}

if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) main();
