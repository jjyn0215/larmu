import { createTimerCore, type TimerIn, type TimerOut } from './timerCore';

// Dedicated Worker entry (W8): the timer only; see timerCore for the message contract. Typed loosely so this file builds with
// the app's DOM lib (no separate webworker lib in the same program).
const scope = self as unknown as { postMessage(message: TimerOut): void; onmessage: ((event: MessageEvent<TimerIn>) => void) | null };
const core = createTimerCore({
  now: () => Date.now(),
  setTimeout: (fn, ms) => setTimeout(fn, ms),
  clearTimeout: (handle) => clearTimeout(handle as ReturnType<typeof setTimeout>),
  setInterval: (fn, ms) => setInterval(fn, ms),
  post: (message) => scope.postMessage(message),
});
scope.onmessage = (event) => core.receive(event.data);
