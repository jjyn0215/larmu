import { fetchRingPlan, serverClockOffsetMs, USER_MISMATCH, type ApiClient, type RingPlan } from '../api';
import { ackMissed, decide, dismissHere, markMissedNotified, reconcile, settledByAll, snoozeHere, stoppedBy, viewOf, type Occ, type RingDecision, type RingView, type StoppedRound } from './ledger';
import type { RoundStore } from './roundStore';
import type { TimerIn, TimerOut } from './timerCore';

/*
 * W8 ring scheduler (main thread, web-ringing-plan W8 · 2.4): keeps this browser's copy of `/ring-plan`, the clock offset from
 * the server's `serverNow`, and the ledger; the dedicated Worker timer wakes it. It decides which round rings and hands it to
 * W9 (`onRing`, the view `onView`, server stops `onStopped`, this browser's dismiss/snooze `act`); W10 gets missed rounds, W13
 * an answer about another account. Only the W11 leader tab runs one.
 *
 * The plan is read again: at start, after an SSE event (1 s debounce), when the tab becomes visible, when the browser comes
 * online, every 15 minutes, and after a sleep (no Worker tick for 45 s, or a due time reached that late) — always before
 * deciding, so a phone's dismiss or snooze in the meantime wins (2.4 reconcile). Without an answer the last plan keeps
 * ringing (offline) — except right after a sleep, when due rounds wait for a read (online, each tick) until a minute before
 * their late window closes (review M1).
 */
export interface TimerHandle { post(message: TimerIn): void; terminate(): void }
export interface EventsHandlers { onEnvelope(): void; onRevoked(reason?: string): void; onClosed(): void }
export interface EventsHandle { close(): void }

export interface SchedulerDeps {
  api: ApiClient;
  userId: string;
  /** The language the web shows: the ring plan's labels in its words (i18n S2). */
  uiLanguage?(): string | undefined;
  startTimer(onMessage: (message: TimerOut) => void): TimerHandle;
  openEvents(cursor: string, handlers: EventsHandlers): EventsHandle;
  isOff(alarmId: string): boolean;
  /** W9 entry point: rounds to ring now (oldest first). */
  onRing(decisions: RingDecision[]): void;
  /** W10 entry point: rounds whose late window passed without ringing here. */
  onMissed?(missed: Occ[]): void;
  /** W9: what the ring screen and the bands show, after every decision (only when it changed). */
  onView?(view: RingView): void;
  /** W9: rounds ringing here that the server stopped (my phone, “all my devices”, a group command) — for the toast. */
  onStopped?(stopped: StoppedRound[]): void;
  /** W9: this browser sent “all my devices” for the occurrence (a server stop of it is then by 'all', not the phone). */
  sentHere?(occurrenceId: string): boolean;
  /** W13 entry point: the plan was about another account (session switched in another tab). The scheduler has stopped. */
  onAccountMismatch(): void;
  /** S1-d: `/ring-plan` 403 RINGER_NOT_ENABLED — this browser's row does not ring: turned off elsewhere, or a new row after signing
   * in again (review M1; the caller tells them apart). The scheduler has stopped. */
  onRingerDisabled?(): void;
  /** The session's generation now (session/sessionCore.ts): noted as the event stream opens, for [onSessionRevoked]. */
  sessionGeneration?(): number;
  /**
   * The SSE stream says its session ended (S1-d). [opened]: the session's generation as that stream was opened — the session
   * asks the cookie only when that is still the tab's, and the cookie's own answer says why (the stream's reason is not used).
   */
  onSessionRevoked?(opened: number): void;
  /** The server's event stream said something changed (debounced, before the plan is read again): the pages may read too. */
  onServerChange?(): void;
  now?(): number;
  /**
   * W11: the browser's round store and this tab's leader epoch. With them the ledger starts from the stored rounds (a reload, a
   * takeover), a round is announced only after the store let this epoch start it (once per occurrence and cycle across tabs and
   * reloads), and every write is fenced: once another tab took over, this one stops (`onFenced`).
   */
  store?: RoundStore;
  epoch?: number;
  onFenced?(): void;
  /**
   * This tab took the lock from a leader that had been silent for 90 s (W11 review L-c): it starts as if woken from a sleep —
   * if the first read fails, due rounds wait for a read (hold) instead of ringing from the cache at once.
   */
  wakeFirst?: boolean;
  /** Where `visibilitychange` and `online` come from (tests pass their own). */
  doc?: Pick<Document, 'addEventListener' | 'removeEventListener' | 'visibilityState'>;
  win?: Pick<Window, 'addEventListener' | 'removeEventListener'>;
}

