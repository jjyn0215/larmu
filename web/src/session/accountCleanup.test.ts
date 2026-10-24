import 'fake-indexeddb/auto';
import { describe, expect, it } from 'vitest';
import { openRoundStore } from '../ringing/roundStore';
import type { Occ } from '../ringing/ledger';
import { forgetAccountStorage, keepOnlyAccount } from './accountCleanup';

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

  it('switched or deleted: that account\'s ledger goes; signing in keeps only the signed-in account\'s', async () => {
    for (const u of ['u2', 'u3', 'u4']) (await openRoundStore(u)).close();
    await forgetAccountStorage('u2', 'deleted');
    expect(await names()).not.toContain('larmu-ring-u2');
    await keepOnlyAccount('u4');
    const left = (await names()).filter((n) => n?.startsWith('larmu-ring-'));
    expect(left).toEqual(['larmu-ring-u4']);
  });
});
