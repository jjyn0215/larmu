#!/usr/bin/env node
// node --test (or plain node): ui-contract/b2-tokens.json against its design source and its contrast rules (web v4 plan 1.1,
// 6.1; V0, 2026-12-10).
//   design/web-v4/b2/tokens.css   every custom property of every block (shared, light, dark, reduced motion, by language)
//                                 equals the JSON, nothing on either side only (`omitted` is named with its reason)
//   design/web-v4/b2/*.css, .js   media and container queries use only the JSON's breakpoints
//   web/src/theme/lang.css        the fonts by language are the app's (docs/i18n-plan.md), for every language set in the
//                                 system's fonts (ui-contract/i18n/languages.json `font`)
//   ui-contract/tokens.json       one group colour per stored colour number (orb.palette)
//   contrast (WCAG 2.x)           text 4.5:1 on the glass panel over the sky's three stops, straight on the sky, on the tints
//                                 over the panel, on the solid and inverse surfaces, on the accent and the ringing screen's sky
//                                 and plates (design/web-v4/tools/contrast.mjs, 88 pairs a theme); focus rings 3:1 on every
//                                 ground they are drawn on; group colours 3:1 (non-text, WCAG 1.4.11) wherever an orb sits
import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('../../', import.meta.url));
const read = (p) => readFileSync(root + p, 'utf8');
export const B2 = JSON.parse(read('ui-contract/b2-tokens.json'));

/** Custom properties (and other declarations) per block, nested at-rules keyed `@media … | selector`. */
export function parseBlocks(css) {
  const text = css.replace(/\/\*[\s\S]*?\*\//g, '');
  const out = {}; const stack = []; let buf = '';
  for (const ch of text) {
    if (ch === '{') { stack.push(buf.trim().replace(/\s+/g, ' ')); buf = ''; }
    else if (ch === '}') {
      const sel = stack.pop();
      if (buf.includes(':')) {
        const d = (out[[...stack, sel].join(' | ')] ??= {});
        for (const decl of buf.split(';')) { const i = decl.indexOf(':'); if (i > 0) d[decl.slice(0, i).trim()] = decl.slice(i + 1).trim().replace(/\s+/g, ' '); }
      }
      buf = '';
    } else buf += ch;
  }
  return out;
}
const vars = (block = {}) => Object.fromEntries(Object.entries(block).filter(([k]) => k.startsWith('--')).map(([k, v]) => [k.slice(2), v]));

/* ---------- colour ---------- */
const lin = (c) => { c /= 255; return c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4; };
/** [r, g, b, a] of #RRGGBB or rgba(r, g, b, a). */
export function rgba(value) {
  const v = String(value).trim();
  if (/^#[0-9a-f]{6}$/i.test(v)) return [1, 3, 5].map((i) => parseInt(v.slice(i, i + 2), 16)).concat(1);
  const m = v.match(/^rgba?\(([^)]*)\)$/);
  if (!m) throw new Error(`not a colour: ${v}`);
  const [r, g, b, a = 1] = m[1].split(',').map(Number);
  return [r, g, b, a];
}
const luminance = ([r, g, b]) => 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b);
const hex = (c) => '#' + c.slice(0, 3).map((x) => Math.round(x).toString(16).padStart(2, '0')).join('').toUpperCase();
/** A colour laid over an opaque one, as the eye sees it. */
export const over = (top, base) => { const [r, g, b, a] = rgba(top); const n = rgba(base); return hex([r * a + n[0] * (1 - a), g * a + n[1] * (1 - a), b * a + n[2] * (1 - a)]); };
/**
 * WCAG contrast of an ink as it shows on its ground: a translucent ink is laid over the ground first (a clear ink is 1:1, not
 * its opaque colour's ratio). The ground must be opaque — a translucent one is laid over what is behind it by the caller.
 */
export const ratio = (ink, ground) => {
  const g = rgba(ground);
  if (g[3] !== 1) throw new Error(`the ground must be opaque (lay it over what is behind it first): ${ground}`);
  const [x, y] = [luminance(rgba(over(ink, ground))), luminance(g)].sort((p, q) => q - p);
  return (x + 0.05) / (y + 0.05);
};

/** Every colour as the theme resolves it (dark holds only what differs from light). */
export const theme = (name) => ({ ...B2.color.light, ...B2.effect, ...(name === 'dark' ? B2.color.dark : {}) });
const SKIES = ['sky-1', 'sky-2', 'sky-3'];
const TINTS = ['surface-sunken', 'surface-pressed', 'surface-selected', 'surface-danger'];

