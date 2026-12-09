import { useEffect, useId, useLayoutEffect, useRef, useState, type KeyboardEvent, type MouseEvent } from 'react';
import type { Alarm } from '../api';
import { loadProblemKey } from '../components/LoadProblem';
import { Button, Checkbox, Orb, Tooltip } from '../ds';
import { useI18n } from '../i18n/I18nProvider';
import { useMediaQuery } from '../platform/media';
import { useWidthAtLeast } from '../platform/useWidth';
import type { PlanItem } from '../schedules/data';
import { isoDayOf } from '../schedules/format';
import type { SchedulesState } from '../schedules/useSchedules';
import { isPersonal, minuteOfDay } from './scheduleParts';

/** One hour of the grid (design/web-v4/b2 week). */
export const HOUR = 44;
/** A flag as seen (36) and as pressed (44, its ::after reaching 4 above and below: U5). */
const FLAG = 36;
const REACH = 4;
/** The main column from which the week is seven columns; under it, a strip of days and one day's list (plan V4). */
export const WEEK_COLUMNS_MIN = 560;
/** Where the column cannot be measured: the strip up to this window width. */
export const WEEK_STRIP = '(max-width: 719px)';
/**
 * A half flag's width in a day column [column] px wide: the column's 1 px border, then half of the rest less the 4 px it keeps
 * from the column's edge (schedules.css `.flag`, `.flag.half`). Its press area (::after) is as wide.
 */
export const halfWidth = (column: number) => (column - 1) / 2 - 4;
/** The narrowest day column whose half flags are 44 to press, with a pixel to spare for sub-pixel layout. */
export const HALF_COLUMN_MIN = 2 * (44 + 4) + 1 + 1;
/** The grid body's width (hours 48 + seven columns) from which two alarms close in time sit side by side. */
export const TWO_LANES_MIN = 48 + 7 * HALF_COLUMN_MIN;

export const hhmm = (minute: number) => `${String(Math.floor(minute / 60)).padStart(2, '0')}:${String(minute % 60).padStart(2, '0')}`;

/** The week's occurrences by the day the server says they fall on in the display zone; not-joined ones only when asked. */
function byDay(s: SchedulesState): Map<string, PlanItem[]> {
  const days = new Map<string, PlanItem[]>(s.week.map((d) => [d, []]));
  for (const item of s.weekPlan.status === 'ok' ? s.weekPlan.value.items : []) {
    if (item.optedIn === false && !s.showOff) continue;
    days.get(item.displayLocalDate)?.push(item);
  }
  for (const list of days.values()) list.sort((a, b) => Date.parse(a.plannedAt) - Date.parse(b.plannedAt));
  return days;
}

/** What an occurrence is called (screen readers, the tooltip): the day, the time, the name, its group, not joined, another zone. */
function useDescribe(s: SchedulesState) {
  const { t } = useI18n();
  const { f } = s;
  return (item: PlanItem) => {
    const alarm = s.alarmsById.get(item.alarmId);
    const group = alarm?.definition.groupId ? s.groups.get(alarm.definition.groupId) : undefined;
    const title = item.title ?? alarm?.definition.title ?? t('alarm.default');
    const time = f.instantTime(item.plannedAt);
    const zone = alarm && alarm.definition.schedule.zoneId !== f.zone ? alarm.definition.schedule : null;
    const label = [`${f.weekdayLong(isoDayOf(item.displayLocalDate))} ${time} ${title}`, group?.name, item.optedIn === false ? t('badge.notJoined') : null,
      zone ? `${f.zoneLabel(zone.zoneId, Date.parse(item.plannedAt))} ${f.wallTime(zone.localTime)}` : null].filter(Boolean).join(', ');
    return { alarm, group, title, time, label, past: Date.parse(item.plannedAt) < s.now, off: item.optedIn === false };
  };
}

/**
 * The week in web v4 (docs/web-v4-plan.md V4, design/web-v4/b2 week): the server's occurrences on the day it says they fall on
 * in the display zone (the web plans nothing: an alarm that is off has none; not-joined ones only on request), as the old
 * WeekCalendar. From [WEEK_COLUMNS_MIN] of main column seven day columns over an hour grid — now as a line with the sun on
 * today, pressing an empty place opens a new alarm on that weekday and time; narrower, a strip of the days and the chosen
 * day's list.
 */
