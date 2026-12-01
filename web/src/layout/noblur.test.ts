import { readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';

/*
 * Web v3 (design/web-v3 1안 밝은 단색): every surface is a flat colour with a thin line — nothing blurs what is behind it, no
 * sky is painted, and only menus, the peek and dialogs cast a shadow (--w-lift).
 */
const src = fileURLToPath(new URL('..', import.meta.url));
const sheets = (dir: string): string[] => readdirSync(dir, { withFileTypes: true }).flatMap((e) =>
  e.isDirectory() ? (e.name === 'generated' ? [] : sheets(join(dir, e.name))) : e.name.endsWith('.css') ? [join(dir, e.name)] : []);

describe('flat surfaces', () => {
  it('no stylesheet blurs, paints the sky or reads the theme switch', () => {
    const files = sheets(src);
    expect(files.length).toBeGreaterThan(5);
    for (const f of files) {
      const css = readFileSync(f, 'utf8');
      expect(css, f).not.toMatch(/backdrop-filter:\s*blur|\.sky\b|data-noblur|data-theme|data-sky|var\(--s[1-4]\)/);
    }
  });
});
