import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';

/*
 * “Reduce transparency” / no blur (data-noblur='1'): every shell surface that blurs what is behind it is in the list that turns
 * the blur off (theme/base.css), or that setting would leave it blurred (Gemini review of web v2 step 1: the top bar was not).
 */
describe('shell surfaces honour data-noblur', () => {
  it('every class of layout.css that blurs is in base.css\'s no-blur list', () => {
    const layout = readFileSync(new URL('./layout.css', import.meta.url), 'utf8');
    const base = readFileSync(new URL('../theme/base.css', import.meta.url), 'utf8');
    const list = /\[data-noblur='1'\] :is\(([^)]*)\)/.exec(base)![1].split(',').map((c) => c.trim());
    const blurred = [...layout.matchAll(/(^|\n)([^{}\n][^{}]*)\{[^}]*backdrop-filter: blur/g)]
      .flatMap((m) => m[2].split(',').map((sel) => /\.([\w-]+)\s*$/.exec(sel.trim())?.[0]).filter((c): c is string => !!c));
    expect(blurred.length).toBeGreaterThan(0);
    expect(blurred.filter((c) => !list.includes(c))).toEqual([]);
  });
});
