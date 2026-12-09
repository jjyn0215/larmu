// Text contrast of each direction's colour tokens (WCAG 2.x). Usage: node design/web-v4/tools/contrast.mjs
import { existsSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const lin = (c) => { c /= 255; return c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4; };
const L = (hex) => { const n = parseInt(hex.slice(1), 16); return 0.2126 * lin(n >> 16) + 0.7152 * lin((n >> 8) & 255) + 0.0722 * lin(n & 255); };
const ratio = (a, b) => { const [x, y] = [L(a), L(b)].sort((p, q) => q - p); return (x + 0.05) / (y + 0.05); };
function vars(css, sel) {
  const m = css.match(new RegExp(sel.replace(/[[\]"=]/g, '\\$&') + '\\s*\\{([^}]*)\\}')); const o = {};
  for (const [, k, v] of m[1].matchAll(/--([\w-]+):\s*(#[0-9A-Fa-f]{6}|rgba\([^)]*\))/g)) o[k] = v; return o;
}
const hex = (r, g, b) => '#' + [r, g, b].map((x) => Math.round(x).toString(16).padStart(2, '0')).join('');
// a translucent token laid over an opaque colour, as the eye sees it
function over(top, base) {
  if (top.startsWith('#')) return top;
  const [r, g, b, a] = top.match(/[\d.]+/g).map(Number); const n = parseInt(base.slice(1), 16);
  return hex(r * a + (n >> 16) * (1 - a), g * a + ((n >> 8) & 255) * (1 - a), b * a + (n & 255) * (1 - a));
}
const PAIRS = {
  a: [['ink', 'bg'], ['ink2', 'bg'], ['ink3', 'bg'], ['ink3', 'sf'], ['sig', 'bg'], ['sig', 'sf'], ['on-sig', 'sig'], ['danger', 'bg']],
  b: [['ink', 's1'], ['ink', 's3'], ['ink2', 's1'], ['ink2', 's3'], ['ink3', 's1'], ['ink3', 's3'], ['link', 's1'], ['on-pri', 'pri-a'], ['on-pri', 'pri-b'], ['danger', 's1']],
  c: [['ink', 'panel'], ['ink2', 'panel'], ['ink3', 'panel'], ['ink3', 'bg'], ['ink3', 'hover'], ['acc', 'panel'], ['acc', 'acc-soft'], ['on-acc', 'acc'], ['danger', 'panel'], ['ok', 'panel'], ['warn', 'panel'], ['ink', 'g-coral-s'], ['ink2', 'g-violet-s']],
};
let bad = 0;
// B2 (tokens in b2/tokens.css): text on the glass panel composited over the sky's top, middle and bottom, text straight on
// the sky (sidebar), on the solid surface (popovers, sheets, fields), on tints laid over the panel (hover, selected, danger),
// on the inverse surface (toast, selected segment, tooltip), on the accent, and the ringing screen's plates over its sky.
{
  const css = readFileSync(join(root, 'b2', 'tokens.css'), 'utf8');
  for (const [theme, sel] of [['light', ':root, [data-theme="light"]'], ['dark', '[data-theme="dark"]']]) {
    const v = { ...vars(css, ':root, [data-theme="light"]'), ...(theme === 'dark' ? vars(css, sel) : {}) };
    const out = []; const add = (label, f, b) => { const r = ratio(f, b); if (r < 4.5) bad++; out.push([label, r]); };
    for (const sky of ['sky-1', 'sky-2', 'sky-3']) {
      const panel = over(v['surface-glass'], v[sky]);
      for (const f of ['text', 'text-2', 'text-3', 'text-link', 'danger', 'ok', 'warn']) add(`${f}/panel@${sky}`, v[f], panel);
      for (const f of ['text', 'text-2', 'text-3']) add(`${f}/${sky}`, v[f], v[sky]);
      for (const tint of ['surface-sunken', 'surface-pressed', 'surface-selected', 'surface-danger']) for (const f of ['text', 'text-2', 'text-3']) add(`${f}/${tint}@${sky}`, v[f], over(v[tint], panel));
    }
    for (const f of ['text', 'text-2', 'text-3', 'text-link', 'danger', 'ok', 'warn']) add(`${f}/solid`, v[f], v['surface-solid']);
    for (const f of ['text-inverse', 'text-inverse-link']) add(`${f}/inverse`, v[f], v['surface-inverse']);
    for (const b of ['accent-a', 'accent-b']) add(`on-accent/${b}`, v['on-accent'], v[b]);
    for (const s of ['ring-sky-1', 'ring-sky-2', 'ring-sky-3', 'ring-sky-4']) { add(`ring-ink/${s}`, v['ring-ink'], v[s]); add(`ring-ink/plate@${s}`, v['ring-ink'], over(v['ring-plate'], v[s])); }
    add('on-accent/ring-stop-3', v['on-accent'], v['ring-stop-3']);
    { // ringing at full dawn: the bottom band brightened by --dawn-1 at --dawn-max, and the sun's glow; only plated text sits there
      const a = parseFloat((css.match(/--dawn-max:\s*([\d.]+)/) || [0, '.35'])[1]); const [r, g, b] = [1, 3, 5].map((i) => parseInt(v['dawn-1'].slice(i, i + 2), 16));
      const lit = over(`rgba(${r}, ${g}, ${b}, ${a})`, v['ring-sky-4']);
      add('ring-ink/plate@dawn', v['ring-ink'], over(v['ring-plate'], lit)); add('ring-ink/plate@sun', v['ring-ink'], over(v['ring-plate'], v['sun-4']));
    }
    out.sort((p, q) => p[1] - q[1]);
    console.log(`B2 ${theme}: ${out.length} pairs, lowest: ${out.slice(0, 5).map(([l, r]) => `${l} ${r.toFixed(2)}${r < 4.5 ? ' (<4.5)' : ''}`).join(', ')}`);
  }
}
for (const d of ['a', 'b', 'c'].filter((x) => existsSync(join(root, x)))) { // a, b, c: web-v4-design branch only (U6)
  const css = readFileSync(join(root, d, 'style.css'), 'utf8');
  for (const [theme, sel] of [['light', ':root'], ['dark', '[data-theme="dark"]']]) {
    const v = { ...vars(css, ':root'), ...(theme === 'dark' ? vars(css, sel) : {}) };
    const out = PAIRS[d].map(([f, b]) => { const r = ratio(v[f], v[b]); if (r < 4.5) bad++; return `${f}/${b} ${r.toFixed(2)}${r < 4.5 ? ' (<4.5)' : ''}`; });
    console.log(`${d.toUpperCase()} ${theme}: ${out.join(', ')}`);
  }
}
console.log(bad ? `${bad} pair(s) under 4.5` : 'all pairs ≥ 4.5');
