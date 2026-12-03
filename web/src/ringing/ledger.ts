import type { RingPlan, RingPlanEntry } from '../api';

/*
 * Which ring of which occurrence is due in this browser (W8, web-ringing-plan 2.4). Pure functions over the server's
 * `/ring-plan` items — the web never plans occurrences itself — and the browser's in-memory ledger of rings. Times are on the
 * server clock (ms). W11 keeps the ledger in IndexedDB with the leader epoch (CAS); W9 adds this browser's dismiss/snooze and the
 * view every tab's ring screen and bands draw from.
 */

/** Where a ring comes from: the planned time, or a snooze that moves the next ring. */
export type RingWhy = 'planned' | 'serverSnooze' | 'groupSnooze' | 'localSnooze';

/**
 * Who ended or snoozed a round (W9 toasts and the snooze band): this browser only, “all my devices” sent from this browser, my
 * phone (or another device of mine), a group command in force.
 */
export type StopBy = 'here' | 'all' | 'phone' | 'group';

/** “이 브라우저만” snoozes of one occurrence in this browser — counted apart from the server's snooze count (W-D2, design). */
export const LOCAL_SNOOZES = 3;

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
  /** Minutes late when this round started (W10 “N분 늦게 울려요”). */
  lateMinutes?: number;
  /** This round continues a ring another leader tab started (W11). */
  resumed?: boolean;
  /** “이 브라우저만” snoozes used for this occurrence here. */
  localSnoozes?: number;
  /** Who ended the occurrence or snoozed into the current round (W9). */
  by?: StopBy;
  /**
   * W10: the due time of a round that passed its late window without ringing here (the tab slept or the PC was off). Kept
   * through later rounds (a server snooze afterwards still rings, the band stays) until the occurrence expires or “확인”.
   */
  missedDue?: number;
  missedSeen?: boolean;
  /** Its one silent notification was shown (W10 review L5: not again after a reload or a takeover). */
  missedNotified?: boolean;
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
export function reconcile(prev: Ledger, plan: RingPlan, isOff: (alarmId: string) => boolean, now: number,
  sentHere: (occurrenceId: string) => boolean = () => false): Map<string, Occ> {
  const own = (id: string): StopBy => (sentHere(id) ? 'all' : 'phone');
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
      const by = item.ownState === 'DISMISSED' ? own(item.occurrenceId) : 'group';
      next.set(item.occurrenceId, { ...base, item, expiresAt, status: 'ended', end: 'dismissed', by });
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
        expiresAt, status: 'waiting', serverUntil: snooze.until, why: snooze.why, item, localSnoozes: before?.localSnoozes,
        by: snooze.why === 'groupSnooze' ? 'group' : own(item.occurrenceId), missedDue: before?.missedDue, missedSeen: before?.missedSeen,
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
    if (!occ.item) continue; // kept as keys only after a session ended (W13 review L1): only a plan read gives it an alarm again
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
        next.set(occ.occurrenceId, { ...occ, epoch, resumed: true });
        resume.push({ ...decision(occ), resumedFrom: occ.startedAt });
      }
      continue;
    }
    if (occ.status !== 'waiting') continue;
    if (occ.dueAt > now) { wake(occ.dueAt); continue; }
    if (now > occ.lateUntil) {
      const m: Occ = { ...occ, status: 'missed', missedDue: occ.dueAt };
      next.set(occ.occurrenceId, m);
      missed.push(m);
      continue;
    }
    const started = decision(occ);
    next.set(occ.occurrenceId, { ...occ, status: 'ringing', startedAt: now, lateMinutes: started.lateMinutes, resumed: false, ...(epoch !== undefined ? { epoch } : {}) });
    ring.push(started);
    wake(now + RING_MS);
  }
  ring.sort((a, b) => a.dueAt - b.dueAt);
  return { ledger: next, ring, resume, missed, nextAt };
}

/**
 * “이 브라우저만” 해제 (W9, W-D4): the ringing round — or a snoozed round waiting here (the band's “스누즈 끝내기”) — ends in
 * this browser only; nothing goes to the server. Final like a server dismiss: receiving the same server snooze `until` again does
 * not ring it again. Null when that round is not there any more (another tab or the server got there first).
 */
export function dismissHere(ledger: Ledger, occurrenceId: string, cycle: number): Map<string, Occ> | null {
  const occ = ledger.get(occurrenceId);
  if (!occ || occ.cycle !== cycle || !(occ.status === 'ringing' || occ.status === 'waiting')) return null;
  const next = new Map(ledger);
  next.set(occurrenceId, { ...occ, status: 'ended', end: 'dismissed', by: 'here' });
  return next;
}

/** This snooze's lengths (shared `Participation.SNOOZE_STEPS`, PRD 3.1 개정 10): −/+ on the ring screen, the setting unchanged. */
export const SNOOZE_STEPS: readonly number[] = [1, 2, 3, 4, 5, 10, 15, 20, 25, 30];

