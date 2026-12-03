import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';

/*
 * Web v3 tokens (design/web-v3 1안): the web's own colours, type, space, shape and motion in theme/web.css. The accent and the
 * link come from the shared design; the pairs the pages use are held to WCAG AA (4.5:1 text, 3:1 controls and focus).
 */
const here = (p: string) => fileURLToPath(new URL(p, import.meta.url));
const css = readFileSync(here('./web.css'), 'utf8');
const tokens = JSON.parse(readFileSync(here('../../../ui-contract/tokens.json'), 'utf8')) as {
  theme: { themes: Record<'dark' | 'light', { colors: Record<string, string> }> };
};
/** The declarations of one block: the light set is the first `:root`, the dark ones the pinned and the system's blocks. */
const block = (start: string): string => {
  const at = css.indexOf(start);
  if (at < 0) throw new Error(`no ${start}`);
  return css.slice(at + start.length, css.indexOf('}', at));
};
const LIGHT = block(':root {');
const DARK = block(":root[data-scheme='dark'] {");
const DARK_SYSTEM = block(":root:not([data-scheme='light']) {");
const vars = (text: string) => Object.fromEntries([...text.matchAll(/--([\w-]+):\s*([^;]+);/g)].map((m) => [m[1], m[2].trim()]));
const role = (name: string, set = LIGHT): string => {
  const v = vars(set)[name];
  if (!v) throw new Error(`no --${name}`);
  return v;
};
const lum = (hex: string) => {
  const [r, g, b] = [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16) / 255).map((c) => (c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4));
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
};
const contrast = (a: string, b: string, set = LIGHT) => {
  const [x, y] = [lum(role(a, set)), lum(role(b, set))].sort((p, q) => q - p);
  return (x + 0.05) / (y + 0.05);
};
const SETS = [['light', LIGHT], ['dark', DARK]] as const;

describe('web v3 tokens', () => {
  it('the accent and the link are the shared design’s, so the brand stays one', () => {
    expect(role('w-accent')).toBe(tokens.theme.themes.dark.colors.accent);
    expect(role('w-link')).toBe(tokens.theme.themes.light.colors['accent-ink']);
  });

  it.each(SETS)('%s: text on every surface it sits on reads at 4.5:1 or more; controls, focus and states at 3:1 or more', (_name, set) => {
    for (const bg of ['w-page', 'w-surface', 'w-nav', 'w-selected', 'w-hover']) {
      for (const fg of ['w-text', 'w-text-2', 'w-link', 'w-ok', 'w-warn', 'w-error']) expect(contrast(fg, bg, set), `${fg} on ${bg}`).toBeGreaterThanOrEqual(4.5);
      for (const ui of ['w-control', 'w-focus', 'w-logo-ink']) expect(contrast(ui, bg, set), `${ui} on ${bg}`).toBeGreaterThanOrEqual(3);
    }
    expect(contrast('w-on-accent', 'w-accent', set)).toBeGreaterThanOrEqual(4.5);
    expect(contrast('w-on-accent', 'w-accent-hover', set)).toBeGreaterThanOrEqual(4.5);
    expect(contrast('w-on-error', 'w-error', set)).toBeGreaterThanOrEqual(4.5); // the solid danger button
    expect(contrast('w-error', 'w-error-tint', set)).toBeGreaterThanOrEqual(4.5); // an outlined one, hovered
    expect(contrast('w-toast-text', 'w-toast-bg', set)).toBeGreaterThanOrEqual(4.5);
    expect(contrast('w-toast-link', 'w-toast-bg', set)).toBeGreaterThanOrEqual(4.5);
    expect(contrast('w-logo-hand', 'w-logo-ink', set)).toBeGreaterThanOrEqual(3); // the bell's hands on its face
    // The nav's current page (web polish 2026-12-03): its words and icon, and the keyboard ring around it; no control sits on it.
    for (const fg of ['w-text', 'w-text-2', 'w-link']) expect(contrast(fg, 'w-nav-on', set), `${fg} on w-nav-on`).toBeGreaterThanOrEqual(4.5);
    expect(contrast('w-focus', 'w-nav-on', set)).toBeGreaterThanOrEqual(3);
  });

  it('light: the focus ring stands out around a focused accent button too', () => {
    expect(contrast('w-focus', 'w-accent')).toBeGreaterThanOrEqual(3);
  });

  it('dark (design/web-v3 대안 차콜): the system’s dark and the pinned dark are the same colours; the peach accent stays', () => {
    expect(vars(DARK_SYSTEM)).toEqual(vars(DARK));
    expect(Object.keys(vars(DARK)).sort()).toEqual(Object.keys(vars(LIGHT)).filter((k) => !/^w-(font|fs-|fw-|lh-|pad|section|max|hero|row|touch|peek|r-|dur|ease|move)/.test(k)).sort());
    expect(role('w-page', DARK)).toBe('#14171E');
    expect(role('w-surface', DARK)).toBe('#1A1E27');
    expect(role('w-text', DARK)).toBe('#F5F6F7');
    expect(role('w-accent', DARK)).toBe(role('w-accent'));
    expect(css).toMatch(/:root \{\n  color-scheme: light dark;/);
  });

  it('shape and motion: 8px controls, 12px boxes, 120–180ms; reduced motion keeps no travel', () => {
    expect(role('w-r-control')).toBe('8px');
    expect(role('w-r-box')).toBe('12px');
    for (const d of ['w-dur-in', 'w-dur-out']) expect(parseInt(role(d), 10)).toBeGreaterThanOrEqual(120);
    for (const d of ['w-dur-in', 'w-dur-out']) expect(parseInt(role(d), 10)).toBeLessThanOrEqual(180);
    expect(css).toMatch(/@media \(prefers-reduced-motion: reduce\) \{ :root \{ --w-move: 0px; \} \}/);
  });
});
