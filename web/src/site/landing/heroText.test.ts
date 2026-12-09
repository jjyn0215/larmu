import { describe, expect, it } from 'vitest';
import { clockText, lineBreaks, reel, untilNextMinute } from './heroText';

/* The hero's text in motion (heroText.ts): the clock's text and minute, the title's lines, the clock's first reels. */
describe('hero text', () => {
  it('the clock: 24-hour two-digit hours and minutes, whatever the locale', () => {
    expect(clockText(new Date(2026, 11, 10, 7, 5, 59))).toEqual(['07', '05']);
    expect(clockText(new Date(2026, 11, 10, 0, 0))).toEqual(['00', '00']);
    expect(clockText(new Date(2026, 11, 10, 23, 59))).toEqual(['23', '59']);
  });
  it('the next minute: from any second of this one', () => {
    expect(untilNextMinute(new Date(2026, 11, 10, 14, 23, 30, 250))).toBe(29_750);
    expect(untilNextMinute(new Date(2026, 11, 10, 14, 23, 0, 0))).toBe(60_000);
  });
  it('the title’s lines: characters grouped by the top of their boxes', () => {
    expect(lineBreaks([10, 10, 10, 50, 50, 90])).toEqual([[0, 3], [3, 5], [5, 6]]);
    expect(lineBreaks([10, 11, 10.5])).toEqual([[0, 3]]); // sub-pixel differences are one line
  });
  it('the clock’s first roll: a full turn and on to the digit', () => {
    expect(reel(7)).toEqual([0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 0, 1, 2, 3, 4, 5, 6, 7]);
    expect(reel(0)).toHaveLength(11);
  });
});
