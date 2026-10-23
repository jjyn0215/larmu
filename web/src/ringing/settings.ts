import { useCallback, useSyncExternalStore } from 'react';
import { readPref, writePref } from '../platform/prefs';

/*
 * “이 브라우저에서 울리기” (W7, W-D6, S1-d): the browser's own intent, per account, off by default. The value is the browser
 * device row it was registered for on the server (`ring.on.<userId>` = deviceId, review M1): the server makes a new WEB row at
 * every web sign-in, so a different `current` row means a new session to register again — not “turned off elsewhere”.
 * The per-alarm “off” list stays in schedules/ringPrefs.ts.
 */
const key = (userId: string) => `ring.on.${userId}`;
const listeners = new Set<() => void>();

/** The browser row ringing was registered for; '' for an intent saved before rows were kept (register again); null: off. */
export function ringDevice(userId: string): string | null {
  const value = readPref(key(userId));
  if (value === null) return null;
  return value === '1' ? '' : value;
}

export function ringOn(userId: string): boolean {
  return ringDevice(userId) !== null;
}

/** [deviceId]: the row now registered; null: off. */
export function setRingOn(userId: string, deviceId: string | null): void {
  writePref(key(userId), deviceId);
  listeners.forEach((l) => l());
}

/** Also hears another tab of this browser change it (W11: one setting for the browser, whichever tab leads). */
export function subscribeRingOn(listener: () => void): () => void {
  const fromOtherTab = (event: StorageEvent) => { if (event.key === null || event.key.startsWith('larmu.ring.on.')) listener(); };
  listeners.add(listener);
  globalThis.addEventListener?.('storage', fromOtherTab);
  return () => { listeners.delete(listener); globalThis.removeEventListener?.('storage', fromOtherTab); };
}

export function useRingOn(userId: string | null): [boolean, (deviceId: string | null) => void] {
  const on = useSyncExternalStore(subscribeRingOn, () => (userId ? ringOn(userId) : false), () => false);
  return [on, useCallback((deviceId: string | null) => { if (userId) setRingOn(userId, deviceId); }, [userId])];
}
