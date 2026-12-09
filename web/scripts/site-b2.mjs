// The web v4 B2 design system's tokens for the public site (design/landing-v4, user decision 2026-12-09): the landing and the
// policy pages take their bar, buttons, language picker, questions, footer, focus ring and scrollbars from B2. The values are
// B2's own (design/web-v4/b2/tokens.css at ce865c5e on the web-v4-design branch), copied here under a `--b2-` prefix so they
// cannot meet the app's tokens (generated/tokens.css has --focus, --danger, --scrim… of its own). ui-contract/tokens.json does
// not have B2 yet (it drives the app); when it does, this file goes and the site reads the generated tokens — the names stay
// B2's, only the prefix changes (web/src/site/landing/README.md “B2 디자인 시스템”).
//
// Written by gen-tokens-css.mjs into src/generated/site-b2.css: the light values on :root, the dark ones for a browser pinned
// dark and for the system's dark with nothing pinned (public/scheme.js sets data-scheme before the first paint).
import { mkdirSync, writeFileSync } from 'node:fs';
import { dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

export const OUTPUT_PATH = fileURLToPath(new URL('../src/generated/site-b2.css', import.meta.url));
export const B2_SOURCE = 'design/web-v4/b2/tokens.css (web-v4-design ce865c5e)';

/** Type, spacing, radii, sizes and motion: the same in light and dark. */
export const SHARED = {
  'fs-xs': '.75rem', 'fs-sm': '.8125rem', 'fs-md': '.875rem', 'fs-base': '1rem', 'fs-lg': '1.125rem', 'fs-xl': '1.25rem', 'fs-2xl': '1.5rem',
  'fw-regular': '400', 'fw-medium': '500', 'fw-semibold': '600', 'fw-bold': '700',
  'lh-none': '1', 'lh-tight': '1.15', 'lh-snug': '1.3', 'lh-base': '1.5',
  'ls-0': '0', 'ls-tight': '-.02em', 'ls-tighter': '-.04em',
  'sp-0': '0', 'sp-half': '4px', 'sp-1': '8px', 'sp-1h': '12px', 'sp-2': '16px', 'sp-3': '24px', 'sp-4': '32px', 'sp-5': '40px', 'sp-6': '48px', 'sp-8': '64px',
  'r-panel': '24px', r: '12px', 'r-sm': '8px', 'r-round': '50%', 'r-track': '9999px',
  hair: '1px', 'focus-w': '3px', 'focus-off': '2px', 'control-h': '40px', 'control-h-sm': '32px', 'control-h-lg': '48px', tap: '48px', icon: '20px',
  'pop-max-h': '320px', 'sheet-max-h': '80vh',
  'dur-fast': '120ms', dur: '180ms', 'dur-slow': '260ms',
  'ease-out': 'cubic-bezier(.2, .8, .2, 1)', 'ease-in': 'cubic-bezier(.4, 0, 1, 1)', 'ease-std': 'cubic-bezier(.4, 0, .2, 1)', move: '8px',
  'glass-blur': 'blur(24px) saturate(1.3)',
  'shadow-knob': '0 1px 4px rgba(0, 0, 0, .25)', 'shadow-accent': '0 8px 20px -10px rgba(255, 120, 80, .7)',
};
/** B2's reduced motion: durations to 1ms, no travel. */
export const REDUCED = { 'dur-fast': '1ms', dur: '1ms', 'dur-slow': '1ms', move: '0px' };

/** The colours the site uses, light (B2 :root) and dark (B2 [data-theme="dark"]). */
export const LIGHT = {
  'surface-glass': 'rgba(255, 255, 255, .74)', 'surface-solid': '#FFFBFA', 'surface-sunken': 'rgba(40, 32, 80, .05)', 'surface-pressed': 'rgba(40, 32, 80, .10)',
  'surface-selected': 'rgba(255, 148, 110, .16)', 'surface-inverse': '#1B1733',
  'border-glass': 'rgba(40, 32, 80, .10)', border: 'rgba(40, 32, 80, .12)', 'border-strong': 'rgba(40, 32, 80, .32)', 'glass-hi': 'rgba(255, 255, 255, .9)',
  text: '#1B1733', 'text-2': '#47425F', 'text-3': '#5C5779', 'text-inverse': '#FDF4EC', 'text-link': '#A8411A', 'text-disabled': '#8A86A3',
  'accent-a': '#FFBE98', 'accent-b': '#FF946E', 'on-accent': '#2B1406', focus: '#FF946E',
  danger: '#B3261E', ok: '#1C7148', scrim: 'rgba(27, 23, 51, .32)', 'scroll-thumb': 'rgba(40, 32, 80, .28)', 'sun-2': '#FFB48A', 'sky-1': '#FDF4EC',
  'shadow-panel': 'inset 0 1px 0 var(--b2-glass-hi), 0 24px 48px -32px rgba(20, 16, 60, .45)',
  'shadow-pop': '0 16px 40px -12px rgba(20, 16, 60, .32)', 'shadow-overlay': '0 24px 64px -16px rgba(10, 8, 40, .5)',
};
export const DARK = {
  'surface-glass': 'rgba(255, 255, 255, .06)', 'surface-solid': '#151A3C', 'surface-sunken': 'rgba(255, 255, 255, .05)', 'surface-pressed': 'rgba(255, 255, 255, .08)',
  'surface-selected': 'rgba(255, 156, 120, .12)', 'surface-inverse': '#F4F1FB',
  'border-glass': 'rgba(255, 255, 255, .10)', border: 'rgba(255, 255, 255, .11)', 'border-strong': 'rgba(255, 255, 255, .32)', 'glass-hi': 'rgba(255, 255, 255, .12)',
  text: '#F4F1FB', 'text-2': '#C6C3DC', 'text-3': '#ADAAC8', 'text-inverse': '#0B1030', 'text-link': '#FFB48A', 'text-disabled': '#6F6C8E',
  'accent-a': '#FFC4A0', 'accent-b': '#FF9C78', 'on-accent': '#2B1406', focus: '#FF9C78',
  danger: '#FF9A90', ok: '#7EDCA8', scrim: 'rgba(0, 0, 0, .55)', 'scroll-thumb': 'rgba(255, 255, 255, .24)', 'sun-2': '#FFB48A', 'sky-1': '#060A1E',
  'shadow-panel': 'inset 0 1px 0 var(--b2-glass-hi), 0 24px 48px -32px rgba(0, 0, 0, .6)',
  'shadow-pop': '0 16px 40px -12px rgba(0, 0, 0, .6)', 'shadow-overlay': '0 24px 64px -16px rgba(0, 0, 0, .7)',
};
/**
 * Where the site differs from B2 (README “B2와 다르게 한 것”): B2's light focus peach (#FF946E) is 2.2:1 on the light sky and on
 * white, under the 3:1 a focus indicator needs (WCAG 1.4.11); the light ring is B2's link colour instead (5.8:1 on the
 * brightest sky). Dark keeps B2's peach (8:1 and more on the night sky).
 */
export const LIGHT_OVERRIDES = { focus: LIGHT['text-link'] };
/**
 * The site's touch targets: every control 44 px or more at every width (e2e/responsive.spec.ts, W6), where B2's controls are 40
 * (`--control-h`). The site's controls take 44; the rest of B2's sizes stay.
 */
export const SHARED_OVERRIDES = { 'control-h': '44px' };

const decls = (map) => Object.entries(map).map(([k, v]) => `--b2-${k}: ${v};`).join(' ');

export function siteB2Css() {
  const light = { ...LIGHT, ...LIGHT_OVERRIDES };
  return [
    `/* Generated by web/scripts/site-b2.mjs from ${B2_SOURCE}. */`,
    `:root { color-scheme: light; ${decls({ ...SHARED, ...SHARED_OVERRIDES })} ${decls(light)} }`,
    `@media (prefers-reduced-motion: reduce) { :root { ${decls(REDUCED)} } }`,
    `:root[data-scheme='dark'] { color-scheme: dark; ${decls(DARK)} }`,
    `@media (prefers-color-scheme: dark) { :root:not([data-scheme='light']) { color-scheme: dark; ${decls(DARK)} } }`,
  ].join('\n') + '\n';
}

export function writeSiteB2Css(outputPath = OUTPUT_PATH) {
  const css = siteB2Css();
  mkdirSync(dirname(outputPath), { recursive: true });
  writeFileSync(outputPath, css);
  return css;
}
