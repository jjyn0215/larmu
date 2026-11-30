import { useId } from 'react';
import type { Alarm, Group } from '../api';
import { useT } from '../i18n/I18nProvider';
import type { Loadable, PlanItem } from './data';
import { isoDayOf, type Formats } from './format';
import type { SchedulePlan } from '../api';

export interface WeekCalendarProps {
  /** The seven plain dates of the week in the display zone, in the region's order. */
  week: readonly string[];
  today: string;
  plan: Loadable<SchedulePlan>;
  alarms: ReadonlyMap<string, Alarm>;
  groups: ReadonlyMap<string, Group>;
  f: Formats;
  showOff: boolean;
  onShowOff(v: boolean): void;
  onOpen(alarmId: string): void;
  onRetry(): void;
  now: number;
}

/**
 * Week view (design web-cal, Notion calendar re-drawn on the sky): the server's occurrences placed on the day the server
 * says they fall on in the display zone (`displayLocalDate` — an alarm in another zone can land on another day). The web
 * never plans: alarms that are off have no occurrences, so “show off” can only add the ones I have not joined.
 * Seven columns where the panel is wide enough, otherwise the same week as a list of days, each alarm on one line and an empty
 * day saying so in a word (CSS container query, web v2 step 3).
 */
export function WeekCalendar({ week, today, plan, alarms, groups, f, showOff, onShowOff, onOpen, onRetry, now }: WeekCalendarProps) {
  const t = useT();
  const offId = useId();
  const items = plan.status === 'ok' ? plan.value.items : [];
  const byDay = new Map<string, PlanItem[]>(week.map((d) => [d, []]));
  for (const item of items) {
    if (item.optedIn === false && !showOff) continue;
    byDay.get(item.displayLocalDate)?.push(item);
  }
  return (
    <div className="wcal-box">
      <div className="wcal-top">
        <strong>{t('web.weekOf', { from: f.dayLabel(week[0]), to: f.dayLabel(week[week.length - 1]) })}</strong>
        <label className="checkrow small" htmlFor={offId}>
          <input id={offId} type="checkbox" checked={showOff} onChange={(e) => onShowOff(e.target.checked)} />
          <span>{t('web.showOff')}</span>
        </label>
      </div>
      {plan.status === 'error' ? (
        <p className="notice-line problem" role="alert">{t('web.loadFailed')} <button type="button" className="btn btn-text" onClick={onRetry}>{t('exp.retry')}</button></p>
      ) : null}
      <ol className="wcal" aria-label={t('web.calA11y')} aria-busy={plan.status === 'loading' || undefined}>
        {week.map((date) => {
          const isToday = date === today;
          const dayNumber = Number(date.slice(8));
          const iso = isoDayOf(date);
          const list = (byDay.get(date) ?? []).slice().sort((a, b) => Date.parse(a.plannedAt) - Date.parse(b.plannedAt));
          return (
            <li key={date} className={isToday ? 'wcal-day today' : 'wcal-day'} aria-current={isToday ? 'date' : undefined}>
              <h3 className="wcal-dh">
                <span className="w">{f.weekdayShort(iso)}</span>
                <span className="n num">{dayNumber}</span>
                <span className="sr-only">{f.dayLabel(date)}</span>
              </h3>
              {list.length === 0 ? <span className="ev-empty"><span className="ev-dot" aria-hidden="true">·</span><span className="ev-none">{t('web.cal.none')}</span></span> : (
                <ul className="wcal-evs">
                  {list.map((item) => {
                    const alarm = alarms.get(item.alarmId);
                    const group = alarm?.definition.groupId ? groups.get(alarm.definition.groupId) : undefined;
                    const title = item.title ?? alarm?.definition.title ?? t('alarm.default');
                    const time = f.instantTime(item.plannedAt);
                    const zone = alarm && alarm.definition.schedule.zoneId !== f.zone ? alarm.definition.schedule : null;
                    const cls = ['ev', item.optedIn === false ? 'off' : '', Date.parse(item.plannedAt) < now ? 'past' : '', item.scope === 'GROUP' ? 'grp' : ''].filter(Boolean).join(' ');
                    return (
                      <li key={item.occurrenceId}>
                        <button type="button" className={cls} onClick={() => onOpen(item.alarmId)}
                          aria-label={`${f.weekdayLong(iso)} ${time} ${title}${group ? `, ${group.name}` : ''}${item.optedIn === false ? `, ${t('badge.notJoined')}` : ''}`}>
                          <span className="ev-t thin num">{time}</span>
                          <span className="ev-n">{title}</span>
                          {zone ? <span className="ev-z">{f.zoneCity(zone.zoneId)} {f.wallTime(zone.localTime)}</span> : null}
                        </button>
                      </li>
                    );
                  })}
                </ul>
              )}
            </li>
          );
        })}
      </ol>
      <p className="muted small hint">{t('web.calNote', { zone: f.zoneCity(f.zone) })}</p>
    </div>
  );
}
