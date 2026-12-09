// The web v4 B2 design system's tokens (web v4 plan 1.1, decisions U2 and U3, 2026-12-10): ui-contract/b2-tokens.json, the
// product's copy of design/web-v4/b2/tokens.css (ui-contract/scripts/check-b2-tokens.mjs keeps the two equal), written as
// `--b2-<name>` custom properties into src/generated/b2.css. The prefix keeps them apart from the app's own tokens
// (generated/tokens.css has --focus, --danger, --scrim… of its own) while both live in one document (V2–V8); the web v4 app
// reads it (ds/ds.css).
//
// The public site reads a subset (src/generated/b2-site.css, web v4 V1): only the tokens its stylesheets and scripts name
// (src/site/**, src/ds/b2-base.css, the landing's generated sky) and those they refer to, so the landing's first stylesheet
// does not carry the app's ringing, group and skeleton colours (about 1.1 KB gzip less per page, measured on the V1 build).
//
// Light on :root, dark where the page is pinned dark (`data-scheme`, public/scheme.js and theme/schemeCore.ts) and for the
// system's dark with nothing pinned; Japanese and Chinese set text in the system's fonts; reduced motion from the system
// setting and from `.reduce-motion` on <html>. Written by gen-tokens-css.mjs.
import { mkdirSync, readdirSync, readFileSync, statSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { landingSkyCss } from './landing-sky.mjs';

export const B2_TOKENS_PATH = fileURLToPath(new URL('../../ui-contract/b2-tokens.json', import.meta.url));
export const OUTPUT_PATH = fileURLToPath(new URL('../src/generated/b2.css', import.meta.url));
export const SITE_OUTPUT_PATH = fileURLToPath(new URL('../src/generated/b2-site.css', import.meta.url));
const SRC = fileURLToPath(new URL('../src/', import.meta.url));
export const PREFIX = 'b2';

export const readB2Tokens = (path = B2_TOKENS_PATH) => JSON.parse(readFileSync(path, 'utf8'));
export const B2 = readB2Tokens();

/** The same in light and dark: type, spacing, radii, sizes, motion and the glass. */
export const shared = (t = B2) => ({ ...t.type, ...t.space, ...t.radius, ...t.size, ...t.motion, ...t.effect });
/** Every colour and shadow as the light theme resolves it. */
export const light = (t = B2) => ({ ...t.color.light, ...t.shadow.light });
/** Every colour and shadow as the dark theme resolves it (dark holds only what differs). */
export const dark = (t = B2) => ({ ...light(t), ...t.color.dark, ...t.shadow.dark });
/** What dark sets over light: the declarations of the dark blocks. */
const darkOnly = (t) => ({ ...t.color.dark, ...t.shadow.dark });

export const LIGHT = light();
export const DARK = dark();

/** A token value with its references to other tokens prefixed too (`var(--glass-hi)` → `var(--b2-glass-hi)`). */
export const prefixed = (value) => String(value).replace(/var\(--/g, `var(--${PREFIX}-`);
const decls = (map, indent = '  ') => Object.entries(map).map(([k, v]) => `${indent}--${PREFIX}-${k}: ${prefixed(v)};`);
const block = (selector, lines) => `${selector} {\n${lines.join('\n')}\n}`;

export function b2Css(t = B2) {
  const dk = ['  color-scheme: dark;', ...decls(darkOnly(t))];
  return [
    '/* Generated from ui-contract/b2-tokens.json by web/scripts/b2-tokens.mjs. Do not edit. */',
    block(':root', ['  color-scheme: light;', ...decls(shared(t)), ...decls(light(t))]),
    ...Object.entries(t.fontByLanguage).map(([lang, font]) => `:root:lang(${lang}) { --${PREFIX}-font-sans: ${font}; }`),
    `@media (prefers-reduced-motion: reduce) {\n${block('  :root', decls(t.reduced, '    ')).replace(/\n\}$/, '\n  }')}\n}`,
    block(':root.reduce-motion', decls(t.reduced)),
    block(":root[data-scheme='dark']", dk),
    `@media (prefers-color-scheme: dark) {\n${block("  :root:not([data-scheme='light'])", dk.map((l) => `  ${l}`)).replace(/\n\}$/, '\n  }')}\n}`,
  ].join('\n') + '\n';
}

/** The token names [text] refers to as `var(--b2-…)`. */
export const namesIn = (text) => new Set([...String(text).matchAll(/var\(\s*--b2-([\w-]+)/g)].map((m) => m[1])); // `var( --b2-x )` too

/** What the public site's stylesheets and scripts name: everything under src/site, the shared B2 rules, the landing's sky. */
export function siteSources(src = SRC) {
  const out = [];
  const walk = (p) => {
    if (statSync(p).isDirectory()) for (const f of readdirSync(p).sort()) walk(join(p, f));
    else if (/\.(css|ts)$/.test(p) && !/\.test\.ts$/.test(p)) out.push(readFileSync(p, 'utf8'));
  };
  walk(join(src, 'site'));
  out.push(readFileSync(join(src, 'ds/b2-base.css'), 'utf8'), landingSkyCss());
  return out.join('\n');
}

/** [t] with only the tokens [names] holds and the ones their values refer to (a shadow reads --glass-hi…). */
export function subset(t, names) {
  const keep = new Set(names);
  const sets = [shared(t), light(t), dark(t), t.reduced];
  const refs = (k) => namesIn(sets.map((o) => prefixed(o[k] ?? '')).join(' '));
  for (let grew = true; grew;) {
    grew = false;
    for (const k of [...keep]) for (const ref of refs(k)) if (!keep.has(ref)) { keep.add(ref); grew = true; }
  }
  const pick = (o) => Object.fromEntries(Object.entries(o).filter(([k]) => keep.has(k)));
  return {
    ...t, type: pick(t.type), space: pick(t.space), radius: pick(t.radius), size: pick(t.size), motion: pick(t.motion), effect: pick(t.effect),
    reduced: pick(t.reduced), color: { light: pick(t.color.light), dark: pick(t.color.dark) }, shadow: { light: pick(t.shadow.light), dark: pick(t.shadow.dark) },
    fontByLanguage: keep.has('font-sans') ? t.fontByLanguage : {},
  };
}

export const siteTokens = (t = B2, sources = siteSources()) => subset(t, namesIn(sources));

export function writeB2SiteCss(outputPath = SITE_OUTPUT_PATH, t = siteTokens()) {
  return writeB2Css(outputPath, t);
}

export function writeB2Css(outputPath = OUTPUT_PATH, t = B2) {
  const css = b2Css(t);
  mkdirSync(dirname(outputPath), { recursive: true });
  writeFileSync(outputPath, css);
  return css;
}
