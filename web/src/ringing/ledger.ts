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
   * waiting → ringing (decided here) → W9: ended / snoozedHere / missed (10 minutes without an answer). `missed` is not an end:
   * a later server snooze rings the next round (2.4 ⑤). `passed`: the server snoozed it and that snooze is already over —
   * nothing to ring now (not the planned round either), but a later future snooze still rings (review H1).
   */
  status: 'waiting' | 'ringing' | 'missed' | 'snoozedHere' | 'passed' | 'ended';
  end?: 'dismissed' | 'stopped';
  startedAt?: number;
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
}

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
 * the next one there (also after a missed round); otherwise what this browser had stays. Alarms turned off here, and
 * occurrences gone from the plan (expired, deleted, left), are dropped — except one ringing now, which W9 ends. A server snooze
 * starts a round only while its `until` is still ahead; one already over is only recorded (review H1).
 */
export function reconcile(prev: Ledger, plan: RingPlan, isOff: (alarmId: string) => boolean, now: number): Map<string, Occ> {
  const next = new Map<string, Occ>();
  for (const item of plan.items) {
    if (isOff(item.alarmId)) continue;
    const expiresAt = ms(item.expiresAt);
    if (now >= expiresAt) continue;
    const before = prev.get(item.occurrenceId);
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
export function decide(ledger: Ledger, now: number): { ledger: Map<string, Occ>; ring: RingDecision[]; missed: Occ[]; nextAt: number | null } {
  const next = new Map(ledger);
  const ring: RingDecision[] = [];
  const missed: Occ[] = [];
  let nextAt: number | null = null;
  for (const occ of ledger.values()) {
    if (occ.status !== 'waiting' && occ.status !== 'snoozedHere') continue;
    if (occ.dueAt > now) { nextAt = nextAt === null ? occ.dueAt : Math.min(nextAt, occ.dueAt); continue; }
    if (now > occ.lateUntil) {
      const m: Occ = { ...occ, status: 'missed' };
      next.set(occ.occurrenceId, m);
      missed.push(m);
      continue;
    }
    next.set(occ.occurrenceId, { ...occ, status: 'ringing', startedAt: now });
    ring.push({ occurrenceId: occ.occurrenceId, alarmId: occ.alarmId, cycle: occ.cycle, dueAt: occ.dueAt, why: occ.why,
      lateMinutes: Math.max(0, Math.floor((now - occ.dueAt) / 60_000)), item: occ.item });
  }
  ring.sort((a, b) => a.dueAt - b.dueAt);
  return { ledger: next, ring, missed, nextAt };
}