/** Text pairs (label, ink, ground) of design/web-v4/tools/contrast.mjs, each 4.5:1. */
export function textPairs(v) {
  const out = []; const add = (label, f, b) => out.push([label, f, b]);
  for (const sky of SKIES) {
    const panel = over(v['surface-glass'], v[sky]);
    for (const f of ['text', 'text-2', 'text-3', 'text-link', 'danger', 'ok', 'warn']) add(`${f}/panel@${sky}`, v[f], panel);
    for (const f of ['text', 'text-2', 'text-3']) add(`${f}/${sky}`, v[f], v[sky]);
    for (const tint of TINTS) for (const f of ['text', 'text-2', 'text-3']) add(`${f}/${tint}@${sky}`, v[f], over(v[tint], panel));
  }
  for (const f of ['text', 'text-2', 'text-3', 'text-link', 'danger', 'ok', 'warn']) add(`${f}/solid`, v[f], v['surface-solid']);
  for (const f of ['text-inverse', 'text-inverse-link']) add(`${f}/inverse`, v[f], v['surface-inverse']);
  for (const b of ['accent-a', 'accent-b']) add(`on-accent/${b}`, v['on-accent'], v[b]);
  for (const s of ['ring-sky-1', 'ring-sky-2', 'ring-sky-3', 'ring-sky-4']) { add(`ring-ink/${s}`, v['ring-ink'], v[s]); add(`ring-ink/plate@${s}`, v['ring-ink'], over(v['ring-plate'], v[s])); }
  add('on-accent/ring-stop-3', v['on-accent'], v['ring-stop-3']);
  // ringing at full dawn: the bottom band brightened by --dawn-1 at --dawn-max, and the sun's glow; only plated text sits there
  const [r, g, b] = rgba(v['dawn-1']);
  const lit = over(`rgba(${r}, ${g}, ${b}, ${v['dawn-max']})`, v['ring-sky-4']);
  add('ring-ink/plate@dawn', v['ring-ink'], over(v['ring-plate'], lit));
  add('ring-ink/plate@sun', v['ring-ink'], over(v['ring-plate'], v['sun-4']));
  return out;
}

/** The grounds the app's surfaces give a non-text mark: the sky (sidebar), the glass panel, the tints on it, the solid surface. */
function grounds(v) {
  const out = [];
  for (const sky of SKIES) {
    const panel = over(v['surface-glass'], v[sky]);
    out.push([sky, v[sky]], [`panel@${sky}`, panel], ...TINTS.map((t) => [`${t}@${sky}`, over(v[t], panel)]));
  }
  out.push(['solid', v['surface-solid']]);
  return out;
}

/** Focus rings (label, ring, ground) at 3:1: the theme's ring everywhere, the toast's and the ringing screen's on theirs. */
export function focusPairs(v) {
  const out = grounds(v).map(([g, bg]) => [`focus/${g}`, v.focus, bg]);
  out.push(['toast focus (text-inverse-link)/inverse', v['text-inverse-link'], v['surface-inverse']]);
  for (const s of ['ring-sky-1', 'ring-sky-2', 'ring-sky-3', 'ring-sky-4']) {
    out.push([`ringing focus (ring-ink)/${s}`, v['ring-ink'], v[s]], [`ringing focus (ring-ink)/plate@${s}`, v['ring-ink'], over(v['ring-plate'], v[s])]);
  }
  return out;
}

/** Group colours (and the personal ring) at 3:1 on every ground an orb, a ring or a star sits on. */
export const groupPairs = (v) => [...B2.groups.order, 'me'].flatMap((c) => grounds(v).map(([g, bg]) => [`group-${c}/${g}`, v[`group-${c}`], bg]));

const below = (pairs, min) => pairs.map(([l, f, b]) => [l, ratio(f, b)]).filter(([, r]) => r < min).map(([l, r]) => `${l} ${r.toFixed(2)}`);

/* ---------- tests ---------- */
const source = parseBlocks(read('design/web-v4/b2/tokens.css'));

test('contrast measures an ink as it shows: a translucent ink over its ground, a translucent ground refused', () => {
  assert.equal(ratio('rgba(27, 23, 51, 0)', '#FFFBFA'), 1); // a clear ink is no ink
  assert.equal(ratio('rgba(27, 23, 51, .5)', '#FFFFFF'), ratio(over('rgba(27, 23, 51, .5)', '#FFFFFF'), '#FFFFFF'));
  assert.ok(ratio('rgba(27, 23, 51, .5)', '#FFFFFF') < ratio('#1B1733', '#FFFFFF'));
  assert.equal(ratio('#1B1733', '#FFFFFF'), ratio('rgba(27, 23, 51, 1)', '#FFFFFF'));
  assert.throws(() => ratio('#1B1733', 'rgba(255, 255, 255, .74)'), /opaque/);
  // the rules catch it: a clear text, focus ring or group colour fails where the opaque one passes
  const light = theme('light');
  assert.deepEqual(below(textPairs(light), 4.5), []);
  assert.equal(below(textPairs({ ...light, text: 'rgba(27, 23, 51, 0)' }), 4.5).length, textPairs(light).filter(([l]) => l.startsWith('text/')).length);
  assert.ok(below(focusPairs({ ...light, focus: 'rgba(168, 65, 26, .2)' }), 3).length > 0);
  assert.ok(below(groupPairs({ ...light, 'group-teal': 'rgba(18, 140, 126, .3)' }), 3).length > 0);
});

