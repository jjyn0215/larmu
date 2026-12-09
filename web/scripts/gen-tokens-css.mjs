#!/usr/bin/env node
// Build-time CSS variables from the shared UI contract (m4-m5-plan P4): ui-contract/tokens.json → src/generated/tokens.css.
// Strings are not generated: the web imports ui-contract/i18n/strings.json (key → { ko, en }) directly.
// Host attributes (P6 sets them from the same sky/theme decision as Android): data-sky = night|dawn|day|dusk,
// data-theme = dark|light, data-noblur = 1 on an ancestor (or the host) swaps glass tokens for solid fallbacks.
// Springs become --ease-<name>: linear(…) and --dur-<name> with the design motion engine's sampling (design/final/js/motion.js);
// browsers without CSS linear() get the engine's two fallback curves instead (W6).
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { writeLandingSkyCss } from './landing-sky.mjs';
import { writeB2Css, writeB2SiteCss } from './b2-tokens.mjs';

export const TOKENS_PATH = fileURLToPath(new URL('../../ui-contract/tokens.json', import.meta.url));
export const OUTPUT_PATH = fileURLToPath(new URL('../src/generated/tokens.css', import.meta.url));

/** Damped spring sampled at 1/240 s until it stays within ±0.2% for 0.1 s, then 60 points/s as CSS linear() (motion.js). */
export function spring(response, damping) {
  const w0 = (2 * Math.PI) / response;
  const z = Math.min(damping, 1);
  const f = (t) => {
    if (z < 1) {
      const wd = w0 * Math.sqrt(1 - z * z);
      return 1 - Math.exp(-z * w0 * t) * (Math.cos(wd * t) + ((z * w0) / wd) * Math.sin(wd * t));
    }
    return 1 - Math.exp(-w0 * t) * (1 + w0 * t);
  };
  const dt = 1 / 240;
  let dur = 2.5, calm = 0;
  for (let t = 0; t < 2.5; t += dt) {
    if (Math.abs(1 - f(t)) < 0.002) { if (++calm > 24) { dur = t - 24 * dt; break; } } else calm = 0;
  }
  const n = Math.max(24, Math.round(dur * 60));
  const pts = [];
  for (let i = 0; i <= n; i++) pts.push(i === n ? 1 : +f((dur * i) / n).toFixed(4));
  return { easing: 'linear(' + pts.join(', ') + ')', duration: Math.round(dur * 1000) };
}

const GENERIC = new Set(['system-ui', '-apple-system', 'sans-serif', 'serif', 'monospace']);
const family = (name) => (GENERIC.has(name) ? name : `'${name}'`);
const px = (n) => `${n}px`;
const block = (selector, decls) => `${selector} {\n${decls.map(([k, v]) => `  ${k}: ${v};`).join('\n')}\n}\n`;

export function generateCss(t) {
  // Registered so the sky and ink can be interpolated (WAAPI/transitions) along the clockwise path.
  const { animated, initial } = t.interpolation;
  const initialSky = t.sky.stages[initial.sky];
  const initialTheme = t.theme.themes[initial.theme].colors;
  const registered = animated.map((k) => {
    const value = k in initial ? initial[k] : k in initialSky ? initialSky[k] : initialTheme[k];
    return `@property --${k} { syntax: '${typeof value === 'number' ? '<number>' : '<color>'}'; inherits: true; initial-value: ${value}; }\n`;
  });
  const out = ['/* Generated from ui-contract/tokens.json by web/scripts/gen-tokens-css.mjs. Do not edit. */\n', registered.join('')];

  const root = [['--font', t.typography.font.map(family).join(', ')]];
  for (const [k, v] of Object.entries(t.typography.size)) root.push([`--${k}`, v.maxPx == null ? `${v.rem}rem` : `min(${v.rem}rem, ${v.maxPx}px)`]);
  for (const [k, v] of Object.entries(t.typography.weight)) root.push([`--${k}`, String(v)]);
  for (const group of [t.spacing, t.radius, t.size, t.blur]) for (const [k, v] of Object.entries(group)) root.push([`--${k}`, px(v)]);
  for (const [k, v] of Object.entries(t.motion.easing)) root.push([`--${k}`, `cubic-bezier(${v.join(', ')})`]);
  for (const [k, s] of Object.entries(t.motion.springs)) {
    const { easing, duration } = spring(s.response, s.damping);
    root.push([`--ease-${k}`, easing], [`--dur-${k}`, `${duration}ms`]);
  }
  out.push(block(':root', root));
  // Without linear() (Safari < 17.2, Firefox < 112) a var() holding it is invalid where used — transitions lose their curve and
  // animation shorthands drop entirely. motion.js falls back to cubic-bezier: a little overshoot below damping 0.9, else none.
  const fallback = Object.entries(t.motion.springs).map(([k, s]) => [`--ease-${k}`,
    Math.min(s.damping, 1) < 0.9 ? 'cubic-bezier(.3, 1.3, .5, 1)' : 'cubic-bezier(.2, .9, .3, 1)']);
  out.push(`@supports not (transition-timing-function: linear(0, 1)) {\n${block(':root', fallback).trimEnd()}\n}\n`);

  for (const [name, s] of Object.entries(t.sky.stages)) {
    out.push(block(`[data-sky='${name}']`, ['s1', 's2', 's3', 's4', 'glow', 'stars'].map((k) => [`--${k}`, String(s[k])])));
  }
  for (const [name, th] of Object.entries(t.theme.themes)) {
    const decls = [['color-scheme', name]];
    for (const [k, v] of Object.entries(th.colors)) decls.push([`--${k}`, v]);
    for (const [k, v] of Object.entries(th.shadows)) decls.push([`--${k}`, `0 ${v.y}px ${v.blur}px ${v.color}`]);
    out.push(block(`[data-theme='${name}']`, decls));
  }
  out.push(block("[data-noblur='1'] [data-theme], [data-noblur='1'][data-theme]",
    Object.entries(t.theme.noBlur).map(([k, v]) => [`--${k}`, `var(--${v})`])));
  return out.join('\n');
}

export function writeTokensCss(tokensPath = TOKENS_PATH, outputPath = OUTPUT_PATH) {
  const css = generateCss(JSON.parse(readFileSync(tokensPath, 'utf8')));
  mkdirSync(dirname(outputPath), { recursive: true });
  writeFileSync(outputPath, css);
  return css;
}

if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) {
  const css = writeTokensCss();
  console.log(`gen-tokens-css: ${css.match(/^\s+--[\w-]+:/gm).length} custom properties → src/generated/tokens.css`);
  // The web v4 B2 tokens (ui-contract/b2-tokens.json, b2-tokens.mjs: the public site now, the v4 app later) and the landing's
  // sky (the morning sky, dark as night: landing-sky.mjs).
  writeB2Css();
  writeB2SiteCss();
  writeLandingSkyCss();
  console.log('gen-tokens-css: B2 tokens (all, and the site\'s subset) and the landing sky → src/generated/b2.css, b2-site.css, landing-sky.css');
}
