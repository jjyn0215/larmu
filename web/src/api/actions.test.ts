import { describe, expect, it } from 'vitest';
import { ActionIds, selfAction, snoozeUntil } from './actions';
import { RingPlanItem } from './schemas';
import { OCCURRENCE, ringItem } from './testing';

const item = RingPlanItem.parse(ringItem(OCCURRENCE, '2026-10-20T22:00:00Z'));

describe('web SELF actions (S1-c)', () => {
  it('snoozes until clientActionAt + the item’s snoozeMinutes, with the item’s memberRevision as base', () => {
    const ids = new ActionIds();
    const at = new Date('2026-10-20T22:00:30.250Z');
    const snooze = selfAction(item, 'SNOOZE', 0, at, ids);
    expect(snooze).toMatchObject({ type: 'SNOOZE', requestedScope: 'SELF_DEVICES', baseMemberRevision: '4', clientActionAt: '2026-10-20T22:00:30.250Z',
      snoozeUntil: '2026-10-20T22:09:30.250Z' });
    const dismiss = selfAction(item, 'DISMISS', 0, at, ids);
    expect(dismiss.snoozeUntil).toBeUndefined();
    expect(snoozeUntil('2026-10-20T23:55:00Z', 10)).toBe('2026-10-21T00:05:00.000Z');
  });

  it('makes one actionId per (occurrence, cycle, action) and a new one every cycle', () => {
    let n = 0;
    const leader = new ActionIds(() => `action-${++n}`);
    const at = new Date('2026-10-20T22:00:30Z');
    const first = selfAction(item, 'SNOOZE', 0, at, leader).actionId;
    expect(selfAction(item, 'SNOOZE', 0, new Date('2026-10-20T22:00:40Z'), leader).actionId).toBe(first); // pressed again: same action
    const next = selfAction(item, 'SNOOZE', 1, at, leader).actionId;
    const dismiss = selfAction(item, 'DISMISS', 1, at, leader).actionId;
    expect(new Set([first, next, dismiss]).size).toBe(3);
    // Another tab adopts the leader's IDs and sends the same one; a finished occurrence forgets them.
    const follower = new ActionIds(() => 'never-used');
    follower.adopt(leader.entries());
    expect(follower.idFor(OCCURRENCE, 1, 'SNOOZE')).toBe(next);
    leader.forget(OCCURRENCE);
    expect(leader.entries()).toEqual([]);
    expect(leader.idFor(OCCURRENCE, 0, 'SNOOZE')).not.toBe(first);
  });
});