/**
 * The lengths that end before the occurrence closes at [now] (server time), and the one shown: [chosen] when it fits, else the
 * longest that fits below it, else the shortest (shared/ui RingScreen: the choice steps down when time runs short). Empty: no
 * snooze fits.
 */
export function snoozeFit(chosen: number, expiresAt: number, now: number): { steps: number[]; minutes: number } {
  const steps = SNOOZE_STEPS.filter((m) => now + m * 60_000 < expiresAt);
  const minutes = steps.includes(chosen) ? chosen : [...steps].reverse().find((m) => m <= chosen) ?? steps[0] ?? chosen;
  return { steps, minutes };
}

/** A “이 브라우저만” snooze: done for [minutes] (fewer than asked when the occurrence closes sooner), or why not. */
export type SnoozeHere = { ledger: Map<string, Occ>; minutes: number } | { refused: 'gone' | 'closes' };

/**
 * “이 브라우저만” 스누즈 (W9): the ringing round stops and the next cycle — always a new one, waiting (W11 review M2: a cycle
 * starts once) — is due [minutes] (chosen on the ring screen) or [snoozeMinutes] (the member's setting) from [now], the server's
 * time when it is carried out; at most [LOCAL_SNOOZES] per occurrence in this browser. A later server snooze or dismiss still
 * wins (2.4 ④). Checked against the occurrence's close at that moment (Codex M4: the screen's choice may be seconds old): a
 * length that no longer ends before it steps down to the longest that does (said in the answer), none that does is `closes`.
 * `gone`: that round is not there any more (another tab or the server got there first).
 */
export function snoozeHere(ledger: Ledger, occurrenceId: string, cycle: number, now: number, minutes?: number): SnoozeHere {
  const occ = ledger.get(occurrenceId);
  if (!occ || occ.cycle !== cycle || occ.status !== 'ringing' || (occ.localSnoozes ?? 0) >= LOCAL_SNOOZES) return { refused: 'gone' };
  const width = occ.lateUntil - occ.dueAt;
  // [minutes]: this snooze only, from the ring screen's −/+ (PRD 3.1 개정 10); the setting is not changed.
  const asked = minutes ?? occ.item.snoozeMinutes;
  const ends = (m: number) => now + m * 60_000 < occ.expiresAt;
  const taken = ends(asked) ? asked : [...SNOOZE_STEPS].reverse().find((m) => m < asked && ends(m));
  if (taken === undefined) return { refused: 'closes' };
  const dueAt = now + taken * 60_000;
  const next = new Map(ledger);
  next.set(occurrenceId, {
    occurrenceId, alarmId: occ.alarmId, cycle: occ.cycle + 1, dueAt, lateUntil: dueAt + width, expiresAt: occ.expiresAt, status: 'waiting',
    why: 'localSnooze', item: occ.item, serverUntil: occ.serverUntil, localSnoozes: (occ.localSnoozes ?? 0) + 1, by: 'here',
    missedDue: occ.missedDue, missedSeen: occ.missedSeen,
  });
  return { ledger: next, minutes: taken };
}

/** A round ringing now, as the ring screen shows it (W9). */
export interface RingingRound {
  occurrenceId: string;
  alarmId: string;
  cycle: number;
  item: RingPlanEntry;
  startedAt: number;
  /** It stops by itself here (startedAt + 10 minutes). */
  endsAt: number;
  lateMinutes: number;
  resumed: boolean;
  /** “이 브라우저만” snoozes left for this occurrence here. */
  snoozesLeft: number;
}

/** A round waiting after a snooze (the band “{name} · {time}에 다시 울려요”). */
export interface SnoozedRound {
  occurrenceId: string;
  alarmId: string;
  cycle: number;
  item: RingPlanEntry;
  until: number;
  by: StopBy;
}

/** W10: an alarm this browser missed (never rang here inside its late window), until it expires or “확인”. */
export interface MissedRound {
  occurrenceId: string;
  alarmId: string;
  item: RingPlanEntry;
  dueAt: number;
  /** Its notification was already shown (by this or an earlier leader). */
  notified: boolean;
}

/** What every tab of this browser shows (the leader makes it, W11 shares it). */
export interface RingView {
  ringing: RingingRound[];
  snoozed: SnoozedRound[];
  missed: MissedRound[];
  /**
   * Server time minus this PC's clock (ms), as the leader measured it: what the ring screen counts with (Codex M4: a PC clock
   * off by minutes must not offer a snooze that ends after the occurrence closes). Absent: 0.
   */
  clockOffsetMs?: number;
}

export const EMPTY_VIEW: RingView = { ringing: [], snoozed: [], missed: [] };

