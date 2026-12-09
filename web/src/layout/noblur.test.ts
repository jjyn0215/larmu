import { readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';

/*
 * Web v3 (design/web-v3 1안 밝은 단색): every surface is a flat colour with a thin line — nothing blurs what is behind it, no
 * sky is painted, and only menus, the peek and dialogs cast a shadow (--w-lift). The landing is the exception (user decision
 * 2026-12-02, design/web-v3/landing-motion/claude3): it is drawn on the app's sky under the app's glass bar (site/landing/).
 * So is web v4 (user decision 2026-12-09, docs/web-v4-plan.md): B2's sky and its one glass level are in src/ds, loaded only by
 * the v4 screens.
 */
const src = fileURLToPath(new URL('..', import.meta.url));
const LANDING = join(src, 'site', 'landing');
const V4 = join(src, 'ds');
const sheets = (dir: string): string[] => readdirSync(dir, { withFileTypes: true }).flatMap((e) =>
  e.isDirectory() ? (e.name === 'generated' || join(dir, e.name) === LANDING || join(dir, e.name) === V4 ? [] : sheets(join(dir, e.name))) : e.name.endsWith('.css') ? [join(dir, e.name)] : []);

describe('flat surfaces', () => {
  it('no stylesheet blurs, paints the sky or reads the theme switch', () => {
    const files = sheets(src);
    expect(files.length).toBeGreaterThan(5);
    expect(files.some((f) => f.endsWith(join('site', 'site.css')))).toBe(true); // the policy pages stay flat
    for (const f of files) {
      const css = readFileSync(f, 'utf8');
      expect(css, f).not.toMatch(/backdrop-filter:\s*blur|\.sky\b|data-noblur|data-theme|data-sky|var\(--s[1-4]\)/);
    }
  });
});
