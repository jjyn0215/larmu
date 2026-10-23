import { useCallback, useSyncExternalStore } from 'react';
import { readPref, writePref } from '../platform/prefs';

/*
 * “Ring in this browser” per alarm (W2 peek row, web-ringing-plan W-D7): browser-local, never sent to the server, kept per
 * account so another account on this browser starts clean. Only alarms turned OFF are stored; new alarms ring here by
 * default once ringing in this browser is on (W7). The ring scheduler (W8) reads the same set.
 */
const key = (userId: string) => `ring.off.${userId}`;
const listeners = new Set<() => void>();
const cache = new Map<string, ReadonlySet<string>>();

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
  listeners.add(listener);
  return () => { listeners.delete(listener); };
}

/** Forget this account's choices (sign-out cleanup, W13). */
export function clearRingPrefs(userId: string): void {
  cache.delete(userId);
  writePref(key(userId), null);
  listeners.forEach((l) => l());
}

export function useRingHere(userId: string, alarmId: string): [boolean, (on: boolean) => void] {
  const on = useSyncExternalStore(
    (l) => { listeners.add(l); return () => { listeners.delete(l); }; },
    () => !ringOffSet(userId).has(alarmId),
    () => true,
  );
  return [on, useCallback((v: boolean) => setRingHere(userId, alarmId, v), [userId, alarmId])];
}
