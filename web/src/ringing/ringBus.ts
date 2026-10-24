import type { Occ, RingDecision } from './ledger';

/*
 * Where the W8 scheduler hands over (W9 ring screen and notification, W10 missed alarms). Until those exist nothing listens,
 * so a decided round makes no sound yet; the latest decisions are kept for the development catalog and tests.
 */
/**
 * [here]: decided in this tab (the W11 leader) — only then may sound and notifications follow (review M3); false: shared by
 * the leader tab over the channel, for this tab's screen only.
 */
type Listener = { ring?(d: RingDecision[], here: boolean): void; missed?(m: Occ[], here: boolean): void };
const listeners = new Set<Listener>();
let last: { ring: RingDecision[]; missed: Occ[]; here: boolean } = { ring: [], missed: [], here: false };

export function onRingEvents(listener: Listener): () => void {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
}

export function emitRing(decisions: RingDecision[], here: boolean): void {
  last = { ...last, ring: decisions, here };
  listeners.forEach((l) => l.ring?.(decisions, here));
}

export function emitMissed(missed: Occ[], here: boolean): void {
  last = { ...last, missed, here };
  listeners.forEach((l) => l.missed?.(missed, here));
}

export const lastRingEvents = () => last;

/**
 * The session ended (W13): forget the last decisions (they name this account's alarms). Listeners are not dropped — they belong
 * to mounted components, which unsubscribe themselves when the signed-in pages go.
 */
export function resetRingEvents(): void {
  last = { ring: [], missed: [], here: false };
}