/**
 * Changes to the ledger from this browser (W9·W10): its own answers, a missed alarm acknowledged or notified, and “내 기기 모두”
 * accepted by the server (applied at once, review L3).
 */
export type LedgerChange = 'dismissHere' | 'ackMissed' | 'missedNotified' | 'allDismissed' | 'allSnoozed';

export const REFRESH_EVERY_MS = 15 * 60_000;
/** Three ticks (15 s each) missing: the tab or the PC slept. */
export const SLEEP_GAP_MS = 45_000;
export const EVENTS_DEBOUNCE_MS = 1_000;
export const EVENTS_RETRY_MS = 30_000;
export const RETRY_AFTER_FAILURE_MS = 60_000;
/**
 * The first read decides (review H3), but not forever: without an answer by then the scheduler decides as after a failed read
 * (review M-a). Later reads have no deadline here — the plan in hand keeps ringing meanwhile.
 */
export const FIRST_READ_DEADLINE_MS = 15_000;
/** A cached plan older than this was not kept by a live leader (it reads at least every 15 minutes): decide it like after a sleep. */
export const STALE_CACHE_MS = REFRESH_EVERY_MS + 60_000;
/** After a sleep with no answer, ring from the old plan at the latest this long before the late window closes (review M1). */
export const HOLD_MARGIN_MS = 60_000;

export class RingScheduler {
  private ledger = new Map<string, Occ>();
  private plan: RingPlan | null = null;
  private offset = 0;
  /** The offset last shown with the view (Codex M4: the ring screen counts on the server's clock). */
  private viewOffset = 0;
  private timer: TimerHandle | null = null;
  private events: EventsHandle | null = null;
  private lastTick: number | null = null;
  private lastRefresh = 0;
  private running: Promise<void> | null = null;
  private again = false;
  private debounce: ReturnType<typeof setTimeout> | null = null;
  private retry: ReturnType<typeof setTimeout> | null = null;
  private stopped = false;
  /** Woken from a sleep: the next read decides; a failed one holds the due rounds (until [holdUntil]) instead of ringing them. */
  private waking = false;
  private holdUntil: number | null = null;
  /** Ledger work (reconcile, decide, the store) one step at a time. */
  private queue: Promise<void> = Promise.resolve();
  /** The first read has answered (or failed): rounds may be decided. */
  private loaded = false;
  private lastView = '';
  private readonly now: () => number;
  private readonly onVisible = () => { if (this.deps.doc?.visibilityState !== 'hidden') void this.refresh(); };
  private readonly onOnline = () => { void this.refresh(); };

  constructor(private readonly deps: SchedulerDeps) {
    this.now = deps.now ?? (() => Date.now());
    if (deps.wakeFirst) this.waking = true;
  }

  start(): void {
    this.timer = this.deps.startTimer((message) => this.onTimer(message));
    this.deps.doc?.addEventListener('visibilitychange', this.onVisible);
    this.deps.win?.addEventListener('online', this.onOnline);
    const store = this.deps.store;
    if (store) {
      // The stored rounds and the cached plan only fill in what this tab knows; the first read decides (review H3: every round
      // is decided on the latest server state — a phone's dismiss while this tab was away wins). Without an answer the cache
      // decides (a reload or a takeover offline still rings), but a cache no live leader kept fresh is treated like a wake
      // from sleep: due rounds wait for a read until a minute before their late window closes.
      void this.run(async () => {
        this.ledger = new Map(await store.all());
        const cached = await store.cachedPlan();
        if (!cached || this.plan || Date.parse(cached.plan.to) <= this.now() + cached.offset) return;
        this.plan = cached.plan;
        this.offset = cached.offset;
        this.ledger = reconcile(this.ledger, cached.plan, this.deps.isOff, this.serverNow(), this.deps.sentHere);
        if (!(this.now() - cached.savedAt <= STALE_CACHE_MS)) this.waking = true;
      });
    }
    void this.refresh();
  }

