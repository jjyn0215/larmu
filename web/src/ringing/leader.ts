import type { CommandOutcome, RingCommand } from './commands';
import type { Occ, RingDecision, RingView, StoppedRound } from './ledger';
import type { RoundStore } from './roundStore';
import { SLEEP_GAP_MS } from './scheduler';

/*
 * W11 ringer leadership (web-ringing-plan 2.4): one tab per browser and account schedules, rings and notifies — the holder of
 * the Web Lock `larmu:ringer:<userId>`. Every acquisition takes epoch + 1 in the round store (fencing). The leader beats every
 * 15 s (driven by its Worker timer, so a hidden tab still beats; a frozen one does not) to the store and the BroadcastChannel.
 * Another tab that hears no beat for 90 s steals the lock (a frozen or sleeping holder keeps it otherwise). A leader that
 * loses — its lock request rejects with AbortError, a larger epoch arrives on the channel, or on waking it reads a larger epoch
 * from the store — stops at once (`onFollow`) and queues for the lock again. 15 s / 90 s are proposals to measure in M5 (T12b).
 */
export const BEAT_MS = 15_000;
export const STALE_MS = 90_000;

export interface LockManagerLike {
  request(name: string, options: { steal?: boolean; signal?: AbortSignal }, callback: (lock: unknown) => Promise<void>): Promise<void>;
}
export interface ChannelLike {
  postMessage(message: unknown): void;
  onmessage: ((event: MessageEvent) => void) | null;
  close(): void;
}
export type LeaderMessage = { type: 'epoch'; epoch: number } | { type: 'beat'; epoch: number; at: number };
/** What the leader tells the other tabs besides leadership: decided rounds, the ring screen's view, server stops (W9). */
export type ShareMessage = { type: 'ring'; epoch: number; decisions: RingDecision[] } | { type: 'missed'; epoch: number; missed: Occ[] }
  | { type: 'view'; epoch: number; view: RingView } | { type: 'stops'; epoch: number; stopped: StoppedRound[] };
/** A tab asks the leader: a ring screen command, or the current view (a tab that just opened). */
export type AskMessage = { type: 'ask'; id: string; command: RingCommand } | { type: 'hello' };
/** The leader's answer to a press; `ack` first — it got the press and is working on it (review L2: a slow server is not a dead leader). */
export type AnswerMessage = { type: 'answer'; id: string; outcome: CommandOutcome } | { type: 'ack'; id: string };
const SHARED = new Set(['ring', 'missed', 'view', 'stops']);

export interface LeadershipDeps {
  locks: LockManagerLike;
  name: string;
  store: RoundStore;
  channel: ChannelLike;
  now(): number;
  /** How long without a beat before another tab takes over (STALE_MS; browser tests shorten it). */
  staleMs?: number;
  /** [stolen]: taken from a leader silent for [staleMs] (the new leader starts as if woken, review L-c). */
  onLead(epoch: number, stolen: boolean): void;
  onFollow(): void;
  /** A tab's other messages on the channel (the leader's decided rounds), for the tabs that follow. */
  onShare?(message: ShareMessage): void;
  /** The leader hears what other tabs ask. */
  onAsk?(message: AskMessage): void;
  /** Answers to what a tab asked (each tab keeps its own by id). */
  onAnswer?(message: AnswerMessage): void;
}

export const ringerLockName = (userId: string) => `larmu:ringer:${userId}`;

export class Leadership {
  private epochHeld = 0;
  private leading = false;
  private release: (() => void) | null = null;
  private abort = new AbortController();
  private lastBeatSeen = 0;
  private stopped = false;
  private stealing = false;
  /** This tab's previous tick (its own clock): a gap longer than a sleep means the whole PC slept (review H4). */
  private lastTick: number | null = null;
  /** When a leader's message was last heard here, and the silence (its last beat) a sleep grace was already given for. */
  private heard = 0;
  private graced: number | null = null;
  /** The lock grant this tab leads with: an older grant's promise settling later must not end a newer leadership (review L2). */
  private grant: object | null = null;
  /** The largest epoch heard on the channel. */
  private seenEpoch = 0;

  constructor(private readonly deps: LeadershipDeps) {}

  get isLeader(): boolean { return this.leading; }
  get epoch(): number { return this.epochHeld; }

  start(): void {
    this.lastBeatSeen = this.deps.now();
    this.deps.channel.onmessage = (event) => this.onMessage(event.data as LeaderMessage);
    this.request(false);
  }

  stop(): void {
    this.stopped = true;
    this.abort.abort();
    this.leading = false;
    this.release?.();
    this.release = null;
    this.deps.channel.onmessage = null;
  }

