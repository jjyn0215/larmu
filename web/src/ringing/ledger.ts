import type { RingPlan, RingPlanEntry } from '../api';

/*
 * Which ring of which occurrence is due in this browser (W8, web-ringing-plan 2.4). Pure functions over the server's
 * `/ring-plan` items — the web never plans occurrences itself — and the browser's in-memory ledger of rings. Times are on the
 * server clock (ms). W11 moves the ledger to IndexedDB with the leader epoch (CAS); W9 adds this browser's dismiss/snooze.
 */

/** Where a ring comes from: the planned time, or a snooze that moves the next ring. */
export type RingWhy = 'planned' | 'serverSnooze' | 'groupSnooze' | 'localSnooze';

export interface Occ {
  occurrenceId: string;
  alarmId: string;
  /** Snooze round, 0 = the planned time. A (occurrence, cycle) rings at most once. */
  cycle: number;
  dueAt: number;
  /** Rings late at most until here (the server's `lateRingUntil` width, also for snooze rounds); after it the round is missed. */
  lateUntil: number;
  expiresAt: number;
  /**
   * waiting → ringing (decided here) → W9: ended / missed (10 minutes without an answer). A snooze — here or on the server — is
   * always the next cycle, waiting again (review M2: a cycle starts at most once). `missed` is not an end:
   * a later server snooze rings the next round (2.4 ⑤). `passed`: the server snoozed it and that snooze is already over —
   * nothing to ring now (not the planned round either), but a later future snooze still rings (review H1).
   */
  status: 'waiting' | 'ringing' | 'missed' | 'passed' | 'ended';
  /**
   * The alarm is turned off in this browser (W-D6): the row stays — so turning it on again inside the late window does not
   * start the same round again (review M1) — but nothing rings, resumes or is reported missed for it.
   */
  off?: boolean;
  end?: 'dismissed' | 'stopped';
  startedAt?: number;
  /** The leader epoch that started or continued this ring (W11): a ring of another epoch is resumed, not started again. */
  epoch?: number;
  /** The server snooze `until` this occurrence follows: receiving the same value again starts no new round (2.4 ③). */
  serverUntil?: number;
  why: RingWhy;
  /** The latest server item (title, memberRevision, snoozeMinutes for W9). */
  item: RingPlanEntry;
}

export type Ledger = ReadonlyMap<string, Occ>;

export interface RingDecision {
  occurrenceId: string;
  alarmId: string;
  cycle: number;
  dueAt: number;
  why: RingWhy;
  /** Minutes after the due time (rounded down); 0 when on time. */
  lateMinutes: number;
  item: RingPlanEntry;
  /** W11: continuing a ring another leader started at this time (its tab closed or froze); it ends at startedAt + RING_MS. */
  resumedFrom?: number;
}

/** A ring stops by itself 10 minutes after it started (W9 auto end, counted from the first start, also after a takeover). */
export const RING_MS = 10 * 60_000;

const ms = (iso: string) => Date.parse(iso);

/** The server snooze an item carries: the later of my own (phone or “all my devices”) and a group snooze in force. */
function serverSnooze(item: RingPlanEntry): { until: number; why: RingWhy } | null {
  const own = item.ownState === 'SNOOZED' && item.snoozeUntil ? ms(item.snoozeUntil) : null;
  const group = item.remoteStopped?.type === 'SNOOZE' && item.remoteStopped.until ? ms(item.remoteStopped.until) : null;
  if (own === null && group === null) return null;
  if (group === null || (own !== null && own >= group)) return { until: own!, why: 'serverSnooze' };
  return { until: group, why: 'groupSnooze' };
}

/**
 * The ledger after a new plan (2.4 reconcile, before any round is decided): dismissed on the server (my phone, “all my devices”,
 * a group dismiss in force) ends the occurrence; a server snooze `until` not followed yet stops the current round and moves
 * the next one there (also after a missed round); otherwise what this browser had stays. Alarms turned off here keep their row,
 * marked `off` (review M1: turning one on again must not start a round it already started); occurrences gone from the plan
 * (expired, deleted, left) are dropped — except one ringing now, which W9 ends. A server snooze starts a round only while its
 * `until` is still ahead; one already over is only recorded (review H1).
 */
