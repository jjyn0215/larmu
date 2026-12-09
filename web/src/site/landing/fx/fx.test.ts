import { describe, expect, it } from 'vitest';
import { FX, fxHref, parseFx } from './fx';
import { lineBreaks } from './lines';
import { reel } from './roll';

/* The landing's text effects experiment (fx/): the switches, the pieces each effect computes, and its colours' contrast. */
describe('fx switches', () => {
  it('?fx= names the effects in FX’s order; all, none, unknown names', () => {
    expect(FX.map((f) => f.name)).toEqual(['lines', 'roll']);
    expect(parseFx(null)).toEqual([]);
    expect(parseFx('')).toEqual([]);
    expect(parseFx('roll,lines,nope')).toEqual(['lines', 'roll']);
    expect(parseFx('all')).toEqual(FX.map((f) => f.name));
  });
  it('a new list keeps the other parameters and reads plainly', () => {
    expect(fxHref('http://x.test/ja/?mock=out&fx=lines#faq', ['ink', 'roll'])).toBe('/ja/?mock=out&fx=ink,roll#faq');
    expect(fxHref('http://x.test/', [])).toBe('/?fx=');
  });
});

describe('fx pieces', () => {
  it('lines: characters grouped by the top of their boxes', () => {
    expect(lineBreaks([10, 10, 10, 50, 50, 90])).toEqual([[0, 3], [3, 5], [5, 6]]);
    expect(lineBreaks([10, 11, 10.5])).toEqual([[0, 3]]); // sub-pixel differences are one line
  });
  it('roll: a full turn and on to the digit', () => {
    expect(reel(7)).toEqual([0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 0, 1, 2, 3, 4, 5, 6, 7]);
    expect(reel(0).at(-1)).toBe(0);
    expect(reel(0)).toHaveLength(11);
  });
});

