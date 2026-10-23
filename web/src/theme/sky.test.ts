import { describe, expect, it } from 'vitest';
import tokens from '../../../ui-contract/tokens.json';
import { msUntilNextPhase, phaseOf, skyOf, skySteps, skyTransitionMs, themeOf, wallClock } from './sky';

describe('sky stage and theme (design core.js phaseOf/skyOf/themeOf, tokens.json sky)', () => {
  it('stage boundaries from tokens.json: night 21–4, dawn 4–8, day 8–17, dusk 17–21', () => {
    const at = (h: number) => phaseOf(h);
    expect([0, 3, 4, 7, 8, 16, 17, 20, 21, 23].map(at)).toEqual(['night', 'night', 'dawn', 'dawn', 'day', 'day', 'dusk', 'dusk', 'night', 'night']);
    expect(phaseOf(3, 59)).toBe('night');
    expect(phaseOf(16, 59)).toBe('day');
    expect(Object.fromEntries(Object.entries(tokens.sky.stages).map(([k, v]) => [k, v.from]))).toEqual({ night: '21:00', dawn: '04:00', day: '08:00', dusk: '17:00' });
  });

  it('follow the sky: only day is light; always dark: night palette at every hour', () => {
    expect(['night', 'dawn', 'day', 'dusk'].map((p) => themeOf(p as never, 'sky'))).toEqual(['dark', 'dark', 'light', 'dark']);
    expect(skyOf('day', 'sky')).toBe('day');
    expect(skyOf('day', 'dark')).toBe('night');
    expect(themeOf('day', 'dark')).toBe('dark');
  });

  it('transition length: one stage 1100ms, +450 per stage up to 2000, theme only 420, first paint 0', () => {
    expect(skySteps('night', 'dawn')).toBe(1);
    expect(skySteps('dusk', 'night')).toBe(1);
    expect(skySteps('day', 'dawn')).toBe(3);
    expect(skyTransitionMs(null, 'day', false)).toBe(0);
    expect(skyTransitionMs('dawn', 'day', true)).toBe(1100);
    expect(skyTransitionMs('dawn', 'dusk', false)).toBe(1550);
    expect(skyTransitionMs('day', 'dawn', false)).toBe(2000);
    expect(skyTransitionMs('night', 'night', true)).toBe(420);
  });

  it('wall clock in a given zone and time to the next boundary', () => {
    const date = new Date('2026-10-23T22:59:30.000Z'); // 07:59:30 in Seoul
    expect(wallClock(date, 'Asia/Seoul')).toEqual({ hour: 7, minute: 59, second: 30 });
    expect(msUntilNextPhase(date, 'Asia/Seoul')).toBe(30_000);
    const late = new Date('2026-10-23T12:30:00.000Z'); // 21:30 in Seoul → next boundary 04:00
    expect(msUntilNextPhase(late, 'Asia/Seoul')).toBe(6.5 * 3600_000);
  });
});
