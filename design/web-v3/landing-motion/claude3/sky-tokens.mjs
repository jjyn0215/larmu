// The page's sky and text colours, read from the shared design tokens (ui-contract/tokens.json: sky.stages and
// theme.themes) at build time. Nothing here is a hand-picked colour: "first" (first light) is the app's own interpolation
// between two of its stages, the way the app animates s1..s4 from one stage to the next.
import { readFileSync } from 'node:fs';

export const TOKENS = new URL('../../../../ui-contract/tokens.json', import.meta.url);
/** The app's sky (stars and their mask) as drawn in design/final css/app.css `.sky::before`. */
export const APP_CSS = new URL('../../../final/css/app.css', import.meta.url);
/**
 * First light: dawn moved toward day, the horizon (s4 and the glow) further than the sky overhead, as a real sunrise
 * brightens from the bottom. The overhead stops stop where the dawn theme's ink-2 is still AA in the text band
 * (scripts/contrast.mjs).
 */
export const FIRST = { s1: 0.12, s2: 0.12, s3: 0.12, s4: 0.3, glow: 0.4 };

export function parse(c) {
  c = c.trim();
  if (c.startsWith('#')) {
    const h = c.slice(1);
    return [0, 2, 4].map((i) => parseInt(h.slice(i, i + 2), 16)).concat(1);
  }
  const m = c.match(/rgba?\(([^)]+)\)/);
  const p = m[1].split(',').map((s) => parseFloat(s));
  return [p[0], p[1], p[2], p.length > 3 ? p[3] : 1];
}
export const mix = (a, b, k) => a.map((v, i) => v + (b[i] - v) * k);
export const css = ([r, g, b, a]) => (a >= 0.999 ? `rgb(${Math.round(r)} ${Math.round(g)} ${Math.round(b)})` : `rgb(${Math.round(r)} ${Math.round(g)} ${Math.round(b)} / ${+a.toFixed(3)})`);

export function readSky() {
  const t = JSON.parse(readFileSync(TOKENS, 'utf8'));
  const st = t.sky.stages;
  const stage = (s) => ({ s1: parse(s.s1), s2: parse(s.s2), s3: parse(s.s3), s4: parse(s.s4), glow: parse(s.glow), stars: s.stars, theme: s.theme });
  const dawn = stage(st.dawn), day = stage(st.day);
  const first = { ...Object.fromEntries(['s1', 's2', 's3', 's4', 'glow'].map((k) => [k, mix(dawn[k], day[k], FIRST[k])])),
    stars: dawn.stars + (day.stars - dawn.stars) * FIRST.s1, theme: dawn.theme };
  return {
    stages: { night: stage(st.night), dawn, first, day },
    themes: t.theme.themes,
    blur: t.blur, backdrop: t.backdrop,
  };
}

/**
 * The app's stars as one small SVG instead of 14 radial gradients under a mask: same positions and sizes (read from
 * app.css), with the mask's fade baked into each star's opacity. Painting it is far cheaper (the gradients and the mask
 * cost the hero ~250ms of first paint in a CPU raster).
 */
export function starsSvg() {
  const app = readFileSync(APP_CSS, 'utf8');
  const rule = app.slice(app.indexOf('.sky::before'), app.indexOf('}', app.indexOf('.sky::before')));
  const m = rule.match(/mask-image:\s*radial-gradient\(([\d.]+)% ([\d.]+)% at ([\d.]+)% ([\d.]+)%, transparent ([\d.]+)%, #000 ([\d.]+)%\)/);
  const [rx, ry, mx, my, m0, m1] = m.slice(1).map(Number);
  const stars = [...rule.matchAll(/radial-gradient\(([\d.]+)px [\d.]+px at ([\d.]+)% ([\d.]+)%/g)].map((g) => g.slice(1).map(Number));
  const circles = stars.map(([size, x, y]) => {
    const d = Math.hypot((x - mx) / rx, (y - my) / ry);
    const a = Math.min(1, Math.max(0, (d - m0 / 100) / ((m1 - m0) / 100)));
    return a > 0.01 ? `<circle cx='${x}%' cy='${y}%' r='${size / 2}' fill-opacity='${+a.toFixed(2)}'/>` : '';
  }).join('');
  return `<svg xmlns='http://www.w3.org/2000/svg' width='100%' height='100%' fill='#fff'>${circles}</svg>`;
}

/** The CSS: one block per sky stage (data-sky) and per text tone (data-tone), plus the bar's glass. */
export function skyCss() {
  const { stages, themes, blur, backdrop } = readSky();
  const out = ['/* Generated from ui-contract/tokens.json by sky-tokens.mjs (sky.stages, theme.themes, blur, backdrop.tabbar). */'];
  const stageVars = (s) => `--s1: ${css(s.s1)}; --s2: ${css(s.s2)}; --s3: ${css(s.s3)}; --s4: ${css(s.s4)}; --glow: ${css(s.glow)}; --stars: ${+s.stars.toFixed(3)};`;
  for (const [name, s] of Object.entries(stages)) out.push(`[data-sky="${name}"] { ${stageVars(s)} }`);
  // "Always dark" (the header's moon button): every stage becomes night, as the app's skyOf() does.
  out.push(`:root[data-always-dark] [data-sky] { ${stageVars(stages.night)} }`);
  const tone = (c) => [
    `--text: ${c.ink}`, `--text-2: ${c['ink-2']}`, `--text-3: ${c['ink-3']}`, `--line: ${c.line}`, `--line-strong: ${c['line-strong']}`,
    `--chip: ${c.chip}`, `--solid: ${c.dismiss}`, `--on-solid: ${c['on-dismiss']}`, `--accent: ${c.accent}`, `--on-accent: ${c['on-accent']}`,
    `--focus: ${c.focus}`, `--bar-bg: ${c.bar}`, `--glass: ${c.glass}`, `--glass-hi: ${c['glass-hi']}`, `--hover: ${c.chip}`,
  ].join('; ') + ';';
  out.push(`:root, [data-tone="dark"], :root[data-always-dark] [data-tone] { ${tone(themes.dark.colors)} }`);
  out.push(`[data-tone="light"] { ${tone(themes.light.colors)} }`);
  out.push(`:root { --root-bg: ${css(stages.night.s1)}; --bar-blur: ${blur[backdrop.tabbar.blur]}px; --bar-sat: ${backdrop.tabbar.saturate}%; }`);
  out.push(`.sky-layer::before { background-image: url("data:image/svg+xml,${encodeURIComponent(starsSvg())}"); }`);
  return out.join('\n') + '\n';
}

/** Vite plugin: `import 'virtual:sky.css'`. */
export function skyTokens() {
  const id = 'virtual:sky.css';
  return {
    name: 'larmu-sky-tokens',
    resolveId(source) { return source === id ? '\0' + id : null; },
    load(source) {
      if (source !== '\0' + id) return null;
      this.addWatchFile(TOKENS.pathname);
      this.addWatchFile(APP_CSS.pathname);
      return skyCss();
    },
  };
}
