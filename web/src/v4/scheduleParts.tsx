import type { Alarm } from '../api';
import type { Formats } from '../schedules/format';
import { shownOn } from '../schedules/once';

/*
 * Small pieces the v4 schedules screen and editor share (not the old table's module: its chunk carries the old table).
 */

export const isPersonal = (a: Alarm) => a.definition.scope === 'PERSONAL';
/** Rings for me: on (a one-time alarm whose time went by is not, DI-05), and mine or joined. */
export const isArmed = (a: Alarm, now: number) => shownOn(a, now) && (isPersonal(a) || a.participation?.optedIn === true);

/**
 * A formatted time with its day period apart (`오전` `7:00`, `7:00` `AM`), on the side the language writes it, so the number
 * can be large and the period small (design/web-v4/b2 `.num` and `.ap`).
 */
export function Clock({ text, f }: { text: string; f: Formats }) {
  const ap = f.h12 ? f.dayPeriods.find((p) => text.includes(p)) : undefined;
  if (!ap) return <span className="num">{text}</span>;
  const num = text.replace(ap, '').trim();
  return f.periodFirst
    ? <><span className="ap">{ap}</span><span className="num">{num}</span></>
    : <><span className="num">{num}</span><span className="ap">{ap}</span></>;
}

const minuteParts = new Map<string, Intl.DateTimeFormat>();
/** The minute of the day [at] is in [zone] (0–1439): where the sun and a star sit on the orbit — display only, no planning. */
export function minuteOfDay(zone: string, at: number): number {
  let fmt = minuteParts.get(zone);
  if (!fmt) { fmt = new Intl.DateTimeFormat('en-US', { timeZone: zone, hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }); minuteParts.set(zone, fmt); }
  const parts = fmt.formatToParts(at);
  const get = (type: string) => Number(parts.find((p) => p.type === type)?.value ?? 0);
  return (get('hour') % 24) * 60 + get('minute');
}
