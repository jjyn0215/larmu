import { IDBFactory } from 'fake-indexeddb';
import { describe, expect, it } from 'vitest';
import type { Occ } from './ledger';
import { deleteRoundStores, mayStart, openRoundStore } from './roundStore';

const occ = (id: string, o: Partial<Occ> = {}): Occ => ({
  occurrenceId: id, alarmId: `a-${id}`, cycle: 0, dueAt: 1_000, lateUntil: 601_000, expiresAt: 3_601_000, status: 'waiting', why: 'planned',
  item: { occurrenceId: id } as Occ['item'], ...o,
});

describe('W11 round store (IndexedDB, fake-indexeddb)', () => {
  it('each lock holder takes epoch + 1; only the current epoch may write (fencing)', async () => {
    const store = await openRoundStore('u1', new IDBFactory());
    expect(await store.epoch()).toBe(0);
    const first = await store.acquireEpoch();
    const second = await store.acquireEpoch(); // another tab took the lock
    expect([first, second]).toEqual([1, 2]);
    expect(await store.replace([occ('o1')], first)).toBe(false);
    expect(await store.replace([occ('o1')], second)).toBe(true);
    expect([...(await store.all()).keys()]).toEqual(['o1']);
  });

  it('a (occurrence, cycle) starts ringing once; a stale epoch cannot start it; the next cycle can', async () => {
    const store = await openRoundStore('u1', new IDBFactory());
    const e1 = await store.acquireEpoch();
    expect(await store.startRing(occ('o1', { startedAt: 1_000 }), e1)).toBe(true);
    expect(await store.startRing(occ('o1', { startedAt: 2_000 }), e1)).toBe(false); // same round again (another tab, a reload)
    const e2 = await store.acquireEpoch();
    expect(await store.startRing(occ('o1', { cycle: 1, startedAt: 9_000 }), e1)).toBe(false); // the old leader woke up
    expect(await store.startRing(occ('o1', { cycle: 1, startedAt: 9_000 }), e2)).toBe(true);
    expect((await store.all()).get('o1')).toMatchObject({ cycle: 1, status: 'ringing', startedAt: 9_000, epoch: e2 });
  });

  it('a new leader continues a ring the old one started (same cycle and startedAt), once', async () => {
    const store = await openRoundStore('u1', new IDBFactory());
    const e1 = await store.acquireEpoch();
    await store.startRing(occ('o1', { startedAt: 1_000 }), e1);
    const e2 = await store.acquireEpoch();
    expect(await store.resumeRing('o1', 0, 999, e2)).toBe(false); // not that ring
    expect(await store.resumeRing('o1', 0, 1_000, e1)).toBe(false); // fenced
    expect(await store.resumeRing('o1', 0, 1_000, e2)).toBe(true);
    expect((await store.all()).get('o1')!.epoch).toBe(e2);
  });

  it('[W11 review M2] one start rule for both stores: only a waiting cycle (or a later one) starts — a snooze is always the next cycle', () => {
    const o = { occurrenceId: 'o1', alarmId: 'a1', cycle: 1, dueAt: 0, lateUntil: 0, expiresAt: 0, status: 'waiting' as const, why: 'localSnooze' as const, item: {} as never };
    expect(mayStart(undefined, o)).toBe(true);
    expect(mayStart({ ...o, cycle: 0, status: 'ringing' }, o)).toBe(true); // the next cycle
    expect(mayStart({ ...o, status: 'waiting' }, o)).toBe(true);
    for (const status of ['ringing', 'missed', 'passed', 'ended'] as const) expect(mayStart({ ...o, status }, o)).toBe(false);
    expect(mayStart({ ...o, cycle: 2 }, o)).toBe(false);
  });

  it('beats, per-account databases, and clearing keeps the epoch (old tabs stay fenced)', async () => {
    const factory = new IDBFactory();
    const a = await openRoundStore('u1', factory);
    const b = await openRoundStore('u2', factory);
    const e = await a.acquireEpoch();
    await a.replace([occ('o1')], e);
    await a.beat({ epoch: e, at: 5_000 });
    expect(await a.lastBeat()).toEqual({ epoch: e, at: 5_000 });
    expect((await b.all()).size).toBe(0);
    await a.forget(0);
    expect((await a.all()).size).toBe(0); // o1 was still waiting: nothing to keep
    expect(await a.lastBeat()).toBeNull();
    expect(await a.epoch()).toBe(e);
  });

  it('[W13] signing out keeps, without titles, which rounds rang or ended here (until they expire); another account\'s database goes', async () => {
    const factory = new IDBFactory();
    const a = await openRoundStore('u1', factory);
    const e = await a.acquireEpoch();
    await a.replace([{ ...occ('rang'), status: 'ringing', startedAt: 1 }, { ...occ('done'), status: 'ended', end: 'dismissed', by: 'here' },
      occ('waiting'), { ...occ('old'), status: 'ended', expiresAt: 10 },
      { ...occ('snoozed'), cycle: 1, why: 'localSnooze', localSnoozes: 1, dueAt: 301_000, lateUntil: 901_000 }], e);
    await a.savePlan({ plan: {} as never, offset: 0, savedAt: 0 }, e);
    await a.forget(100);
    const kept = await a.all();
    expect([...kept.keys()].sort()).toEqual(['done', 'rang', 'snoozed']);
    expect(kept.get('rang')).toMatchObject({ status: 'ended', end: 'stopped', cycle: 0 });
    expect(kept.get('done')).toMatchObject({ status: 'ended', end: 'dismissed' });
    // [W13 review L1] snoozed here: only this browser knew of the next round, and signing out stops it — not ringing again later.
    expect(kept.get('snoozed')).toMatchObject({ status: 'ended', end: 'stopped', cycle: 1 });
    for (const o of kept.values()) expect(o.item).toBeUndefined(); // no title or other detail of the alarm
    expect(await a.cachedPlan()).toBeNull();
    expect(await a.epoch()).toBe(e);
    a.close();
    const b = await openRoundStore('u2', factory);
    b.close();
    await deleteRoundStores('u2', factory);
    const names = (await factory.databases()).map((d) => d.name);
    expect(names).toEqual(['larmu-ring-u2']);
  });
});
