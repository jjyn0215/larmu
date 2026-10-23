import { useCallback, useSyncExternalStore } from 'react';
import { readPref, writePref } from '../platform/prefs';

/*
 * “이 브라우저에서 울리기” (W7, W-D6): browser-local and per account, off by default, never sent to the server. Turning it on goes
 * through the onboarding (limits → notification permission → sound) and the ringer registration port. The per-alarm “off”
 * list stays in schedules/ringPrefs.ts.
 */
const key = (userId: string) => `ring.on.${userId}`;
const listeners = new Set<() => void>();

export function ringOn(userId: string): boolean {
  return readPref(key(userId)) === '1';
}

export function setRingOn(userId: string, on: boolean): void {
  writePref(key(userId), on ? '1' : null);
  listeners.forEach((l) => l());
}

export function subscribeRingOn(listener: () => void): () => void {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
}

export function useRingOn(userId: string | null): [boolean, (on: boolean) => void] {
  const on = useSyncExternalStore(subscribeRingOn, () => (userId ? ringOn(userId) : false), () => false);
  return [on, useCallback((v: boolean) => { if (userId) setRingOn(userId, v); }, [userId])];
}