export function reconcile(prev: Ledger, plan: RingPlan, isOff: (alarmId: string) => boolean, now: number): Map<string, Occ> {
  const next = new Map<string, Occ>();
  for (const item of plan.items) {
    const expiresAt = ms(item.expiresAt);
    if (now >= expiresAt) continue;
    const kept = prev.get(item.occurrenceId);
    // A round whose late window passed while its alarm was off here was not missed — it was not to ring (review L-e).
    const lapsed = (o: Occ): Occ => (o.status === 'waiting' && now > o.lateUntil ? { ...o, status: 'passed' } : o);
    if (isOff(item.alarmId)) { next.set(item.occurrenceId, { ...lapsed(kept ?? planned(item)), item, expiresAt, off: true }); continue; }
    const before = kept?.off ? { ...lapsed(kept), off: false } : kept; // on again: the row continues where it was
    if (before?.status === 'ended') { next.set(item.occurrenceId, { ...before, item }); continue; } // a dismiss (here or on the server) is final
    if (item.ownState === 'DISMISSED' || item.remoteStopped?.type === 'DISMISS') {
      const base = before ?? planned(item);
      next.set(item.occurrenceId, { ...base, item, expiresAt, status: 'ended', end: 'dismissed' });
      continue;
    }
    const snooze = serverSnooze(item);
    if (snooze && snooze.until !== before?.serverUntil && snooze.until <= now) {
      // Already over (the phone snoozed and that round has passed): remember the value, ring nothing for it.
      next.set(item.occurrenceId, { ...(before ?? planned(item)), item, expiresAt, serverUntil: snooze.until, status: 'passed' });
      continue;
    }
    if (snooze && snooze.until !== before?.serverUntil) {
      const width = ms(item.lateRingUntil) - ms(item.plannedAt);
      next.set(item.occurrenceId, {
        occurrenceId: item.occurrenceId, alarmId: item.alarmId, cycle: (before?.cycle ?? 0) + 1, dueAt: snooze.until, lateUntil: snooze.until + width,
        expiresAt, status: 'waiting', serverUntil: snooze.until, why: snooze.why, item,
      });
      continue;
    }
    next.set(item.occurrenceId, before ? { ...before, item, expiresAt } : planned(item));
  }
  for (const [id, occ] of prev) if (!next.has(id) && occ.status === 'ringing' && now < occ.expiresAt) next.set(id, occ);
  return next;
}

function planned(item: RingPlanEntry): Occ {
  return {
    occurrenceId: item.occurrenceId, alarmId: item.alarmId, cycle: 0, dueAt: ms(item.plannedAt), lateUntil: ms(item.lateRingUntil),
    expiresAt: ms(item.expiresAt), status: 'waiting', why: 'planned', item,
  };
}

/**
 * Rounds due now (waiting, due time reached, still inside the late window) become `ringing`; waiting rounds past their late
 * window become `missed` (W10 shows them). [nextAt] is the next due time to arm the timer for, or null.
 */
export function decide(ledger: Ledger, now: number, epoch?: number): {
  ledger: Map<string, Occ>; ring: RingDecision[]; resume: RingDecision[]; missed: Occ[]; nextAt: number | null;
} {
  const next = new Map(ledger);
  const ring: RingDecision[] = [];
  const resume: RingDecision[] = [];
  const missed: Occ[] = [];
  let nextAt: number | null = null;
  const wake = (at: number) => { nextAt = nextAt === null ? at : Math.min(nextAt, at); };
  const decision = (occ: Occ): RingDecision => ({ occurrenceId: occ.occurrenceId, alarmId: occ.alarmId, cycle: occ.cycle, dueAt: occ.dueAt, why: occ.why,
    lateMinutes: Math.max(0, Math.floor((now - occ.dueAt) / 60_000)), item: occ.item });
  for (const occ of ledger.values()) {
    if (occ.off) continue; // turned off here: nothing rings, resumes or is missed
    if (occ.status === 'ringing' && occ.startedAt !== undefined) {
      const end = occ.startedAt + RING_MS;
      if (now >= end) { // no answer here in 10 minutes: missed (not an end, 2.4 ⑤)
        const m: Occ = { ...occ, status: 'missed' };
        next.set(occ.occurrenceId, m);
        missed.push(m);
        continue;
      }
      wake(end);
      // Started by another leader (closed, frozen): continue it for the time left (W11).
      if (epoch !== undefined && occ.epoch !== undefined && occ.epoch !== epoch) {
        next.set(occ.occurrenceId, { ...occ, epoch });
        resume.push({ ...decision(occ), resumedFrom: occ.startedAt });
      }
      continue;
    }
    if (occ.status !== 'waiting') continue;
    if (occ.dueAt > now) { wake(occ.dueAt); continue; }
    if (now > occ.lateUntil) {
      const m: Occ = { ...occ, status: 'missed' };
      next.set(occ.occurrenceId, m);
      missed.push(m);
      continue;
    }
    next.set(occ.occurrenceId, { ...occ, status: 'ringing', startedAt: now, ...(epoch !== undefined ? { epoch } : {}) });
    ring.push(decision(occ));
    wake(now + RING_MS);
  }
  ring.sort((a, b) => a.dueAt - b.dueAt);
  return { ledger: next, ring, resume, missed, nextAt };
}