  /** Whether [promise] settles within [ms]. */
  private answersBy(promise: Promise<unknown>, ms: number): Promise<boolean> {
    let timer: ReturnType<typeof setTimeout> | undefined;
    const late = new Promise<boolean>((resolve) => { timer = setTimeout(() => resolve(false), ms); });
    return Promise.race([promise.then(() => true, () => true), late]).finally(() => clearTimeout(timer));
  }

  /** Runs ledger work after the work before it (the store answers asynchronously). */
  private run(task: () => Promise<void> | void): Promise<void> {
    this.queue = this.queue.then(() => (this.stopped ? undefined : task())).catch(() => {});
    return this.queue;
  }

  private fenced(): void {
    this.stop();
    this.deps.onFenced?.();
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
    const plan = this.plan;
    if (!plan || this.stopped || !this.loaded) return; // before the first read nothing is decided (the read reconciles it)
    void this.run(async () => {
      this.ledger = reconcile(this.ledger, plan, this.deps.isOff, this.serverNow(), this.deps.sentHere);
      await this.decideNow();
    });
  }

  /**
   * W9 “이 브라우저만” 해제·스누즈 and W10 “확인” on a missed alarm (from any tab: the others ask the leader). Applies to round
   * [cycle] of the occurrence only (any round for `ackMissed`) — a
   * round that changed meanwhile (another tab, the server) is left alone and the answer is false. Fenced like every write.
   */
  /** [until]: the server's snooze end for `allSnoozed`. */
  act(kind: LedgerChange, occurrenceId: string, cycle: number, until?: number): Promise<boolean> {
    let done = false;
    return this.run(async () => {
      const next = kind === 'dismissHere' ? dismissHere(this.ledger, occurrenceId, cycle)
        : kind === 'ackMissed' ? ackMissed(this.ledger, occurrenceId)
        : kind === 'missedNotified' ? markMissedNotified(this.ledger, occurrenceId)
        : settledByAll(this.ledger, occurrenceId, cycle, kind === 'allDismissed' ? 'DISMISS' : 'SNOOZE', until);
      if (!next) return;
      const { store, epoch } = this.deps;
      if (store && epoch !== undefined && !(await store.replace([...next.values()], epoch))) { this.fenced(); return; }
      this.ledger = next;
      done = true;
      await this.decideNow();
    }).then(() => done);
  }

