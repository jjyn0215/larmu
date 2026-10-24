import { useCallback, useSyncExternalStore } from 'react';
import { readPref, writePref } from '../platform/prefs';

/*
 * “Ring in this browser” per alarm (W2 peek row, web-ringing-plan W-D7): browser-local, never sent to the server, kept per
 * account so another account on this browser starts clean. Only alarms turned OFF are stored; new alarms ring here by
 * default once ringing in this browser is on (W7). The ring scheduler (W8) reads the same set — in the leader tab, which hears
 * other tabs' changes through `storage` events (W11).
 */
const key = (userId: string) => `ring.off.${userId}`;
const STORAGE_PREFIX = 'larmu.ring.off.';
const listeners = new Set<() => void>();
const cache = new Map<string, ReadonlySet<string>>();

/**
 * Another tab of this browser changed the list (W11 review H1: only the leader tab schedules, so a change made in any tab must
 * reach it): drop the cached set and tell this tab's listeners — the scheduler decides again, the peek rows redraw.
 */
function fromOtherTab(event: StorageEvent): void {
  if (event.key !== null && !event.key.startsWith(STORAGE_PREFIX)) return;
  if (event.key === null) cache.clear(); else cache.delete(event.key.slice(STORAGE_PREFIX.length));
  listeners.forEach((l) => l());
}
let listening = false;
function listen(listener: () => void): () => void {
  listeners.add(listener);
  if (!listening && typeof window !== 'undefined') { window.addEventListener('storage', fromOtherTab); listening = true; }
  return () => { listeners.delete(listener); };
}

export function ringOffSet(userId: string): ReadonlySet<string> {
  let set = cache.get(userId);
  if (!set) {
    let ids: unknown = [];
    try { ids = JSON.parse(readPref(key(userId)) ?? '[]'); } catch { ids = []; }
    set = new Set(Array.isArray(ids) ? ids.filter((x): x is string => typeof x === 'string') : []);
    cache.set(userId, set);
  }
  return set;
}

export function setRingHere(userId: string, alarmId: string, on: boolean): void {
  const next = new Set(ringOffSet(userId));
  if (on) next.delete(alarmId); else next.add(alarmId);
  cache.set(userId, next);
  writePref(key(userId), next.size ? JSON.stringify([...next]) : null);
  listeners.forEach((l) => l());
}

export function subscribeRingPrefs(listener: () => void): () => void {
  return listen(listener);
}

/** Forget this account's choices (sign-out cleanup, W13). */
export function clearRingPrefs(userId: string): void {
  cache.delete(userId);
  writePref(key(userId), null);
  listeners.forEach((l) => l());
}

export function useRingHere(userId: string, alarmId: string): [boolean, (on: boolean) => void] {
  const on = useSyncExternalStore(
    listen,
    () => !ringOffSet(userId).has(alarmId),
    () => true,
  );
  return [on, useCallback((v: boolean) => setRingHere(userId, alarmId, v), [userId, alarmId])];
}