export function WeekView({ s, onNew }: { s: SchedulesState; onNew(date: string, minute: number): void }) {
  const { t } = useI18n();
  const [box, setBox] = useState<HTMLElement | null>(null);
  const fits = useWidthAtLeast(box, WEEK_COLUMNS_MIN);
  const strip = useMediaQuery(WEEK_STRIP);
  const columns = fits ?? !strip;
  const days = byDay(s);
  return (
    <div ref={setBox} className="wk" aria-busy={s.weekPlan.status === 'loading' || undefined}>
      <div className="wk-tools"><Checkbox checked={s.showOff} onChange={s.setShowOff}>{t('web.showOff')}</Checkbox></div>
      {s.weekPlan.status === 'error' ? (
        <p className="wk-problem" role="alert">{t(loadProblemKey(s.weekPlan.failure))} <Button size="sm" variant="text" onClick={s.weekPlan.reload}>{t('exp.retry')}</Button></p>
      ) : null}
      {columns ? <Grid s={s} days={days} onNew={onNew} /> : <Strip s={s} days={days} />}
    </div>
  );
}

interface Placed { item: PlanItem; top: number; lane: number; half: boolean }

/**
 * Where the flags of one day go: each centred on its time; one whose press area would meet the one before shares the row
 * side by side when [lanes] is 2, else moves down below it — press areas never overlap, so every flag can be pressed whole.
 * Laid out in the order of where they sit (the local time), not of when they ring: on the day summer time ends an hour comes
 * twice, and 01:15 of the second one rings after 01:45 of the first.
 */
export function place(list: readonly PlanItem[], zone: string, lanes: 1 | 2): Placed[] {
  const out: Placed[] = [];
  const end = [-Infinity, -Infinity]; // where each lane's last press area ends
  const lowest = 24 * HOUR - FLAG - REACH;
  const at = list.map((item) => ({ item, ms: Date.parse(item.plannedAt), minute: minuteOfDay(zone, Date.parse(item.plannedAt)) }))
    .sort((a, b) => a.minute - b.minute || a.ms - b.ms);
  for (const { item, minute } of at) {
    let top = Math.min(lowest, Math.max(REACH, (minute / 60) * HOUR - FLAG / 2));
    let lane = [...Array(lanes).keys()].find((l) => end[l] <= top - REACH) ?? -1;
    if (lane < 0) {
      lane = lanes === 2 && end[1] < end[0] ? 1 : 0;
      top = end[lane] + REACH;
    }
    end[lane] = top + FLAG + REACH;
    out.push({ item, top, lane, half: false });
  }
  for (const p of out) p.half = lanes === 2 && out.some((q) => q.lane !== p.lane && q.top < p.top + FLAG + 2 * REACH && p.top < q.top + FLAG + 2 * REACH);
  return out;
}

function Grid({ s, days, onNew }: { s: SchedulesState; days: Map<string, PlanItem[]>; onNew(date: string, minute: number): void }) {
  const { t } = useI18n();
  const { f, now, today } = s;
  const describe = useDescribe(s);
  const scroll = useRef<HTMLDivElement>(null);
  const [body, setBody] = useState<HTMLDivElement | null>(null);
  const lanes = useWidthAtLeast(body, TWO_LANES_MIN) ? 2 : 1;
  const [ghost, setGhost] = useState<{ date: string; minute: number } | null>(null);
  const nowMinute = minuteOfDay(f.zone, now);
  const thisWeek = s.week.includes(today);
  useLayoutEffect(() => {
    // Opened on the morning (this week: an hour and a half before now), so the day's first alarms show without scrolling.
    if (scroll.current) scroll.current.scrollTop = Math.max(0, ((thisWeek ? nowMinute / 60 : 7) - 1.5) * HOUR);
  }, [s.weekShift]);
  /** The day and the quarter hour under the pointer, or null over a flag or outside the days. */
  const slot = (e: MouseEvent<HTMLElement>) => {
    const target = e.target as Element;
    const day = target.closest<HTMLElement>('.wc');
    if (!day || target.closest('.flag') || !body) return null;
    const minute = Math.round(((e.clientY - body.getBoundingClientRect().top) / HOUR) * 4) * 15;
    return { date: day.dataset.date!, minute: Math.max(0, Math.min(1425, minute)) };
  };
  return (
    <div className="wk-grid">
      <div className="wk-head" aria-hidden="true">
        <span />
        {s.week.map((date) => (
          <div key={date} className={date === today ? 'wh today' : 'wh'}><span>{f.weekdayShort(isoDayOf(date))}</span><b className="num">{Number(date.slice(8))}</b></div>
        ))}
      </div>
      <div ref={scroll} className="wk-scroll">
        <div ref={setBody} className="wk-body" onMouseMove={(e) => setGhost(slot(e))} onMouseLeave={() => setGhost(null)}
          onClick={(e) => { const at = slot(e); if (at) onNew(at.date, at.minute); }}>
          <div className="hrs" aria-hidden="true">
            {Array.from({ length: 23 }, (_, i) => <span key={i} style={{ top: `${(i + 1) * HOUR}px` }}>{String(i + 1).padStart(2, '0')}</span>)}
          </div>
          {s.week.map((date) => {
            const list = days.get(date) ?? [];
            return (
              <div key={date} className={date === today ? 'wc today' : 'wc'} data-date={date} role="group" aria-label={f.dayLabel(date)}
                aria-current={date === today ? 'date' : undefined}>
                {date === today ? (
                  <span className="nowl" aria-hidden="true" style={{ transform: `translateY(${((nowMinute / 60) * HOUR).toFixed(1)}px)` }}>
                    <i /><b>{f.instantTime(new Date(now).toISOString())}</b>
                  </span>
                ) : null}
                {ghost?.date === date ? (
                  <span className="ghost" aria-hidden="true" style={{ transform: `translateY(${(ghost.minute / 60) * HOUR}px)` }}>+ {f.wallTime(hhmm(ghost.minute))}</span>
                ) : null}
                {place(list, f.zone, lanes).map(({ item, top, lane, half }) => {
                  const d = describe(item);
                  const cls = ['flag', half && `half l${lane}`, d.off && 'is-off', d.past && 'past', s.peek === item.alarmId && 'sel'].filter(Boolean).join(' ');
                  return (
                    <Tooltip key={`${item.alarmId}:${item.occurrenceId}`} text={`${d.time} ${d.title}`}>
                      <button type="button" className={cls} style={{ top: `${top}px` }} data-peek-open={item.alarmId} aria-label={d.label}
                        aria-current={s.peek === item.alarmId ? 'true' : undefined} onClick={() => s.openPeek(item.alarmId)}>
                        <Flagged alarm={d.alarm} group={d.group?.color} />
                        <b className="num">{d.time}</b><span>{d.title}</span>
                      </button>
                    </Tooltip>
                  );
                })}
                {list.length === 0 ? <span className="vh">{t('web.cal.none')}</span> : null}
              </div>
            );
          })}
        </div>
      </div>
    </div>
  );
}

