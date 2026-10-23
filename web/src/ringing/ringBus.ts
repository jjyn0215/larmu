import type { Occ, RingDecision } from './ledger';

/*
 * Where the W8 scheduler hands over (W9 ring screen and notification, W10 missed alarms). Until those exist nothing listens,
 * so a decided round makes no sound yet; the latest decisions are kept for the development catalog and tests.
 */
type Listener = { ring?(d: RingDecision[]): void; missed?(m: Occ[]): void };
const listeners = new Set<Listener>();
let last: { ring: RingDecision[]; missed: Occ[] } = { ring: [], missed: [] };

export function onRingEvents(listener: Listener): () => void {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
}

export function emitRing(decisions: RingDecision[]): void {
  last = { ...last, ring: decisions };
  listeners.forEach((l) => l.ring?.(decisions));
}

export function emitMissed(missed: Occ[]): void {
  last = { ...last, missed };
  listeners.forEach((l) => l.missed?.(missed));
}

export const lastRingEvents = () => last;