  /** Every Worker tick (15 s): the leader beats and re-checks its epoch; a follower steals from a silent leader. */
  async tick(): Promise<void> {
    if (this.stopped) return;
    const now = this.deps.now();
    if (this.leading) {
      if ((await this.deps.store.epoch()) > this.epochHeld) { this.lose(); return; }
      const beat = { epoch: this.epochHeld, at: now };
      await this.deps.store.beat(beat);
      this.deps.channel.postMessage({ type: 'beat', ...beat } satisfies LeaderMessage);
      return;
    }
    // Woken from a sleep (no tick here for a while): every tab slept, the leader too — give it a full grace period to beat
    // again instead of taking over at once with a beat from before the sleep (review H4). Once per silence (review L-a):
    // a tab whose own ticks are always that far apart (Worker timers batched) still takes over from a leader that never beats.
    const slept = this.lastTick !== null && now - this.lastTick > SLEEP_GAP_MS;
    this.lastTick = now;
    const stored = await this.deps.store.lastBeat();
    const silence = Math.max(this.heard, stored?.at ?? 0);
    if (slept && this.graced !== silence) { this.graced = silence; this.lastBeatSeen = now; return; }
    const last = Math.max(this.lastBeatSeen, stored?.at ?? 0);
    if (now - last > (this.deps.staleMs ?? STALE_MS) && !this.stealing) this.steal();
  }

  /** Page shown again or woken (visibilitychange, Page Lifecycle `resume`): a larger epoch in the store means it was taken. */
  async verify(): Promise<void> {
    if (this.leading && (await this.deps.store.epoch()) > this.epochHeld) this.lose();
  }

  /**
   * Back from the back/forward cache: start as a follower and ask for the lock again (taking it means a new epoch) — also a tab
   * that was following, whose queued request may not have survived the cache (review L3).
   */
  restored(): void {
    if (this.stopped) return;
    if (this.leading) { this.lose(); return; }
    this.abort.abort();
    this.abort = new AbortController();
    this.request(false);
  }

  /** Tells the tabs that follow (the leader only; a stale one is ignored by them). */
  share(message: ShareMessage): void {
    if (this.leading && !this.stopped) this.deps.channel.postMessage(message);
  }

  /** Asks the leader (from a tab that follows; the leader carries out its own commands itself). */
  ask(message: AskMessage): void {
    if (!this.stopped) this.deps.channel.postMessage(message);
  }

  answer(message: AnswerMessage): void {
    if (!this.stopped) this.deps.channel.postMessage(message);
  }

  private onMessage(message: LeaderMessage | ShareMessage | AskMessage | AnswerMessage): void {
    if (!message || this.stopped) return;
    if (SHARED.has(message.type)) {
      const shared = message as ShareMessage;
      // From the current leader only: a woken old leader's last words carry an older epoch.
      if (!this.leading && shared.epoch >= this.seenEpoch) this.deps.onShare?.(shared);
      return;
    }
    if (message.type === 'ask' || message.type === 'hello') {
      if (this.leading) this.deps.onAsk?.(message);
      return;
    }
    if (message.type === 'answer' || message.type === 'ack') {
      this.deps.onAnswer?.(message);
      return;
    }
    this.seenEpoch = Math.max(this.seenEpoch, message.epoch);
    this.heard = this.deps.now();
    this.lastBeatSeen = Math.max(this.lastBeatSeen, this.heard);
    if (this.leading && message.epoch > this.epochHeld) this.lose();
  }

  private steal(): void {
    this.stealing = true;
    this.lastBeatSeen = this.deps.now(); // one steal per silence
    this.abort.abort(); // drop the queued request; the steal replaces it
    this.abort = new AbortController();
    this.request(true);
  }

  private request(steal: boolean): void {
    const options = steal ? { steal: true } : { signal: this.abort.signal };
    const grant = {};
    const held = this.deps.locks.request(this.deps.name, options, async () => {
      this.stealing = false;
      if (this.stopped) return;
      const epoch = await this.deps.store.acquireEpoch();
      if (this.stopped) return;
      // Taken from us while the epoch was being written (review L-d): a larger epoch is already out there — not a leader, not
      // even briefly (no reads, no SSE); queue for the lock again.
      if (epoch < this.seenEpoch || (await this.deps.store.epoch()) > epoch) {
        if (!this.stopped && !this.leading) queueMicrotask(() => { if (!this.stopped && !this.leading) { this.abort = new AbortController(); this.request(false); } });
        return;
      }
      if (this.stopped) return;
      this.grant = grant;
      this.epochHeld = epoch;
      this.leading = true;
      this.deps.channel.postMessage({ type: 'epoch', epoch } satisfies LeaderMessage);
      this.deps.onLead(epoch, steal);
      await new Promise<void>((resolve) => { this.release = resolve; });
    });
    held.then(
      () => { if (this.grant === grant && this.leading && !this.stopped) this.lose(); },
      () => {
        // AbortError: the lock was stolen from us (our grant), or a queued request was dropped (steal, stop, bfcache) — the
        // latter never led, so it ends nothing.
        if (steal) this.stealing = false; // the steal itself failed: another may be tried
        if (this.grant === grant && this.leading) this.lose();
      },
    );
  }

  private lose(): void {
    if (!this.leading) return;
    this.leading = false;
    this.release?.();
    this.release = null;
    this.deps.onFollow();
    if (!this.stopped) {
      this.abort = new AbortController();
      this.request(false); // queue for the lock again
    }
  }
}
