import { describe, expect, it } from 'vitest';
import type { RingPlan, RingPlanEntry } from '../api';
import { ackMissed, decide, dismissHere, LOCAL_SNOOZES, reconcile, RING_MS, snoozeHere, stoppedBy, viewOf, type Ledger, type Occ } from './ledger';

const T0 = Date.parse('2026-10-20T22:00:00Z'); // 07:00 Seoul
const MIN = 60_000;
const iso = (t: number) => new Date(t).toISOString();

function item(id: string, o: Partial<RingPlanEntry> & { at?: number } = {}): RingPlanEntry {
  const at = o.at ?? T0;
  return {
    occurrenceId: id, alarmId: `a-${id}`, scheduleVersion: '1', plannedAt: iso(at), expiresAt: iso(at + 60 * MIN), lateRingUntil: iso(at + 10 * MIN),
    title: 'Wake', scope: 'PERSONAL', localLabel: '07:00', ownState: 'NONE', snoozeCount: 0, remoteSnoozeCount: 0, memberRevision: '1',
    snoozeMinutes: 5, dismissScope: 'SELF_DEVICES', snoozeScope: 'SELF_DEVICES', ...o,
  } as RingPlanEntry;
}
const plan = (...items: RingPlanEntry[]): RingPlan => ({
  userId: 'u', serverNow: iso(T0), generatedAt: iso(T0), cursor: '1', from: iso(T0 - 60 * MIN), to: iso(T0 + 48 * 60 * MIN), truncated: false, items,
});
const none = () => false;
const empty: Ledger = new Map();