const Flagged = ({ alarm, group }: { alarm?: Alarm; group?: number | null }) => (
  <Orb personal={!alarm || isPersonal(alarm)} groupId={alarm?.definition.groupId ?? undefined} color={group} size="sm" />
);

/** Narrow: the seven days as tabs (← → Home End) and the chosen day's alarms as a list; today first chosen this week. */
function Strip({ s, days }: { s: SchedulesState; days: Map<string, PlanItem[]> }) {
  const { t } = useI18n();
  const { f, today } = s;
  const describe = useDescribe(s);
  const id = useId();
  const first = s.week.includes(today) ? today : s.week[0];
  const [day, setDay] = useState(first);
  useEffect(() => setDay(first), [first]);
  const tabs = useRef<HTMLDivElement>(null);
  // A row of tabs: ← → (wrapping), Home, End — ↑ ↓ stay the page's (APG tabs, horizontal).
  const onKey = (e: KeyboardEvent) => {
    const at = s.week.indexOf(day);
    const n = s.week.length;
    const to = { ArrowRight: (at + 1) % n, ArrowLeft: (at - 1 + n) % n, Home: 0, End: n - 1 }[e.key];
    if (to === undefined) return;
    e.preventDefault();
    setDay(s.week[to]);
    tabs.current?.querySelectorAll<HTMLElement>('[role="tab"]')[to]?.focus();
  };
  const list = days.get(day) ?? [];
  return (
    <div className="wk-day">
      <div ref={tabs} className="strip" role="tablist" aria-label={t('web.weekOf', { from: f.dayLabel(s.week[0]), to: f.dayLabel(s.week[6]) })} onKeyDown={onKey}>
        {s.week.map((date) => (
          <button key={date} type="button" role="tab" id={`${id}-${date}`} aria-selected={date === day} aria-controls={`${id}-panel`} tabIndex={date === day ? 0 : -1}
            aria-label={f.dayLabel(date)} className={date === today ? 'today' : undefined} onClick={() => setDay(date)}>
            <span>{f.weekdayShort(isoDayOf(date))}</span><b className="num">{Number(date.slice(8))}</b>
          </button>
        ))}
      </div>
      {/* An empty day's panel takes focus itself, so Tab reaches what it says (APG tabs). */}
      <div role="tabpanel" id={`${id}-panel`} aria-labelledby={`${id}-${day}`} tabIndex={list.length ? undefined : 0}>
        {list.length ? (
          <ol className="tl">
            {list.map((item) => {
              const d = describe(item);
              return (
                <li key={`${item.alarmId}:${item.occurrenceId}`} className={[d.past && 'past', d.off && 'is-off'].filter(Boolean).join(' ') || undefined}>
                  <span className="num">{d.time}</span>
                  <button type="button" data-peek-open={item.alarmId} aria-label={d.label} onClick={() => s.openPeek(item.alarmId)}>
                    <Flagged alarm={d.alarm} group={d.group?.color} /><span>{d.title}</span>
                  </button>
                </li>
              );
            })}
          </ol>
        ) : <p className="tl-none">{t('web.cal.none')}</p>}
      </div>
    </div>
  );
}
