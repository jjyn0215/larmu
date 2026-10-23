import type { Alarm } from '../api';
import type { ScheduleRule } from '../api/schemas';

/**
 * The editable part of an alarm, as `PATCH /alarms/{id}` and `POST /alarms` send it (shared `DraftContent`). Times and dates
 * are the rule's own wall-clock values in its zone; the web never turns them into occurrences (the server plans).
 */
export interface Content {
  title: string;
  /** `HH:mm` in [zoneId]. */
  localTime: string;
  /** ISO weekday bits, Monday = 1 … Sunday = 64 (shared `WeekdaySet`); 0 = once on [startDate]. */
  weekdays: number;
  zoneId: string;
  startDate: string;
  endDate: string | null;
  enabled: boolean;
}

export function contentOf(alarm: Alarm): Content {
  const { title, schedule } = alarm.definition;
  return { title, localTime: schedule.localTime, weekdays: schedule.weekdays, zoneId: schedule.zoneId, startDate: schedule.startDate,
    endDate: schedule.endDate ?? null, enabled: schedule.enabled };
}

export function ruleOf(c: Content): ScheduleRule {
  return { localTime: c.localTime, weekdays: c.weekdays, zoneId: c.zoneId, startDate: c.startDate, ...(c.endDate ? { endDate: c.endDate } : {}), enabled: c.enabled };
}

export const sameContent = (a: Content, b: Content): boolean =>
  a.title === b.title && a.localTime === b.localTime && a.weekdays === b.weekdays && a.zoneId === b.zoneId && a.startDate === b.startDate &&
  a.endDate === b.endDate && a.enabled === b.enabled;

/** ISO weekday 1 (Monday) … 7 (Sunday) → its bit. */
export const dayBit = (isoDay: number): number => 1 << (isoDay - 1);
export const hasDay = (bits: number, isoDay: number): boolean => (bits & dayBit(isoDay)) !== 0;

/**
 * The checks the shared domain makes (AlarmEditor title 1..80, Schedule.kt `ScheduleRule`): an end date not before the start,
 * no end date on a one-time rule, a whole-minute time, a zone the browser knows (the server checks IANA region IDs again).
 */
export function validContent(c: Content): boolean {
  const titleLength = Array.from(c.title).length; // AlarmDefinition: 1..80 code points
  if (titleLength < 1 || titleLength > 80) return false;
  if (!/^([01][0-9]|2[0-3]):[0-5][0-9]$/.test(c.localTime)) return false;
  if (c.weekdays < 0 || c.weekdays > 127) return false;
  if (c.endDate !== null && c.endDate < c.startDate) return false;
  if (c.weekdays === 0 && c.endDate !== null) return false;
  try {
    new Intl.DateTimeFormat('en', { timeZone: c.zoneId });
  } catch {
    return false;
  }
  return c.zoneId.length > 0 && !/^(UTC|GMT|UT)[+-]/.test(c.zoneId);
}

/** A new alarm's content in the peek (07:00 on weekdays from today, on). */
export const blankContent = (zoneId: string, today: string): Content =>
  ({ title: '', localTime: '07:00', weekdays: 31, zoneId, startDate: today, endDate: null, enabled: true });
