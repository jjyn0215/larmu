import { existsSync, readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';

/*
 * W6 Pretendard subsets: the author's dynamic-subset files of PretendardVariable 1.3.9 (unmodified, OFL), each with its
 * unicode-range, so a page downloads only the slices its text uses instead of the whole 2 MB font.
 */
const here = (p: string) => fileURLToPath(new URL(p, import.meta.url));
const css = readFileSync(here('./pretendard.css'), 'utf8');
const faces = [...css.matchAll(/@font-face\s*\{([^}]*)\}/g)].map((m) => m[1]);
const ranges = faces.flatMap((f) => /unicode-range:\s*([^;]+);/.exec(f)![1].split(',').map((r) => {
  const [a, b] = r.trim().slice(2).split('-');
  return [parseInt(a, 16), parseInt(b ?? a, 16)] as const;
}));
const covered = (c: number) => ranges.some(([a, b]) => a <= c && c <= b);

describe('W6 Pretendard as unicode-range slices', () => {
  it('92 faces of one family and weight range, each file in public/fonts and nothing else loaded from elsewhere', () => {
    expect(faces).toHaveLength(92);
    for (const f of faces) {
      expect(f).toContain("font-family: 'PretendardV'");
      expect(f).toContain('font-weight: 45 920');
      expect(f).toContain('font-display: swap');
      const url = /src: url\('([^']+)'\) format\('woff2'\);/.exec(f)![1];
      expect(url).toMatch(/^\/fonts\/pretendard\/PretendardVariable\.subset\.\d+\.woff2$/);
      expect(existsSync(here(`../../public${url}`))).toBe(true);
    }
  });

  it('every Hangul syllable, Latin letter and digit has a slice (no fallback font inside a word)', () => {
    for (let c = 0xac00; c <= 0xd7a3; c++) if (!covered(c)) throw new Error(`U+${c.toString(16)} has no slice`);
    for (const ch of 'AZaz09·…‘’“”') expect(covered(ch.codePointAt(0)!)).toBe(true);
  });

  it('the whole font file is gone (nothing preloads 2 MB any more)', () => {
    expect(existsSync(here('../../public/fonts/PretendardVariable.woff2'))).toBe(false);
    expect(readFileSync(here('../../index.html'), 'utf8')).not.toContain('PretendardVariable.woff2');
  });
});