describe('W8 ledger: which round rings (server fields only, web-ringing-plan 2.4)', () => {
  it('the planned time rings once, on time; the next due time is armed', () => {
    const l = reconcile(empty, plan(item('o1'), item('o2', { at: T0 + 30 * MIN })), none, T0 - MIN);
    const before = decide(l, T0 - MIN);
    expect(before.ring).toEqual([]);
    expect(before.nextAt).toBe(T0);
    const at = decide(before.ledger, T0);
    expect(at.ring.map((d) => [d.occurrenceId, d.cycle, d.lateMinutes, d.why])).toEqual([['o1', 0, 0, 'planned']]);
    expect(at.nextAt).toBe(T0 + 10 * MIN); // the ring's own end (10 minutes) comes before o2
    expect(decide(at.ledger, T0 + 5_000).ring).toEqual([]); // once per round
    // A new plan keeps the round rung (no second ring after a refresh).
    expect(decide(reconcile(at.ledger, plan(item('o1'), item('o2', { at: T0 + 30 * MIN })), none, T0 + MIN), T0 + MIN).ring).toEqual([]);
  });

  it('late inside the late window rings with the delay; past it is missed (W10), not rung', () => {
    const l = reconcile(empty, plan(item('o1'), item('o2', { at: T0 - 20 * MIN })), none, T0 + 7 * MIN);
    const d = decide(l, T0 + 7 * MIN);
    expect(d.ring.map((r) => [r.occurrenceId, r.lateMinutes])).toEqual([['o1', 7]]);
    expect(d.missed.map((m) => m.occurrenceId)).toEqual(['o2']);
  });

  it('alarms turned off in this browser, expired and dismissed occurrences do not ring', () => {
    const l = reconcile(empty, plan(item('off'), item('gone', { at: T0 - 61 * MIN }), item('phone', { ownState: 'DISMISSED' }),
      item('group', { remoteStopped: { type: 'DISMISS' } })), (a) => a === 'a-off', T0);
    expect([...l.keys()].sort()).toEqual(['group', 'off', 'phone']); // the off alarm's row stays, marked (review M1)
    expect(l.get('off')!.off).toBe(true);
    expect(decide(l, T0).ring).toEqual([]);
  });

  it('[W13 review L1] rows kept without their alarm (signed out: keys only) never ring, resume or turn missed', () => {
    const bare = (id: string, o: Partial<Occ> = {}): Occ => ({ occurrenceId: id, alarmId: `a-${id}`, cycle: 0, dueAt: T0, lateUntil: T0 + 10 * MIN,
      expiresAt: T0 + 60 * MIN, status: 'waiting', why: 'planned', item: undefined as unknown as Occ['item'], ...o });
    const l: Ledger = new Map([['due', bare('due')], ['late', bare('late', { dueAt: T0 - 20 * MIN, lateUntil: T0 - 10 * MIN })],
      ['other', bare('other', { status: 'ringing', startedAt: T0 - MIN, epoch: 1 })], ['over', bare('over', { status: 'ringing', startedAt: T0 - RING_MS })]]);
    const d = decide(l, T0, 2);
    expect([d.ring, d.resume, d.missed, d.nextAt]).toEqual([[], [], [], null]);
    expect(d.ledger).toEqual(l);
  });

  it('[W11 review L-e] off while its late window passed, then on again: not reported missed (it was not to ring)', () => {
    const off = reconcile(empty, plan(item('o1')), (a) => a === 'a-o1', T0 - MIN); // off before its time
    const on = reconcile(off, plan(item('o1')), none, T0 + 15 * MIN); // on again after the late window (+10 min)
    expect(on.get('o1')).toMatchObject({ status: 'passed', off: false });
    const decided = decide(on, T0 + 15 * MIN);
    expect(decided.missed).toEqual([]);
    expect(decided.ring).toEqual([]);
    // Still off when the window passes, then read again: passed as well.
    expect(reconcile(off, plan(item('o1')), (a) => a === 'a-o1', T0 + 15 * MIN).get('o1')).toMatchObject({ status: 'passed', off: true });
  });

  it('[W11 review M1] off then on again inside the late window: a round already rung does not start again; one not rung yet still rings', () => {
    const rung = decide(reconcile(empty, plan(item('o1')), none, T0), T0).ledger; // o1 rings at T0
    const off = reconcile(rung, plan(item('o1')), (a) => a === 'a-o1', T0 + MIN); // turned off here, the plan read again
    expect(off.get('o1')).toMatchObject({ off: true, status: 'ringing', cycle: 0 });
    expect(decide(off, T0 + 2 * MIN)).toMatchObject({ ring: [], resume: [], missed: [] }); // off: nothing rings or is missed
    const on = reconcile(off, plan(item('o1')), none, T0 + 3 * MIN); // on again, still inside the late window
    expect(on.get('o1')).toMatchObject({ off: false, status: 'ringing', cycle: 0 });
    expect(decide(on, T0 + 3 * MIN).ring).toEqual([]); // not a new round 0
    const waiting = reconcile(reconcile(empty, plan(item('o2', { at: T0 + 5 * MIN })), (a) => a === 'a-o2', T0), plan(item('o2', { at: T0 + 5 * MIN })), none, T0 + MIN);
    expect(decide(waiting, T0 + 5 * MIN).ring.map((d) => d.occurrenceId)).toEqual(['o2']);
  });

  it('a server snooze moves the next round to its until; the same until again starts nothing; a later one does', () => {
    let l = reconcile(empty, plan(item('o1')), none, T0);
    l = decide(l, T0).ledger; // ringing round 0
    const until = T0 + 5 * MIN;
    l = reconcile(l, plan(item('o1', { ownState: 'SNOOZED', snoozeUntil: iso(until) })), none, T0 + MIN);
    expect(l.get('o1')).toMatchObject({ cycle: 1, dueAt: until, status: 'waiting', why: 'serverSnooze' });
    expect(decide(l, T0 + 2 * MIN).nextAt).toBe(until);
    l = decide(l, until).ledger;
    expect(l.get('o1')).toMatchObject({ cycle: 1, status: 'ringing' });
    // Received again (another refresh): same until → no new round.
    l = reconcile(l, plan(item('o1', { ownState: 'SNOOZED', snoozeUntil: iso(until) })), none, until + MIN);
    expect(l.get('o1')).toMatchObject({ cycle: 1, status: 'ringing' });
    const later = until + 10 * MIN;
    l = reconcile(l, plan(item('o1', { ownState: 'SNOOZED', snoozeUntil: iso(later) })), none, until + 2 * MIN);
    expect(l.get('o1')).toMatchObject({ cycle: 2, dueAt: later });
  });

  it('a phone snooze received before the timer: the planned round does not ring, the snooze round does', () => {
    const until = T0 + 9 * MIN;
    const l = reconcile(empty, plan(item('o1', { ownState: 'SNOOZED', snoozeUntil: iso(until) })), none, T0 - MIN);
    expect(decide(l, T0).ring).toEqual([]);
    expect(decide(l, until).ring.map((r) => [r.cycle, r.why])).toEqual([[1, 'serverSnooze']]);
  });

  it('a group snooze in force rings at its until; the later of own and group wins', () => {
    const own = T0 + 5 * MIN; const group = T0 + 8 * MIN;
    const l = reconcile(empty, plan(item('o1', { ownState: 'SNOOZED', snoozeUntil: iso(own), remoteStopped: { type: 'SNOOZE', until: iso(group) } })), none, T0);
    expect(l.get('o1')).toMatchObject({ dueAt: group, why: 'groupSnooze' });
  });

  it('missed is not an end: a server snooze received afterwards rings the next round (2.4 ⑤)', () => {
    let l = reconcile(empty, plan(item('o1')), none, T0 + 11 * MIN);
    l = decide(l, T0 + 11 * MIN).ledger;
    expect(l.get('o1')!.status).toBe('missed');
    const until = T0 + 20 * MIN;
    l = reconcile(l, plan(item('o1', { ownState: 'SNOOZED', snoozeUntil: iso(until) })), none, T0 + 12 * MIN);
    expect(decide(l, until).ring.map((r) => r.cycle)).toEqual([1]);
  });

  it('a dismiss is final: a snooze received after it starts no round', () => {
    let l = reconcile(empty, plan(item('o1', { ownState: 'DISMISSED' })), none, T0);
    l = reconcile(l, plan(item('o1', { remoteStopped: { type: 'SNOOZE', until: iso(T0 + 5 * MIN) } })), none, T0 + MIN);
    expect(l.get('o1')).toMatchObject({ status: 'ended', end: 'dismissed' });
    expect(decide(l, T0 + 5 * MIN).ring).toEqual([]);
  });

  it('a ringing occurrence that left the plan stays until it expires (W9 ends it); others leave', () => {
    let l = reconcile(empty, plan(item('o1'), item('o2', { at: T0 + 30 * MIN })), none, T0);
    l = decide(l, T0).ledger;
    l = reconcile(l, plan(), none, T0 + MIN);
    expect([...l.keys()]).toEqual(['o1']);
    expect(reconcile(l, plan(), none, T0 + 61 * MIN).size).toBe(0);
  });

  it('[H1] a server snooze whose until already passed: recorded, starts no round, and the planned round does not ring either', () => {
    let l = reconcile(empty, plan(item('o1')), none, T0 - MIN);
    const passed = T0 + 5 * MIN;
    l = reconcile(l, plan(item('o1', { ownState: 'SNOOZED', snoozeUntil: iso(passed) })), none, passed + 1_000);
    expect(l.get('o1')).toMatchObject({ cycle: 0, serverUntil: passed });
    expect(decide(l, passed + 1_000).ring).toEqual([]);
    // The same value again: still nothing.
    l = reconcile(l, plan(item('o1', { ownState: 'SNOOZED', snoozeUntil: iso(passed) })), none, passed + 2 * MIN);
    expect(decide(l, passed + 2 * MIN).ring).toEqual([]);
    // A later snooze still in the future starts the next round.
    const next = passed + 10 * MIN;
    l = reconcile(l, plan(item('o1', { ownState: 'SNOOZED', snoozeUntil: iso(next) })), none, passed + 3 * MIN);
    expect(decide(l, next).ring.map((r) => r.cycle)).toEqual([1]);
  });

  it('[H1] missed, then a server snooze that already passed: no round', () => {
    let l = reconcile(empty, plan(item('o1')), none, T0 + 11 * MIN);
    l = decide(l, T0 + 11 * MIN).ledger;
    const passed = T0 + 12 * MIN;
    l = reconcile(l, plan(item('o1', { ownState: 'SNOOZED', snoozeUntil: iso(passed) })), none, passed + 30_000);
    expect(decide(l, passed + 30_000).ring).toEqual([]);
    expect(l.get('o1')!.status).not.toBe('waiting');
  });

  it('[W11] a ring ends by itself after 10 minutes (missed, not an end); another epoch’s ring is resumed once for the time left', () => {
    let l = reconcile(empty, plan(item('o1')), none, T0);
    l = decide(l, T0, 1).ledger;
    expect(l.get('o1')).toMatchObject({ status: 'ringing', startedAt: T0, epoch: 1 });
    const takeover = decide(l, T0 + 3 * MIN, 2); // the leader tab closed; this tab leads with epoch 2
    expect(takeover.resume.map((d) => [d.occurrenceId, d.resumedFrom])).toEqual([['o1', T0]]);
    expect(takeover.ring).toEqual([]);
    expect(decide(takeover.ledger, T0 + 4 * MIN, 2).resume).toEqual([]); // once
    const end = decide(takeover.ledger, T0 + RING_MS, 2);
    expect(end.missed.map((m) => m.occurrenceId)).toEqual(['o1']);
  });
});

