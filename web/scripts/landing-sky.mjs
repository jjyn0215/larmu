// The landing's sky (design/web-v3/landing-motion/claude3, user decision 2026-12-02): the app's own sky stages and text themes
// come from src/generated/tokens.css (`[data-sky]`, `[data-theme]`, gen-tokens-css.mjs). This adds what the landing needs on
// top, from the same ui-contract/tokens.json, into src/generated/landing-sky.css (written with tokens.css by
// gen-tokens-css.mjs, so `pnpm dev`, the build and the e2e server all have it):
// - `first-light`: dawn moved toward day the way the app interpolates its stages — the sky overhead first; the horizon (s4 and
//   the glow) only a little, since the dark theme's text must stay AA all the way down the screen, buttons included (Gemini
//   review 2026-12-02; scripts/landing-sky.test.mjs).
// - Dark (this browser pinned dark, or the system's dark with nothing pinned): every section under the night sky with the
//   dark theme's colours, like the app's "always dark" — in CSS, so the first frame is already right (public/scheme.js).
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

export const TOKENS_PATH = fileURLToPath(new URL('../../ui-contract/tokens.json', import.meta.url));
export const OUTPUT_PATH = fileURLToPath(new URL('../src/generated/landing-sky.css', import.meta.url));
export const FIRST_LIGHT = { s1: 0.16, s2: 0.16, s3: 0.16, s4: 0.03, glow: 0.06 };

export function parse(c) {
  c = c.trim();
  if (c.startsWith('#')) return [0, 2, 4].map((i) => parseInt(c.slice(1 + i, 3 + i), 16)).concat(1);
  const p = /rgba?\(([^)]+)\)/.exec(c)[1].split(',').map((s) => parseFloat(s));
  return [p[0], p[1], p[2], p.length > 3 ? p[3] : 1];
}
export const mix = (a, b, k) => a.map((v, i) => v + (b[i] - v) * k);
export const css = ([r, g, b, a]) => {
  const rgb = `${Math.round(r)} ${Math.round(g)} ${Math.round(b)}`;
  return a >= 0.999 ? `rgb(${rgb})` : `rgb(${rgb} / ${+a.toFixed(3)})`;
};

export function firstLight(tokens) {
  const { dawn, day } = tokens.sky.stages;
  const out = {};
  for (const k of ['s1', 's2', 's3', 's4', 'glow']) out[k] = mix(parse(dawn[k]), parse(day[k]), FIRST_LIGHT[k]);
  out.stars = dawn.stars + (day.stars - dawn.stars) * FIRST_LIGHT.s1;
  return out;
}

const block = (selector, decls) => `${selector} { ${decls.map(([k, v]) => `${k}: ${v};`).join(' ')} }`;

export function landingSkyCss(tokens = JSON.parse(readFileSync(TOKENS_PATH, 'utf8'))) {
  const first = firstLight(tokens);
  const night = tokens.sky.stages.night;
  const dark = tokens.theme.themes.dark;
  const stage = (s) => ['s1', 's2', 's3', 's4', 'glow', 'stars'].map((k) => [`--${k}`, typeof s[k] === 'string' ? s[k] : typeof s[k] === 'number' ? String(+s[k].toFixed(3)) : css(s[k])]);
  const theme = [['color-scheme', 'dark'], ...Object.entries(dark.colors).map(([k, v]) => [`--${k}`, v])];
  const DARK = [":root[data-scheme='dark'] .lp [data-sky]", ":root[data-scheme='dark'] .lp [data-theme]"];
  return [
    '/* Generated from ui-contract/tokens.json by web/scripts/landing-sky.mjs. */',
    block(".lp [data-sky='first-light']", stage(first)),
    block(`${DARK[0]}`, stage(night)),
    block(`${DARK[1]}`, theme),
    // The page itself in dark too (scrollbars, overscroll, form controls).
    block(":root[data-scheme='dark']", [['color-scheme', 'dark']]),
    `@media (prefers-color-scheme: dark) { ${block(":root:not([data-scheme='light']) .lp [data-sky]", stage(night))} ${block(":root:not([data-scheme='light']) .lp [data-theme]", theme)} ${block(":root:not([data-scheme='light'])", [['color-scheme', 'dark']])} }`,
    // The page behind the sky (overscroll), the brand mark's sun (the peach of the logo, the dark theme's accent) and the tab bar's blur.
    block(':root', [['--lp-root', night.s1], ['--lp-sun', dark.colors.accent], ['--lp-bar-blur', `${tokens.blur[tokens.backdrop.tabbar.blur]}px`], ['--lp-bar-saturate', `${tokens.backdrop.tabbar.saturate}%`]]),
  ].join('\n') + '\n';
}

export function writeLandingSkyCss(tokensPath = TOKENS_PATH, outputPath = OUTPUT_PATH) {
  const css = landingSkyCss(JSON.parse(readFileSync(tokensPath, 'utf8')));
  mkdirSync(dirname(outputPath), { recursive: true });
  writeFileSync(outputPath, css);
  return css;
}
