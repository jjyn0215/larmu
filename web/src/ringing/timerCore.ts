/*
 * The ring timer that runs in a dedicated Worker (W8, web-ringing-plan W8): Worker timers are not batched like a hidden tab's
 * main-thread timers (Chrome's intensive throttling). It only waits: the main thread decides what rings.
 *
 * Messages (the contract between `ringTimer.worker.ts` and the main thread):
 *   main → worker  { type: 'arm', at }   wake at local time `at` (ms, `Date.now()` clock); replaces the previous arm
 *                  { type: 'disarm' }    no wake-up pending
 *   worker → main  { type: 'due', at, now }   the armed time was reached (`now` may be later: sleep, throttling)
 *                  { type: 'tick', now }      every TICK_MS while running (the 15-second check; sleep shows as a long gap)
 * A wait longer than CHUNK_MS is cut into CHUNK_MS pieces and re-armed each time, so a clock jump (sleep, manual change) is
 * noticed within one piece.
 */
export const CHUNK_MS = 30_000;
export const TICK_MS = 15_000;

export type TimerIn = { type: 'arm'; at: number } | { type: 'disarm' };
export type TimerOut = { type: 'due'; at: number; now: number } | { type: 'tick'; now: number };

export interface TimerEnv {
  now(): number;
  setTimeout(fn: () => void, ms: number): unknown;
  clearTimeout(handle: unknown): void;
  setInterval(fn: () => void, ms: number): unknown;
  post(message: TimerOut): void;
}

export function createTimerCore(env: TimerEnv) {
  let armed: number | null = null;
  let handle: unknown = null;
  const clear = () => { if (handle !== null) env.clearTimeout(handle); handle = null; };
  const wait = () => {
    clear();
    if (armed === null) return;
    const left = armed - env.now();
    if (left <= 0) {
      const at = armed;
      armed = null;
      env.post({ type: 'due', at, now: env.now() });
      return;
    }
    handle = env.setTimeout(wait, Math.min(left, CHUNK_MS));
  };
  env.setInterval(() => env.post({ type: 'tick', now: env.now() }), TICK_MS);
  return {
    receive(message: TimerIn) {
      armed = message.type === 'arm' ? message.at : null;
      wait();
    },
  };
}
