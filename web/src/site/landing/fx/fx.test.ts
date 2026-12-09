import { describe, expect, it } from 'vitest';
import { FX, fxHref, parseFx } from './fx';

/* The landing's text effects experiment (fx/): the switches, the pieces each effect computes, and its colours' contrast. */
describe('fx switches', () => {
  it('?fx= names the effects in FX’s order; all, none, unknown names', () => {
    expect(FX.map((f) => f.name)).toEqual([]);
    expect(parseFx(null)).toEqual([]);
    expect(parseFx('')).toEqual([]);
    expect(parseFx('roll,lines,nope')).toEqual([]);
    expect(parseFx('all')).toEqual(FX.map((f) => f.name));
  });
  it('a new list keeps the other parameters and reads plainly', () => {
    expect(fxHref('http://x.test/ja/?mock=out&fx=lines#faq', ['ink', 'roll'])).toBe('/ja/?mock=out&fx=ink,roll#faq');
    expect(fxHref('http://x.test/', [])).toBe('/?fx=');
  });
});

