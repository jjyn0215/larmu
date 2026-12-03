import type { OccurrenceActionRequest, RingPlanEntry } from './schemas';
import { randomUuid } from './uuid';

/**
 * Action IDs of web SELF actions (S1-c C2, web-ringing-plan 2.4): one per (occurrence, cycle, action) — cycle = snooze round
 * from 0 — made once by the leader tab and shared with the other tabs, so pressing again anywhere repeats the same action. A new
 * cycle always gets a new ID: the server only remembers the last accepted ID of an occurrence, and an old ID sent after the phone
 * acted could spend a snooze twice. The leader shares [entries] over BroadcastChannel (W11).
 */
export class ActionIds {
  private readonly ids = new Map<string, string>();

  constructor(private readonly newId: () => string = randomUuid) {}

  idFor(occurrenceId: string, cycle: number, type: OccurrenceActionRequest['type']): string {
    const key = `${occurrenceId}#${cycle}#${type}`;
    let id = this.ids.get(key);
    if (id === undefined) {
      id = this.newId();
      this.ids.set(key, id);
    }
    return id;
  }

  /** Adopt the IDs the leader made (another tab's [entries]). */
  adopt(entries: Iterable<[string, string]>): void {
    for (const [key, id] of entries) if (!this.ids.has(key)) this.ids.set(key, id);
  }

  entries(): [string, string][] {
    return [...this.ids.entries()];
  }

  /** The occurrence is over (expired or dismissed): its IDs are never needed again. */
  forget(occurrenceId: string): void {
    for (const key of [...this.ids.keys()]) if (key.startsWith(occurrenceId + '#')) this.ids.delete(key);
  }
}

/** S1-c: a snooze lasts the item's `snoozeMinutes` from the action time the request carries. */
export function snoozeUntil(clientActionAt: string, snoozeMinutes: number): string {
  return new Date(Date.parse(clientActionAt) + snoozeMinutes * 60_000).toISOString();
}

/**
 * Body of `POST /occurrences/{id}/actions` for a web SELF action on a ring-plan item: `SELF_DEVICES` only (GROUP is 403 for the
 * web), the item's `memberRevision` as base, [clientActionAt] from the server-corrected clock.
 */
export function selfAction(item: RingPlanEntry, type: OccurrenceActionRequest['type'], cycle: number, clientActionAt: Date, ids: ActionIds,
  minutes?: number): OccurrenceActionRequest {
  const at = clientActionAt.toISOString();
  const body: OccurrenceActionRequest = {
    actionId: ids.idFor(item.occurrenceId, cycle, type), type, requestedScope: 'SELF_DEVICES', baseMemberRevision: item.memberRevision, clientActionAt: at,
  };
  // This snooze's length as chosen on the ring screen (a step before the occurrence closes, PRD 3.1 개정 10), else the alarm's.
  if (type === 'SNOOZE') body.snoozeUntil = snoozeUntil(at, minutes ?? item.snoozeMinutes);
  return body;
}
