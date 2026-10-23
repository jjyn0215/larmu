import { fetchRingPlan, serverClockOffsetMs, USER_MISMATCH, type ApiClient, type RingPlan } from '../api';
import { decide, reconcile, type Occ, type RingDecision } from './ledger';
import type { TimerIn, TimerOut } from './timerCore';

/*
 * W8 ring scheduler (main thread, web-ringing-plan W8 · 2.4): keeps this browser's copy of `/ring-plan`, the clock offset from
 * the server's `serverNow`, and the in-memory ledger; the dedicated Worker timer wakes it. It decides which round rings and
 * hands it to W9 (`onRing`); W10 gets missed rounds, W13 an answer about another account. Multi-tab leadership is W11: until
 * then every tab with ringing on runs one of these.
 *
 * The plan is read again: at start, after an SSE event (1 s debounce), when the tab becomes visible, when the browser comes
 * online, every 15 minutes, and after a sleep (no Worker tick for 45 s, or a due time reached that late) — always before
 * deciding, so a phone's dismiss or snooze in the meantime wins (2.4 reconcile). Without an answer the last plan keeps
 * ringing (offline).
 */
export interface TimerHandle { post(message: TimerIn): void; terminate(): void }
export interface EventsHandlers { onEnvelope(): void; onRevoked(): void; onClosed(): void }
export interface EventsHandle { close(): void }

export interface SchedulerDeps {
  api: ApiClient;
  userId: string;
  startTimer(onMessage: (message: TimerOut) => void): TimerHandle;
  openEvents(cursor: string, handlers: EventsHandlers): EventsHandle;
  isOff(alarmId: string): boolean;
  /** W9 entry point: rounds to ring now (oldest first). */
  onRing(decisions: RingDecision[]): void;
  /** W10 entry point: rounds whose late window passed without ringing here. */
  onMissed?(missed: Occ[]): void;
  /** W13 entry point: the plan was about another account (session switched in another tab). The scheduler has stopped. */
  onAccountMismatch(): void;
  now?(): number;
  /** Where `visibilitychange` and `online` come from (tests pass their own). */
  doc?: Pick<Document, 'addEventListener' | 'removeEventListener' | 'visibilityState'>;
  win?: Pick<Window, 'addEventListener' | 'removeEventListener'>;
}

export const REFRESH_EVERY_MS = 15 * 60_000;
/** Three ticks (15 s each) missing: the tab or the PC slept. */
export const SLEEP_GAP_MS = 45_000;
export const EVENTS_DEBOUNCE_MS = 1_000;
export const EVENTS_RETRY_MS = 30_000;
export const RETRY_AFTER_FAILURE_MS = 60_000;

export class RingScheduler {
  private ledger = new Map<string, Occ>();
  private plan: RingPlan | null = null;
  private offset = 0;
  private timer: TimerHandle | null = null;
  private events: EventsHandle | null = null;
  private lastTick: number | null = null;
  private lastRefresh = 0;
  private running: Promise<void> | null = null;
  private again = false;
  private debounce: ReturnType<typeof setTimeout> | null = null;
  private retry: ReturnType<typeof setTimeout> | null = null;
  private stopped = false;
  private readonly now: () => number;
  private readonly onVisible = () => { if (this.deps.doc?.visibilityState !== 'hidden') void this.refresh(); };
  private readonly onOnline = () => { void this.refresh(); };

  constructor(private readonly deps: SchedulerDeps) {
    this.now = deps.now ?? (() => Date.now());
  }

  start(): void {
    this.timer = this.deps.startTimer((message) => this.onTimer(message));
    this.deps.doc?.addEventListener('visibilitychange', this.onVisible);
    this.deps.win?.addEventListener('online', this.onOnline);
    void this.refresh();
  }