export function viewOf(ledger: Ledger, now: number): RingView {
  const ringing: RingingRound[] = [];
  const snoozed: SnoozedRound[] = [];
  const missed: MissedRound[] = [];
  for (const occ of ledger.values()) {
    if (occ.off) continue; // turned off here: no screen, band or missed alarm for it
    if (occ.missedDue !== undefined && !occ.missedSeen && occ.status !== 'ended' && now < occ.expiresAt) {
      missed.push({ occurrenceId: occ.occurrenceId, alarmId: occ.alarmId, item: occ.item, dueAt: occ.missedDue, notified: occ.missedNotified === true });
    }
    if (occ.status === 'ringing' && occ.startedAt !== undefined) {
      ringing.push({ occurrenceId: occ.occurrenceId, alarmId: occ.alarmId, cycle: occ.cycle, item: occ.item, startedAt: occ.startedAt,
        endsAt: occ.startedAt + RING_MS, lateMinutes: occ.lateMinutes ?? 0, resumed: occ.resumed === true,
        snoozesLeft: Math.max(0, LOCAL_SNOOZES - (occ.localSnoozes ?? 0)) });
    } else if (occ.status === 'waiting' && occ.cycle > 0 && occ.dueAt > now) {
      snoozed.push({ occurrenceId: occ.occurrenceId, alarmId: occ.alarmId, cycle: occ.cycle, item: occ.item, until: occ.dueAt,
        by: occ.why === 'localSnooze' ? 'here' : occ.why === 'groupSnooze' ? 'group' : occ.by ?? 'phone' });
    }
  }
  ringing.sort((a, b) => a.startedAt - b.startedAt || a.occurrenceId.localeCompare(b.occurrenceId));
  snoozed.sort((a, b) => a.until - b.until);
  missed.sort((a, b) => a.dueAt - b.dueAt);
  return { ringing, snoozed, missed };
}

/** A ringing round the server stopped (W9 toast): dismissed, or snoozed to [until]. */
export interface StoppedRound {
  occurrenceId: string;
  alarmId: string;
  kind: 'dismiss' | 'snooze';
  by: StopBy;
  until?: number;
}

/** Rounds ringing in [before] that a new plan ended or snoozed in [after] (not local actions: those say so themselves). */
export function stoppedBy(before: Ledger, after: Ledger): StoppedRound[] {
  const out: StoppedRound[] = [];
  for (const old of before.values()) {
    if (old.status !== 'ringing') continue;
    const now = after.get(old.occurrenceId);
    if (!now || now.status === 'ringing') continue;
    if (now.status === 'ended' && now.by && now.by !== 'here') out.push({ occurrenceId: old.occurrenceId, alarmId: old.alarmId, kind: 'dismiss', by: now.by });
    else if (now.cycle > old.cycle && now.why !== 'localSnooze') {
      out.push({ occurrenceId: old.occurrenceId, alarmId: old.alarmId, kind: 'snooze', by: now.why === 'groupSnooze' ? 'group' : now.by ?? 'phone', until: now.dueAt });
    }
  }
  return out;
}

/** W10 “확인” on a missed alarm's band: it is not shown again (the occurrence itself is untouched). */
export function ackMissed(ledger: Ledger, occurrenceId: string): Map<string, Occ> | null {
  const occ = ledger.get(occurrenceId);
  if (!occ || occ.missedDue === undefined || occ.missedSeen) return null;
  const next = new Map(ledger);
  next.set(occurrenceId, { ...occ, missedSeen: true });
  return next;
}

/** W10 review L5: the missed alarm's silent notification was shown — kept, so a reload or a new leader does not show it again. */
export function markMissedNotified(ledger: Ledger, occurrenceId: string): Map<string, Occ> | null {
  const occ = ledger.get(occurrenceId);
  if (!occ || occ.missedDue === undefined || occ.missedNotified) return null;
  const next = new Map(ledger);
  next.set(occurrenceId, { ...occ, missedNotified: true });
  return next;
}

/**
 * “내 기기 모두” was accepted by the server (W9 review L3): stop that round here at once instead of waiting for the next read —
 * dismissed, or the next cycle at the server's snooze [until] (recorded as the server `until`, so reading it again starts nothing
 * new). Null when that round moved on meanwhile.
 */
export function settledByAll(ledger: Ledger, occurrenceId: string, cycle: number, type: 'DISMISS' | 'SNOOZE', until?: number): Map<string, Occ> | null {
  const occ = ledger.get(occurrenceId);
  if (!occ || occ.cycle !== cycle || occ.status === 'ended') return null;
  const next = new Map(ledger);
  if (type === 'DISMISS' || until === undefined) {
    next.set(occurrenceId, { ...occ, status: 'ended', end: 'dismissed', by: 'all' });
    return next;
  }
  const width = occ.lateUntil - occ.dueAt;
  next.set(occurrenceId, {
    occurrenceId, alarmId: occ.alarmId, cycle: occ.cycle + 1, dueAt: until, lateUntil: until + width, expiresAt: occ.expiresAt, status: 'waiting',
    why: 'serverSnooze', serverUntil: until, item: occ.item, localSnoozes: occ.localSnoozes, by: 'all', missedDue: occ.missedDue, missedSeen: occ.missedSeen,
    missedNotified: occ.missedNotified,
  });
  return next;
}