  /**
   * W9 “이 브라우저만” 스누즈 of round [cycle] for [minutes] (none: the alarm's own length), checked against the occurrence's
   * close at the server's time when it is carried out (Codex M4) — `minutes` in the answer is what was taken (fewer than asked
   * when the occurrence closes sooner); `closes`: no length ends before it; `gone`: the round changed meanwhile. Fenced.
   */
  snooze(occurrenceId: string, cycle: number, minutes?: number): Promise<{ ok: true; minutes: number } | { ok: false; reason: 'gone' | 'closes' }> {
    let outcome: { ok: true; minutes: number } | { ok: false; reason: 'gone' | 'closes' } = { ok: false, reason: 'gone' };
    return this.run(async () => {
      const result = snoozeHere(this.ledger, occurrenceId, cycle, this.serverNow(), minutes);
      if ('refused' in result) { outcome = { ok: false, reason: result.refused }; return; }
      const { store, epoch } = this.deps;
      if (store && epoch !== undefined && !(await store.replace([...result.ledger.values()], epoch))) { this.fenced(); return; }
      this.ledger = result.ledger;
      outcome = { ok: true, minutes: result.minutes };
      await this.decideNow();
    }).then(() => outcome);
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
    let sent = this.now();
    let received = sent;
    const reading = fetchRingPlan(this.deps.api, this.deps.userId, { uiLanguage: this.deps.uiLanguage?.() }, { now: this.now, onFirstPage: (s, r) => { sent = s; received = r; } });
    if (!this.loaded && !(await this.answersBy(reading, FIRST_READ_DEADLINE_MS))) {
      // No answer in time (half-open connection after a sleep, captive portal — review M-a): decide as after a failed read
      // (the cache, or the hold), and take the answer when it comes.
      if (this.stopped) return;
      this.loaded = true;
      await this.run(async () => {
        if (this.waking && this.hold()) return;
        await this.decideNow();
      });
    }
    const result = await reading;
    if (this.stopped) return;
    if (!result.ok) {
      if (result.code === USER_MISMATCH) { this.stop(); this.deps.onAccountMismatch(); return; }
      // Not registered any more: stop ringing and stop asking (S1-d 14.7: no polling until turned on again).
      if (result.code === 'RINGER_NOT_ENABLED') { this.stop(); this.deps.onRingerDisabled?.(); return; }
      this.lastRefresh = received - REFRESH_EVERY_MS + RETRY_AFTER_FAILURE_MS; // try again in a minute (ticks), not every tick
      this.loaded = true;
      await this.run(async () => {
        if (this.waking && this.hold()) return; // just woke (or an old cache): wait for the network (online, each tick) inside the late window
        await this.decideNow(); // no answer: keep ringing from the last plan
      });
      return;
    }
    this.loaded = true;
    this.waking = false;
    this.holdUntil = null;
    this.offset = serverClockOffsetMs(result.value.serverNow, sent, received);
    this.plan = result.value;
    this.lastRefresh = received;
    if (!this.events) this.listen(result.value.cursor);
    const plan = result.value;
    const offset = this.offset;
    await this.run(async () => {
      const before = this.ledger;
      this.ledger = reconcile(this.ledger, plan, this.deps.isOff, this.serverNow(), this.deps.sentHere);
      const stopped = stoppedBy(before, this.ledger);
      if (stopped.length) this.deps.onStopped?.(stopped);
      await this.decideNow(true);
      const { store, epoch } = this.deps;
      if (store && epoch !== undefined && !this.stopped && !(await store.savePlan({ plan, offset, savedAt: this.now() }, epoch))) this.fenced();
    });
  }

  private listen(cursor: string): void {
    const opened = this.deps.sessionGeneration?.() ?? 0; // the stream is the session's of now
    this.events = this.deps.openEvents(cursor, {
      onEnvelope: () => {
        if (this.debounce) clearTimeout(this.debounce);
        this.debounce = setTimeout(() => { this.debounce = null; this.deps.onServerChange?.(); void this.refresh(); }, EVENTS_DEBOUNCE_MS);
      },
      onRevoked: () => {
        this.events = null;
        if (this.deps.onSessionRevoked) this.deps.onSessionRevoked(opened);
        else void this.refresh(); // the read gets 401 and the session decides (W13)
      },
      onClosed: () => {
        this.events = null;
        if (this.retry) clearTimeout(this.retry);
        this.retry = setTimeout(() => { this.retry = null; void this.refresh(); }, EVENTS_RETRY_MS); // reopens from the new cursor
      },
    });
  }

  /**
   * After a sleep the read failed: rounds due now wait for a read (a phone may have answered meanwhile) until a minute before the
   * earliest of their late windows closes; then they ring from the old plan. False when nothing is due (nothing to hold).
   */
  private hold(): boolean {
    const now = this.serverNow();
    const due = [...this.ledger.values()].filter((o) => o.status === 'waiting' && !o.off && o.dueAt <= now && now <= o.lateUntil);
    if (!due.length) { this.waking = false; return false; }
    const until = Math.min(...due.map((o) => o.lateUntil)) - HOLD_MARGIN_MS;
    if (now >= until) { this.waking = false; this.holdUntil = null; return false; }
    this.holdUntil = until;
    return true;
  }

