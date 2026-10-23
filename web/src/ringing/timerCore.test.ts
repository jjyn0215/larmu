import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { CHUNK_MS, createTimerCore, TICK_MS, type TimerOut } from './timerCore';

describe('W8 ring timer Worker: message contract (fake timers; real background behaviour is the manual 6.1 table)', () => {
  let out: TimerOut[];
  const start = () => createTimerCore({
    now: () => Date.now(), setTimeout: (fn, ms) => setTimeout(fn, ms), clearTimeout: (h) => clearTimeout(h as ReturnType<typeof setTimeout>),
    setInterval: (fn, ms) => setInterval(fn, ms), post: (m) => out.push(m),
  });
  beforeEach(() => { vi.useFakeTimers(); vi.setSystemTime(Date.parse('2026-10-20T21:55:00Z')); out = []; });
  afterEach(() => vi.useRealTimers());

  it('waits in pieces of at most 30 seconds and posts due once at the armed time', () => {
    const core = start();
    const at = Date.now() + 95_000;
    core.receive({ type: 'arm', at });
    expect(vi.getTimerCount()).toBe(2); // the tick interval + one piece
    vi.advanceTimersByTime(CHUNK_MS * 3);
    expect(out.filter((m) => m.type === 'due')).toEqual([]);
    vi.advanceTimersByTime(5_000);
    expect(out.filter((m) => m.type === 'due')).toEqual([{ type: 'due', at, now: at }]);
    vi.advanceTimersByTime(60_000);
    expect(out.filter((m) => m.type === 'due')).toHaveLength(1);
  });

  it('a clock jump forward (sleep) is noticed within one piece: due comes late with the real now', () => {
    const core = start();
    const at = Date.now() + 10 * 60_000;
    core.receive({ type: 'arm', at });
    vi.setSystemTime(at + 4 * 60_000); // the PC slept past the time
    vi.advanceTimersByTime(CHUNK_MS);
    const due = out.find((m) => m.type === 'due')!;
    expect(due).toMatchObject({ at });
    expect(due.now - at).toBeGreaterThanOrEqual(4 * 60_000);
  });

  it('ticks every 15 seconds; a new arm replaces the old one; disarm cancels', () => {
    const core = start();
    vi.advanceTimersByTime(TICK_MS * 2);
    expect(out.filter((m) => m.type === 'tick')).toHaveLength(2);
    core.receive({ type: 'arm', at: Date.now() + 20_000 });
    core.receive({ type: 'arm', at: Date.now() + 40_000 });
    vi.advanceTimersByTime(25_000);
    expect(out.some((m) => m.type === 'due')).toBe(false);
    core.receive({ type: 'disarm' });
    vi.advanceTimersByTime(60_000);
    expect(out.some((m) => m.type === 'due')).toBe(false);
  });

  it('an arm in the past posts due at once', () => {
    const core = start();
    core.receive({ type: 'arm', at: Date.now() - 1_000 });
    expect(out).toEqual([{ type: 'due', at: Date.now() - 1_000, now: Date.now() }]);
  });
});