test('the JSON is the design source: every custom property of every block, nothing on one side only', () => {
  const omitted = Object.keys(B2.omitted);
  const sharedJson = { ...B2.type, ...B2.space, ...B2.radius, ...B2.size, ...B2.motion };
  const shared = vars(source[':root']);
  for (const k of omitted) assert.ok(k in shared, `omitted ${k} is not in the source`);
  assert.deepEqual(sharedJson, Object.fromEntries(Object.entries(shared).filter(([k]) => !omitted.includes(k))));
  assert.deepEqual({ ...B2.color.light, ...B2.shadow.light, ...B2.effect }, vars(source[':root, [data-theme="light"]']));
  assert.deepEqual({ ...B2.color.dark, ...B2.shadow.dark }, vars(source['[data-theme="dark"]']));
  assert.deepEqual(B2.reduced, vars(source['@media (prefers-reduced-motion: reduce) | :root']));
  assert.deepEqual(B2.reduced, vars(source[':root.reduce-motion']));
  const byLang = Object.fromEntries(Object.entries(source).flatMap(([sel, d]) => { const m = sel.match(/^:root:lang\(([\w-]+)\)$/); return m ? [[m[1], vars(d)['font-sans']]] : []; }));
  assert.deepEqual(B2.fontByLanguage, byLang);
  const known = new Set([':root', ':root, [data-theme="light"]', '[data-theme="dark"]', '@media (prefers-reduced-motion: reduce) | :root', ':root.reduce-motion', ...Object.keys(byLang).map((l) => `:root:lang(${l})`)]);
  assert.deepEqual(Object.keys(source).filter((s) => !known.has(s)), [], 'a block the check does not compare');
  // one name, one group: a key in two groups would be written twice
  const groups = [B2.type, B2.space, B2.radius, B2.size, B2.motion, B2.color.light, B2.shadow.light, B2.effect].flatMap(Object.keys);
  assert.equal(new Set(groups).size, groups.length);
  for (const k of Object.keys({ ...B2.color.dark, ...B2.shadow.dark })) assert.ok(k in B2.color.light || k in B2.shadow.light, `dark ${k} has no light value`);
});

test('fonts by language: the system fonts the app uses (theme/lang.css) for every language set in them', () => {
  const system = JSON.parse(read('ui-contract/i18n/languages.json')).filter((l) => l.font === 'system').map((l) => l.id);
  assert.deepEqual(Object.keys(B2.fontByLanguage).sort(), system.sort());
  const lang = parseBlocks(read('web/src/theme/lang.css'));
  for (const id of system) {
    const block = Object.entries(lang).find(([sel]) => sel.split(',').map((s) => s.trim()).includes(`:root:lang(${id})`));
    assert.ok(block, `lang.css has no :root:lang(${id})`);
    assert.equal(B2.fontByLanguage[id], block[1]['--w-font'], id);
  }
  assert.doesNotMatch(B2.type['font-sans'], /Noto Sans JP/); // not downloaded (U4)
});

test('breakpoints: the design source\'s media and container queries and its compact test use only the JSON\'s', () => {
  const widths = new Set([...Object.values(B2.breakpoint), ...Object.values(B2.container)]);
  const dir = root + 'design/web-v4/b2/';
  let seen = 0;
  for (const f of readdirSync(dir).filter((x) => x.endsWith('.css') && x !== 'system.css')) { // system.css: the specimen page's own layout
    for (const m of read('design/web-v4/b2/' + f).matchAll(/\((min|max)-(width|height):\s*(\d+)px\)/g)) {
      const n = Number(m[3]); seen++;
      assert.ok(widths.has(m[1] === 'max' ? n + 1 : n) || widths.has(n), `${f}: ${m[0]}`);
    }
  }
  assert.ok(seen >= 6, `only ${seen} queries`);
  assert.match(read('design/web-v4/b2/components.js'), new RegExp(`innerWidth < ${B2.breakpoint.compact}\\b`));
});

test('one group colour per stored colour number, each with its highlight, in light and dark', () => {
  const palette = JSON.parse(read('ui-contract/tokens.json')).orb.palette;
  assert.equal(B2.groups.order.length, palette.length);
  for (const c of B2.groups.order) for (const k of [`group-${c}`, `group-${c}-hi`]) {
    assert.ok(k in B2.color.light, `light ${k}`);
    assert.ok(k in theme('dark'), `dark ${k}`);
  }
  assert.ok('group-me' in B2.color.light);
});

for (const name of ['light', 'dark']) {
  const v = theme(name);
  test(`${name}: text 4.5:1 on every ground it is set on (88 pairs)`, () => {
    const pairs = textPairs(v);
    assert.equal(pairs.length, 88);
    assert.deepEqual(below(pairs, 4.5), []);
  });
  test(`${name}: focus rings 3:1 on every ground they are drawn on`, () => {
    assert.deepEqual(below(focusPairs(v), 3), []);
  });
  test(`${name}: group colours and the personal ring 3:1 wherever an orb sits`, () => {
    assert.deepEqual(below(groupPairs(v), 3), []);
  });
}