  private evaluate(): void {
    if (!this.loaded) return; // the first read decides
    void this.run(() => this.decideNow());
  }

  /**
   * Decides from the ledger now: rounds to ring, rings to continue (another leader's), missed rounds. With a store, a round is
   * announced only if the store let this epoch start (or continue) it; [persist] also writes a ledger changed by a new plan.
   */
  private async decideNow(persist = false): Promise<void> {
    if (this.stopped) return;
    if (this.holdUntil !== null) {
      if (this.serverNow() < this.holdUntil) return;
      this.holdUntil = null; // the wait is over: ring from what we have
      this.waking = false;
    }
    const { store, epoch } = this.deps;
    const decided = decide(this.ledger, this.serverNow(), store ? epoch : undefined);
    this.ledger = decided.ledger;
    let ring = decided.ring;
    let resume = decided.resume;
    if (store && epoch !== undefined) {
      ring = [];
      resume = [];
      for (const d of decided.ring) if (await store.startRing(this.ledger.get(d.occurrenceId)!, epoch)) ring.push(d);
      for (const d of decided.resume) if (await store.resumeRing(d.occurrenceId, d.cycle, d.resumedFrom!, epoch)) resume.push(d);
      if (ring.length !== decided.ring.length || resume.length !== decided.resume.length) {
        if ((await store.epoch()) !== epoch) { this.fenced(); return; }
        // Rung already (another tab, this page before a reload): the stored round is the truth.
        const stored = await store.all();
        for (const d of [...decided.ring, ...decided.resume]) {
          if (ring.includes(d) || resume.includes(d)) continue;
          const row = stored.get(d.occurrenceId);
          if (row) this.ledger.set(d.occurrenceId, row);
        }
      }
      const changed = persist || decided.missed.length > 0 || decided.ring.length > 0 || decided.resume.length > 0;
      if (changed && !(await store.replace([...this.ledger.values()], epoch))) { this.fenced(); return; }
    }
    if (this.stopped) return;
    if (decided.missed.length) this.deps.onMissed?.(decided.missed);
    if (resume.length || ring.length) this.deps.onRing([...resume, ...ring]);
    this.showView();
    this.timer?.post(decided.nextAt === null ? { type: 'disarm' } : { type: 'arm', at: decided.nextAt - this.offset });
  }

  /** The ring screen's view, when it changed (W9; the leader shares it with the other tabs). */
  private showView(): void {
    // The offset the screens count with moves only by a second or more (each read measures it again, a few ms apart).
    if (Math.abs(this.offset - this.viewOffset) >= 1000) this.viewOffset = Math.round(this.offset);
    const view: RingView = { ...viewOf(this.ledger, this.serverNow()), clockOffsetMs: this.viewOffset };
    const key = JSON.stringify(view);
    if (key === this.lastView) return;
    this.lastView = key;
    this.deps.onView?.(view);
  }

  private onTimer(message: TimerOut): void {
    if (this.stopped) return;
    if (message.type === 'tick') {
      const slept = this.lastTick !== null && message.now - this.lastTick > SLEEP_GAP_MS;
      this.lastTick = message.now;
      if (this.holdUntil !== null) {
        if (this.serverNow() >= this.holdUntil) this.evaluate(); // waited long enough: ring from the old plan
        else void this.refresh(); // retry each tick while holding
        return;
      }
      if (slept) { this.waking = true; void this.refresh(); return; }
      if (message.now - this.lastRefresh >= REFRESH_EVERY_MS) { void this.refresh(); return; }
      this.evaluate();
      return;
    }
    // A due time reached much later than armed: the tab or PC slept — ask the server first (a phone may have answered).
    if (message.now - message.at > SLEEP_GAP_MS) { this.waking = true; void this.refresh(); return; }
    this.evaluate();
  }
}