describe('W9 this browser\'s answers and the view every tab draws', () => {
  const ringing = (at = T0) => decide(reconcile(empty, plan(item('o1', { at })), none, at), at).ledger;

  it('dismiss here ends the occurrence (no server call); the same server snooze again does not ring it', () => {
    const l = dismissHere(ringing(), 'o1', 0)!;
    expect(l.get('o1')).toMatchObject({ status: 'ended', end: 'dismissed', by: 'here' });
    expect(viewOf(l, T0).ringing).toEqual([]);
    const again = reconcile(l, plan(item('o1', { ownState: 'SNOOZED', snoozeUntil: iso(T0 + 5 * MIN) })), none, T0 + MIN);
    expect(decide(again, T0 + 6 * MIN).ring).toEqual([]);
    expect(dismissHere(l, 'o1', 0)).toBeNull(); // already ended: another tab's press finds nothing
  });

  it('snooze here is always the next cycle, waiting (review M2), at the member\'s interval; three per occurrence here', () => {
    let l: Ledger = ringing();
    for (let k = 0; k < LOCAL_SNOOZES; k++) {
      const now = T0 + k * 6 * MIN;
      const done = snoozeHere(l, 'o1', k, now);
      if ('refused' in done) throw new Error('refused');
      expect(done.minutes).toBe(5);
      const next = done.ledger;
      expect(next.get('o1')).toMatchObject({ cycle: k + 1, status: 'waiting', why: 'localSnooze', dueAt: now + 5 * MIN, localSnoozes: k + 1 });
      expect(viewOf(next, now).snoozed).toEqual([expect.objectContaining({ cycle: k + 1, until: now + 5 * MIN, by: 'here' })]);
      const rung = decide(next, now + 5 * MIN);
      expect(rung.ring.map((d) => [d.occurrenceId, d.cycle])).toEqual([['o1', k + 1]]);
      l = rung.ledger;
    }
    expect(viewOf(l, T0 + 18 * MIN).ringing[0].snoozesLeft).toBe(0);
    expect(snoozeHere(l, 'o1', LOCAL_SNOOZES, T0 + 18 * MIN)).toEqual({ refused: 'gone' });
  });

  it('[Codex M4] a snooze here is checked against the occurrence\'s close when it is carried out: a shorter length, or none', () => {
    const l: Ledger = ringing();
    const closes = l.get('o1')!.expiresAt;
    // 12 minutes left: 15 asked does not end before the close, 10 does — taken and said.
    const shorter = snoozeHere(l, 'o1', 0, closes - 12 * MIN, 15);
    expect(shorter).toMatchObject({ minutes: 10 });
    if ('refused' in shorter) throw new Error('refused');
    expect(shorter.ledger.get('o1')).toMatchObject({ cycle: 1, status: 'waiting', dueAt: closes - 2 * MIN });
    // 10 asked with exactly 10 left: ends AT the close, not before — 5.
    expect(snoozeHere(l, 'o1', 0, closes - 10 * MIN, 10)).toMatchObject({ minutes: 5 });
    // Less than a minute left: nothing fits.
    expect(snoozeHere(l, 'o1', 0, closes - 30_000, 1)).toEqual({ refused: 'closes' });
    // The member's own length (5) when the screen chose none.
    expect(snoozeHere(l, 'o1', 0, closes - 60 * MIN)).toMatchObject({ minutes: 5 });
  });

  it('the view: ringing rounds (late, resumed, snoozes left), rounds waiting after a snooze, nothing for alarms turned off here', () => {
    const late = decide(reconcile(empty, plan(item('o1')), none, T0 + 3 * MIN), T0 + 3 * MIN).ledger;
    expect(viewOf(late, T0 + 3 * MIN).ringing).toEqual([expect.objectContaining({ occurrenceId: 'o1', cycle: 0, lateMinutes: 3, resumed: false,
      snoozesLeft: LOCAL_SNOOZES, endsAt: T0 + 3 * MIN + RING_MS })]);
    const off = reconcile(late, plan(item('o1')), (a) => a === 'a-o1', T0 + 4 * MIN);
    expect(viewOf(off, T0 + 4 * MIN)).toEqual({ ringing: [], snoozed: [], missed: [] });
  });

  it('a ring the server stopped says who: my phone, “all my devices” sent here, a group command', () => {
    const r = ringing();
    const phone = reconcile(r, plan(item('o1', { ownState: 'DISMISSED' })), none, T0 + MIN);
    expect(stoppedBy(r, phone)).toEqual([{ occurrenceId: 'o1', alarmId: 'a-o1', kind: 'dismiss', by: 'phone' }]);
    const all = reconcile(r, plan(item('o1', { ownState: 'SNOOZED', snoozeUntil: iso(T0 + 9 * MIN) })), none, T0 + MIN, () => true);
    expect(stoppedBy(r, all)).toEqual([{ occurrenceId: 'o1', alarmId: 'a-o1', kind: 'snooze', by: 'all', until: T0 + 9 * MIN }]);
    const group = reconcile(r, plan(item('o1', { remoteStopped: { type: 'SNOOZE', until: iso(T0 + 7 * MIN) } })), none, T0 + MIN);
    expect(stoppedBy(r, group)).toEqual([{ occurrenceId: 'o1', alarmId: 'a-o1', kind: 'snooze', by: 'group', until: T0 + 7 * MIN }]);
    expect(stoppedBy(r, dismissHere(r, 'o1', 0)!)).toEqual([]); // this browser's own press says so itself
  });
});

