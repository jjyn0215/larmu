// @vitest-environment jsdom
import 'fake-indexeddb/auto';
import { describe, expect, it } from 'vitest';
import { openRoundStore } from '../ringing/roundStore';
import type { Occ } from '../ringing/ledger';
import { forgetAccountStorage, keepOnlyAccount } from './accountCleanup';
import { forgetAccount, welcomeAccount } from './forgetAccount';
import '../test/dom';

const occ = (id: string, o: Partial<Occ> = {}): Occ => ({
  occurrenceId: id, alarmId: 'a1', cycle: 0, dueAt: 0, lateUntil: 600_000, expiresAt: 3_600_000, status: 'waiting', why: 'planned',
  item: { title: '출근' } as never, ...o,
});
const names = async () => (await indexedDB.databases()).map((d) => d.name).sort();
const make = (name: string) => new Promise<void>((resolve) => { const r = indexedDB.open(name); r.onsuccess = () => { r.result.close(); resolve(); }; });

describe('W13 what this browser keeps after a session ends', () => {
  it('signed out: Firebase\'s heartbeat database goes; the ledger keeps only keys of rounds that rang or ended (no titles)', async () => {
    await make('firebase-heartbeat-database');
    const store = await openRoundStore('u1');
    const e = await store.acquireEpoch();
    await store.replace([occ('rang', { status: 'ringing', startedAt: 1 }), occ('waiting')], e);
    store.close();
    await forgetAccountStorage('u1', 'signedOut', 100);
    expect(await names()).not.toContain('firebase-heartbeat-database');
    const again = await openRoundStore('u1');
    const rows = [...(await again.all()).values()];
    again.close();
    expect(rows.map((o) => [o.occurrenceId, o.status, o.item])).toEqual([['rang', 'ended', undefined]]);
  });

  it('[W13 review L2] the session ran out (“later”): the cached plan goes and the ledger keeps only keys; ringing here and the per-alarm off list stay', async () => {
    localStorage.setItem('larmu.ring.on.u5', 'row-1');
    localStorage.setItem('larmu.ring.off.u5', '["a1"]');
    const later = Date.now() + 3_600_000;
    const store = await openRoundStore('u5');
    const e = await store.acquireEpoch();
    await store.replace([occ('rang', { status: 'ringing', startedAt: 1, expiresAt: later }), occ('waiting', { expiresAt: later })], e);
    await store.savePlan({ plan: {} as never, offset: 0, savedAt: 0 }, e);
    store.close();
    await forgetAccount('u5', 'expired');
    expect(localStorage.getItem('larmu.ring.on.u5')).toBe('row-1');
    expect(localStorage.getItem('larmu.ring.off.u5')).toBe('["a1"]');
    const again = await openRoundStore('u5');
    expect(await again.cachedPlan()).toBeNull();
    expect([...(await again.all()).values()].map((o) => [o.occurrenceId, o.status, o.item])).toEqual([['rang', 'ended', undefined]]);
    // Another tab that only follows the ending touches none of it (the ending tab did).
    await again.savePlan({ plan: {} as never, offset: 0, savedAt: 0 }, e);
    again.close();
    await forgetAccount('u5', 'followed');
    const kept = await openRoundStore('u5');
    expect(await kept.cachedPlan()).not.toBeNull();
    kept.close();
  });

  it('signing out forgets the group owner notices this account saw; the session running out keeps them; signing in drops other accounts\'', async () => {
    localStorage.setItem('larmu.ownerSeen.u6.g1', '2026-12-01T00:00:00Z');
    localStorage.setItem('larmu.ownerSeen.u6.g2', '2026-12-02T00:00:00Z');
    localStorage.setItem('larmu.ownerSeen.u7.g1', '2026-12-01T00:00:00Z');
    localStorage.setItem('larmu.ownerSeen.u66.g1', '2026-12-01T00:00:00Z');
    await forgetAccount('u6', 'expired');
    expect(localStorage.getItem('larmu.ownerSeen.u6.g1')).not.toBeNull();
    await forgetAccount('u6', 'signedOut');
    expect(localStorage.getItem('larmu.ownerSeen.u6.g1')).toBeNull();
    expect(localStorage.getItem('larmu.ownerSeen.u6.g2')).toBeNull();
    expect(localStorage.getItem('larmu.ownerSeen.u66.g1')).not.toBeNull();
    await welcomeAccount('u7');
    expect(localStorage.getItem('larmu.ownerSeen.u66.g1')).toBeNull();
    expect(localStorage.getItem('larmu.ownerSeen.u7.g1')).not.toBeNull();
  });

  it('deleted: that account\'s ledger goes; signing in keeps only the signed-in account\'s', async () => {
    for (const u of ['u2', 'u3', 'u4']) (await openRoundStore(u)).close();
    await forgetAccountStorage('u2', 'deleted');
    expect(await names()).not.toContain('larmu-ring-u2');
    await keepOnlyAccount('u4');
    const left = (await names()).filter((n) => n?.startsWith('larmu-ring-'));
    expect(left).toEqual(['larmu-ring-u4']);
  });
});
