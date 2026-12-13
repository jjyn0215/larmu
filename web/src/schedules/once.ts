import type { Alarm } from '../api';
import { contentOf, type Content } from './content';
import { addDays, dateIn } from './format';

/** The zone's offset from UTC at [at], in ms (`GMT+09:00` → 9 h). */
function offsetMs(zone: string, at: number): number {
  const name = new Intl.DateTimeFormat('en-US', { timeZone: zone, timeZoneName: 'longOffset' }).formatToParts(at).find((p) => p.type === 'timeZoneName')?.value ?? 'GMT';
  const m = /GMT([+-])(\d{2}):(\d{2})/.exec(name);
  if (!m) return 0;
  return (m[1] === '-' ? -1 : 1) * (Number(m[2]) * 60 + Number(m[3])) * 60_000;
}

/**
 * The instant of [time] (`HH:mm`) on [date] in [zone], as the shared `WallTime` resolves it: in a DST gap the time moves forward
 * by the gap (02:30 → 03:30), in an overlap the earlier instant.
 */
export function wallInstant(date: string, time: string, zone: string): number {
  const wall = Date.parse(`${date}T${time}:00Z`);
  const before = offsetMs(zone, wall - 86_400_000);
  const after = offsetMs(zone, wall + 86_400_000);
  const candidates = [wall - before, wall - after].filter((t, i) => offsetMs(zone, t) === (i === 0 ? before : after));
  return candidates.length > 0 ? Math.min(...candidates) : wall - before;
}

/**
 * A personal one-time alarm, on in its rule, whose one wall time in its own zone is not after [now]: it rang, was missed or
 * closed, and nothing is left for it (a one-time alarm has no later occurrence the server could plan). Shown off, as on Android
 * (DI-05); its rule is not rewritten — switching it on moves it ahead ([onAgain]).
 */
export function isSpent(a: Alarm, now: number): boolean {
  const s = a.definition.schedule;
  return a.definition.scope === 'PERSONAL' && s.enabled && s.weekdays === 0 && wallInstant(s.startDate, s.localTime, s.zoneId) <= now;
}

/**
 * What the peek opens with: the alarm's content, off when it is spent — as its switch shows it — so an edit saved from there
 * does not switch it on (FR-001; Android opens its editor the same way).
 */
export function openedContent(a: Alarm, now: number): Content {
  const c = contentOf(a);
  return isSpent(a, now) ? { ...c, enabled: false } : c;
}

/** On as the switch shows it: on in the rule and not spent. */
export const shownOn = (a: Alarm, now: number): boolean => a.definition.schedule.enabled && !isSpent(a, now);

/**
 * [c] switched on: a one-time alarm whose time has passed moves to that time today in its zone or, if that passed too,
 * tomorrow — so on means it rings (Android `EngineCore.setAlarmEnabled`, docs/worklog.md 개인 알람 스위치).
 */
export function onAgain(c: Content, now: number): Content {
  const on = { ...c, enabled: true };
  if (c.weekdays !== 0 || wallInstant(c.startDate, c.localTime, c.zoneId) > now) return on;
  const today = dateIn(c.zoneId, now);
  return { ...on, startDate: wallInstant(today, c.localTime, c.zoneId) > now ? today : addDays(today, 1) };
}

/**
 * The rule a peek's save sends at [now] (Android `Draft.rule`, shared/ui EditorModel): with the time, days and zone as [saved]
 * has them (only the name edited) the saved rule stays as it is — a one-time alarm that already rang is not armed again.
 * Otherwise a one-time alarm rings at its time today, or tomorrow when that has passed (web-check bug 2: an earlier time was
 * saved for today and was over at once); a repeating one starts today at the latest (its own start if earlier). [saved] is
 * null for a new alarm. Days are the alarm's own zone's.
 */
export function scheduledFor(c: Content, saved: Content | null, now: number): Content {
  if (saved && c.localTime === saved.localTime && c.weekdays === saved.weekdays && c.zoneId === saved.zoneId) return c;
  const today = dateIn(c.zoneId, now);
  if (c.weekdays === 0) return { ...c, startDate: wallInstant(today, c.localTime, c.zoneId) > now ? today : addDays(today, 1) };
  return { ...c, startDate: saved && c.startDate < today ? c.startDate : today };
}
