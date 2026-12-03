// @vitest-environment jsdom
import { describe, expect, it } from 'vitest';
import type { Alarm } from '../api';
import { alarm as fixture } from '../test/backend';
import { contentOf } from './content';
import { isSpent, onAgain, scheduledFor, shownOn, wallInstant } from './once';

const ID = 'a1111111-1111-4111-8111-111111111111';
/** The server's alarm as the test backend writes it, typed as the API client reads it. */
const alarm = (id: string, o: Parameters<typeof fixture>[1]) => fixture(id, o) as unknown as Alarm;
const at = (iso: string) => Date.parse(iso);

describe('DI-05 one-time alarms on the web (as on Android)', () => {
  it('resolves a wall time in its zone like the shared WallTime: a DST gap moves forward, an overlap takes the earlier', () => {
    expect(wallInstant('2026-12-02', '07:00', 'Asia/Seoul')).toBe(at('2026-12-01T22:00:00Z'));
    expect(wallInstant('2026-03-08', '02:30', 'America/Los_Angeles')).toBe(at('2026-03-08T10:30:00Z')); // 03:30 PDT
    expect(wallInstant('2026-11-01', '01:30', 'America/Los_Angeles')).toBe(at('2026-11-01T08:30:00Z')); // the PDT one
  });

  it('a personal one-time alarm is spent from its time in its own zone; repeating, off or group ones never are', () => {
    const once = alarm(ID, { days: 0, startDate: '2026-12-02', time: '07:00' });
    expect(isSpent(once, at('2026-12-01T21:59:59Z'))).toBe(false);
    expect(isSpent(once, at('2026-12-01T22:00:00Z'))).toBe(true);
    expect(shownOn(once, at('2026-12-01T22:00:00Z'))).toBe(false);
    expect(isSpent(alarm(ID, { days: 31 }), at('2030-01-01T00:00:00Z'))).toBe(false);
    expect(isSpent(alarm(ID, { days: 0, enabled: false }), at('2030-01-01T00:00:00Z'))).toBe(false);
    expect(isSpent(alarm(ID, { days: 0, groupId: 'g' }), at('2030-01-01T00:00:00Z'))).toBe(false);
    const la = alarm(ID, { days: 0, startDate: '2026-12-02', time: '07:00', zone: 'America/Los_Angeles' });
    expect(isSpent(la, at('2026-12-02T14:59:00Z')), 'its own zone, not the browser’s').toBe(false);
  });

  it('switched on, it keeps its date while ahead, else moves to today in its zone or, that passed too, tomorrow', () => {
    const c = contentOf(alarm(ID, { days: 0, startDate: '2026-12-01', time: '07:00' }));
    expect(onAgain(c, at('2026-12-01T21:00:00Z')).startDate, '06:00 on 2 December in Seoul').toBe('2026-12-02');
    expect(onAgain(c, at('2026-12-02T09:00:00Z')).startDate, '18:00 on 2 December').toBe('2026-12-03');
    expect(onAgain({ ...c, startDate: '2026-12-05' }, at('2026-12-02T09:00:00Z')).startDate, 'still ahead').toBe('2026-12-05');
    expect(onAgain({ ...c, enabled: false }, at('2026-12-02T09:00:00Z')).enabled).toBe(true);
    expect(onAgain({ ...c, weekdays: 31 }, at('2030-01-01T00:00:00Z')).startDate, 'repeating: as it was').toBe('2026-12-01');
  });

  it('a save moves a one-time alarm to its time today, or tomorrow once that passed — as Android’s editor (web-check bug 2)', () => {
    const now = at('2026-12-03T07:53:00Z'); // 16:53 in Seoul
    const blank = { title: '', localTime: '07:00', weekdays: 0, zoneId: 'Asia/Seoul', startDate: '2026-12-03', endDate: null, enabled: true };
    expect(scheduledFor(blank, null, now).startDate, 'new, 07:00 already passed today').toBe('2026-12-04');
    expect(scheduledFor({ ...blank, localTime: '18:00' }, null, now).startDate, 'new, 18:00 still ahead').toBe('2026-12-03');
    expect(scheduledFor({ ...blank, startDate: '2026-12-01' }, null, now).startDate).toBe('2026-12-04');
    const saved = { ...blank, localTime: '18:00', startDate: '2026-12-03' };
    expect(scheduledFor({ ...saved, localTime: '09:00' }, saved, now).startDate, 'edited to an earlier time').toBe('2026-12-04');
    const rang = { ...blank, startDate: '2026-12-01' };
    expect(scheduledFor({ ...rang, title: '새 이름' }, rang, now), 'only the name: the rule stays (not armed again)').toEqual({ ...rang, title: '새 이름' });
    const la = { ...blank, zoneId: 'America/Los_Angeles', startDate: '2026-12-02', localTime: '22:00' };
    expect(scheduledFor(la, null, now).startDate, 'its own zone: still 2 December 23:53 there').toBe('2026-12-03');
  });

  it('a repeating rule starts today at the latest, its own earlier start kept', () => {
    const now = at('2026-12-03T07:53:00Z');
    const saved = { title: 'a', localTime: '07:00', weekdays: 31, zoneId: 'Asia/Seoul', startDate: '2026-11-01', endDate: null, enabled: true };
    expect(scheduledFor({ ...saved, localTime: '08:00' }, saved, now).startDate).toBe('2026-11-01');
    expect(scheduledFor({ ...saved, localTime: '08:00', startDate: '2026-12-20' }, saved, now).startDate).toBe('2026-12-03');
    expect(scheduledFor({ ...saved, startDate: '2026-12-01' }, null, now).startDate, 'new: today in its zone').toBe('2026-12-03');
  });
});
