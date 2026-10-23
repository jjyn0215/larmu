/**
 * Which sky and ink the page wears (design/final README “테마”, js/core.js phaseOf/skyOf/themeOf). The stage list, its
 * theme, start time and the always-dark stage come from ui-contract/tokens.json; the colours themselves are the generated CSS
 * variables under [data-sky] / [data-theme]. This is presentation only: alarm times always come from the server.
 */
import tokens from '../../../ui-contract/tokens.json';

export type Sky = 'night' | 'dawn' | 'day' | 'dusk';
export type Theme = 'dark' | 'light';
/** Settings › theme: follow the sky (default) or always dark (night palette at every hour, no stage interpolation). */
export type ThemeMode = 'sky' | 'dark';

export const SKY_ORDER = tokens.sky.order as readonly Sky[];
const ALWAYS_DARK = tokens.sky.alwaysDark as Sky;
const STAGE_THEME: Record<Sky, Theme> = Object.fromEntries(
  SKY_ORDER.map((sky) => [sky, tokens.sky.stages[sky].theme as Theme]),
) as Record<Sky, Theme>;

/**
 * Stage starts from tokens.json (`sky.stages.*.from`, checked against design core.js phaseOf by check-tokens.mjs): minute of
 * the local day each stage begins, in time order; a stage lasts until the next one starts (the last wraps past midnight).
 */
const STARTS: readonly (readonly [number, Sky])[] = SKY_ORDER
  .map((sky): [number, Sky] => {
    const [h, m] = tokens.sky.stages[sky].from.split(':').map(Number);
    return [h * 60 + m, sky];
  })
  .sort((a, b) => a[0] - b[0]);

/** Stage at a local wall-clock time (night 21–4, dawn 4–8, day 8–17, dusk 17–21 in today's tokens). */
export function phaseOf(hour: number, minute = 0): Sky {
  const at = hour * 60 + minute;
  let stage = STARTS[STARTS.length - 1][1];
  for (const [start, sky] of STARTS) if (start <= at) stage = sky;
  return stage;
}

export const skyOf = (phase: Sky, mode: ThemeMode): Sky => (mode === 'dark' ? ALWAYS_DARK : phase);
export const themeOf = (phase: Sky, mode: ThemeMode): Theme => STAGE_THEME[skyOf(phase, mode)];

/** Hour and minute of `date` on the wall clock of `timeZone` (the browser's zone when omitted). */
export function wallClock(date: Date, timeZone?: string): { hour: number; minute: number; second: number } {
  if (!timeZone) return { hour: date.getHours(), minute: date.getMinutes(), second: date.getSeconds() };
  const parts = new Intl.DateTimeFormat('en-US', { timeZone, hourCycle: 'h23', hour: 'numeric', minute: 'numeric', second: 'numeric' })
    .formatToParts(date);
  const get = (type: string) => Number(parts.find((p) => p.type === type)?.value ?? 0);
  return { hour: get('hour') % 24, minute: get('minute'), second: get('second') };
}

/** Milliseconds until the next stage boundary on the wall clock (DST shifts are caught by the next check). */
export function msUntilNextPhase(date: Date, timeZone?: string): number {
  const { hour, minute, second } = wallClock(date, timeZone);
  const nowSec = hour * 3600 + minute * 60 + second;
  const next = STARTS.map(([start]) => start * 60).find((s) => s > nowSec) ?? 24 * 3600 + STARTS[0][0] * 60;
  return (next - nowSec) * 1000 - date.getMilliseconds();
}

/** Clockwise steps from one stage to another (night → dawn → day → dusk → night). */
export function skySteps(from: Sky, to: Sky): number {
  const n = SKY_ORDER.length;
  return (SKY_ORDER.indexOf(to) - SKY_ORDER.indexOf(from) + n) % n;
}

/** Motion spec: one stage 1100ms, +450ms per extra stage (max 2000); a theme-only change 420ms; nothing on first paint. */
export function skyTransitionMs(from: Sky | null, to: Sky, themeChanged: boolean): number {
  if (from === null) return 0;
  const steps = skySteps(from, to);
  if (steps === 0) return themeChanged ? 420 : 0;
  return Math.min(2000, 1100 + 450 * (steps - 1));
}
