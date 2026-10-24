import { deleteRoundStore, deleteRoundStores, openRoundStore } from '../ringing/roundStore';
import type { SessionEnding } from './forgetAccount';

/*
 * The databases part of forgetting an account (W13, forgetAccount.ts): loaded only when a session ends or begins, not in the
 * first chunk.
 */
const FIREBASE_HEARTBEAT_DB = 'firebase-heartbeat-database';

export async function forgetAccountStorage(userId: string, ending: Exclude<SessionEnding, 'followed'>, now: number = Date.now()): Promise<void> {
  if (typeof indexedDB === 'undefined') return;
  if (ending !== 'expired') await deleteDatabase(FIREBASE_HEARTBEAT_DB);
  if (ending !== 'deleted') {
    try {
      const store = await openRoundStore(userId);
      try { await store.forget(now); } finally { store.close(); }
    } catch { /* nothing kept here, or not openable: nothing to forget */ }
  } else {
    await deleteRoundStore(userId);
  }
}

/** Signing in as [userId]: the round ledgers of other accounts that used this browser go. */
export async function keepOnlyAccount(userId: string): Promise<void> {
  if (typeof indexedDB === 'undefined') return;
  await deleteRoundStores(userId).catch(() => {});
}

function deleteDatabase(name: string): Promise<void> {
  return new Promise((resolve) => {
    const r = indexedDB.deleteDatabase(name);
    r.onsuccess = r.onerror = r.onblocked = () => resolve();
  });
}