  stop(): void {
    this.stopped = true;
    this.timer?.terminate();
    this.timer = null;
    this.events?.close();
    this.events = null;
    if (this.debounce) clearTimeout(this.debounce);
    if (this.retry) clearTimeout(this.retry);
    this.deps.doc?.removeEventListener('visibilitychange', this.onVisible);
    this.deps.win?.removeEventListener('online', this.onOnline);
  }

  /** Server time now (the PC clock corrected with the last `serverNow`). */
  serverNow(): number {
    return this.now() + this.offset;
  }

  /** The current ledger (W9/W10 read it; tests too). */
  snapshot(): ReadonlyMap<string, Occ> {
    return this.ledger;
  }

  /** The per-alarm setting changed: decide again from the plan we have. */
  reevaluate(): void {
    if (!this.plan || this.stopped) return;
    this.ledger = reconcile(this.ledger, this.plan, this.deps.isOff, this.serverNow());
    this.evaluate();
  }

  /** Read the plan again (one at a time; a request during one runs once more after it). */
  refresh(): Promise<void> {
    if (this.stopped) return Promise.resolve();
    if (this.running) { this.again = true; return this.running; }
    this.running = (async () => {
      do {
        this.again = false;
        await this.load();
      } while (this.again && !this.stopped);
      this.running = null;
    })();
    return this.running;
  }

  private async load(): Promise<void> {
    const sent = this.now();
    const result = await fetchRingPlan(this.deps.api, this.deps.userId);
    const received = this.now();
    if (this.stopped) return;
    if (!result.ok) {
      if (result.code === USER_MISMATCH) { this.stop(); this.deps.onAccountMismatch(); return; }
      this.lastRefresh = received - REFRESH_EVERY_MS + RETRY_AFTER_FAILURE_MS; // try again in a minute (ticks), not every tick
      this.evaluate(); // no answer: keep ringing from the last plan
      return;
    }
    this.offset = serverClockOffsetMs(result.value.serverNow, sent, received);
    this.plan = result.value;
    this.lastRefresh = received;
    this.ledger = reconcile(this.ledger, result.value, this.deps.isOff, this.serverNow());
    if (!this.events) this.listen(result.value.cursor);
    this.evaluate();
  }

  private listen(cursor: string): void {
    this.events = this.deps.openEvents(cursor, {
      onEnvelope: () => {
        if (this.debounce) clearTimeout(this.debounce);
        this.debounce = setTimeout(() => { this.debounce = null; void this.refresh(); }, EVENTS_DEBOUNCE_MS);
      },
      onRevoked: () => { void this.refresh(); }, // the session ended: the read gets 401 and the session asks to sign in again (W13)
      onClosed: () => {
        this.events = null;
        if (this.retry) clearTimeout(this.retry);
        this.retry = setTimeout(() => { this.retry = null; void this.refresh(); }, EVENTS_RETRY_MS); // reopens from the new cursor
      },
    });
  }

  private evaluate(): void {
    if (this.stopped) return;
    const decided = decide(this.ledger, this.serverNow());
    this.ledger = decided.ledger;
    if (decided.missed.length) this.deps.onMissed?.(decided.missed);
    if (decided.ring.length) this.deps.onRing(decided.ring);
    this.timer?.post(decided.nextAt === null ? { type: 'disarm' } : { type: 'arm', at: decided.nextAt - this.offset });
  }

  private onTimer(message: TimerOut): void {
    if (this.stopped) return;
    if (message.type === 'tick') {
      const slept = this.lastTick !== null && message.now - this.lastTick > SLEEP_GAP_MS;
      this.lastTick = message.now;
      if (slept || message.now - this.lastRefresh >= REFRESH_EVERY_MS) { void this.refresh(); return; }
      this.evaluate();
      return;
    }
    // A due time reached much later than armed: the tab or PC slept — ask the server first (a phone may have answered).
    if (message.now - message.at > SLEEP_GAP_MS) { void this.refresh(); return; }
    this.evaluate();
  }
}