describe('W10 missed alarms', () => {
  it('a round that passed its late window without ringing here is shown until it expires or “확인”; a phone dismiss before it never is', () => {
    const l = decide(reconcile(empty, plan(item('o1'), item('o2', { ownState: 'DISMISSED' })), none, T0 + 20 * MIN), T0 + 20 * MIN).ledger;
    expect(viewOf(l, T0 + 20 * MIN).missed).toEqual([expect.objectContaining({ occurrenceId: 'o1', dueAt: T0 })]);
    expect(viewOf(l, T0 + 61 * MIN).missed).toEqual([]); // expired
    expect(viewOf(ackMissed(l, 'o1')!, T0 + 20 * MIN).missed).toEqual([]);
    expect(ackMissed(ackMissed(l, 'o1')!, 'o1')).toBeNull();
  });

  it('a server snooze after the miss rings the next cycle; the band stays (2.4 ⑤)', () => {
    const missed = decide(reconcile(empty, plan(item('o1')), none, T0 + 20 * MIN), T0 + 20 * MIN).ledger;
    const snoozed = reconcile(missed, plan(item('o1', { ownState: 'SNOOZED', snoozeUntil: iso(T0 + 25 * MIN) })), none, T0 + 21 * MIN);
    expect(viewOf(snoozed, T0 + 21 * MIN).missed).toHaveLength(1);
    const rung = decide(snoozed, T0 + 25 * MIN);
    expect(rung.ring.map((d) => d.cycle)).toEqual([1]);
    expect(viewOf(rung.ledger, T0 + 25 * MIN).missed).toHaveLength(1);
  });

  it('a ring that ended by itself after 10 minutes is not a missed alarm (it rang here)', () => {
    const rang = decide(decide(reconcile(empty, plan(item('o1')), none, T0), T0).ledger, T0 + RING_MS);
    expect(rang.missed.map((o) => o.occurrenceId)).toEqual(['o1']);
    expect(viewOf(rang.ledger, T0 + RING_MS).missed).toEqual([]);
  });
});
