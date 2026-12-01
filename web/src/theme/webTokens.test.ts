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
const role = (name: string): string => {
  const m = new RegExp(`--${name}:\\s*([^;]+);`).exec(css);
  if (!m) throw new Error(`no --${name}`);
  return m[1].trim();
};
const lum = (hex: string) => {
  const [r, g, b] = [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16) / 255).map((c) => (c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4));
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
};
const contrast = (a: string, b: string) => {
  const [x, y] = [lum(role(a)), lum(role(b))].sort((p, q) => q - p);
  return (x + 0.05) / (y + 0.05);
};

describe('web v3 tokens', () => {
  it('the accent and the link are the shared design’s, so the brand stays one', () => {
    expect(role('w-accent')).toBe(tokens.theme.themes.dark.colors.accent);
    expect(role('w-link')).toBe(tokens.theme.themes.light.colors['accent-ink']);
  });

  it('text on every surface it sits on reads at 4.5:1 or more; controls, focus and states at 3:1 or more', () => {
    for (const bg of ['w-page', 'w-surface', 'w-nav', 'w-selected', 'w-hover']) {
      for (const fg of ['w-text', 'w-text-2', 'w-link', 'w-ok', 'w-warn', 'w-error']) expect(contrast(fg, bg), `${fg} on ${bg}`).toBeGreaterThanOrEqual(4.5);
      for (const ui of ['w-control', 'w-focus']) expect(contrast(ui, bg), `${ui} on ${bg}`).toBeGreaterThanOrEqual(3);
    }
    expect(contrast('w-on-accent', 'w-accent')).toBeGreaterThanOrEqual(4.5);
    expect(contrast('w-on-accent', 'w-accent-hover')).toBeGreaterThanOrEqual(4.5);
    expect(contrast('w-focus', 'w-accent')).toBeGreaterThanOrEqual(3); // the ring around a focused accent button
  });

  it('shape and motion: 8px controls, 12px boxes, 120–180ms; reduced motion keeps no travel', () => {
    expect(role('w-r-control')).toBe('8px');
    expect(role('w-r-box')).toBe('12px');
    for (const d of ['w-dur-in', 'w-dur-out']) expect(parseInt(role(d), 10)).toBeGreaterThanOrEqual(120);
    for (const d of ['w-dur-in', 'w-dur-out']) expect(parseInt(role(d), 10)).toBeLessThanOrEqual(180);
    expect(css).toMatch(/@media \(prefers-reduced-motion: reduce\) \{ :root \{ --w-move: 0px; \} \}/);
  });
});
