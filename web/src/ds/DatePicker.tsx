import { useId, useRef, useState, type KeyboardEvent } from 'react';
import { useI18n } from '../i18n/I18nProvider';
import { Icon } from './Icon';
import { Overlay, useOverlay } from './Overlay';
import { opensOn, PickButton } from './Select';

/**
 * The one-time alarm's day (web v4 plan 2.2 C4): a button showing the day, opening a month calendar (a grid of days, the week
 * from Monday as in B2). Keys (README 키보드): ← → a day, ↑ ↓ a week, PageUp PageDown a month, Home End the week's first and last
 * day, Enter or Space choose, Escape closes (focus on the button). Days before `min` are shown but cannot be chosen. Focus stays
 * inside while it is open. Values are local calendar days, `YYYY-MM-DD`.
 */
export interface Day { y: number; m: number; d: number }

export const parseDay = (s: string): Day => { const [y, m, d] = s.split('-').map(Number); return { y, m, d }; };
export const dayString = ({ y, m, d }: Day) => `${String(y).padStart(4, '0')}-${String(m).padStart(2, '0')}-${String(d).padStart(2, '0')}`;
const toDate = ({ y, m, d }: Day) => new Date(y, m - 1, d);
const fromDate = (x: Date): Day => ({ y: x.getFullYear(), m: x.getMonth() + 1, d: x.getDate() });
const addDays = (day: Day, n: number) => { const x = toDate(day); x.setDate(x.getDate() + n); return fromDate(x); };
/** The same day a month away, or that month's last day (31 March → 30 April). */
export function addMonths(day: Day, n: number): Day {
  const first = new Date(day.y, day.m - 1 + n, 1);
  const last = new Date(first.getFullYear(), first.getMonth() + 1, 0).getDate();
  return { y: first.getFullYear(), m: first.getMonth() + 1, d: Math.min(day.d, last) };
}
const weekday = (day: Day) => (toDate(day).getDay() + 6) % 7; // Monday 0
const same = (a: Day, b: Day) => a.y === b.y && a.m === b.m && a.d === b.d;
const before = (a: Day, b: Day) => dayString(a) < dayString(b);

export interface DatePickerProps {
  label: string;
  labelledBy?: string;
  id?: string;
  value: string;
  onChange: (value: string) => void;
  /** The first day that can be chosen (today for a one-time alarm). */
  min?: string;
  /** Today, for the mark (tests and the catalogue pass a fixed day). */
  today?: string;
  size?: 'lg';
  disabled?: boolean;
}

export function DatePicker({ label, labelledBy, id, value, onChange, min, today, size, disabled }: DatePickerProps) {
  const { t, lang } = useI18n();
  const auto = useId();
  const buttonId = id ?? `dp${auto}`;
  const gridId = `${buttonId}-g`;
  const titleId = `${buttonId}-t`;
  const button = useRef<HTMLButtonElement>(null);
  const focusDay = useRef<HTMLButtonElement>(null);
  const overlay = useOverlay(button);
  const chosen = parseDay(value);
  const now = today ? parseDay(today) : fromDate(new Date());
  const floor = min ? parseDay(min) : null;
  const [view, setView] = useState<Day>(chosen);

  const label1 = new Intl.DateTimeFormat(lang, { month: 'long', day: 'numeric', weekday: 'short' }).format(toDate(chosen));
  const month = new Intl.DateTimeFormat(lang, { year: 'numeric', month: 'long' }).format(toDate(view));
  const dayName = new Intl.DateTimeFormat(lang, { weekday: 'short' });
  const dayLong = new Intl.DateTimeFormat(lang, { weekday: 'long' });
  const fullDay = new Intl.DateTimeFormat(lang, { year: 'numeric', month: 'long', day: 'numeric', weekday: 'long' });
  const mondays = Array.from({ length: 7 }, (_, i) => new Date(2024, 0, 1 + i)); // 1 January 2024 was a Monday

  const move = (to: Day) => {
    setView(to);
    requestAnimationFrame(() => focusDay.current?.focus());
  };
  const choose = (day: Day) => {
    if (floor && before(day, floor)) return;
    overlay.close(true);
    if (!same(day, chosen)) onChange(dayString(day));
  };
  const onGridKey = (e: KeyboardEvent<HTMLDivElement>) => {
    const by: Record<string, () => Day> = {
      ArrowLeft: () => addDays(view, -1), ArrowRight: () => addDays(view, 1), ArrowUp: () => addDays(view, -7), ArrowDown: () => addDays(view, 7),
      PageUp: () => addMonths(view, -1), PageDown: () => addMonths(view, 1), Home: () => addDays(view, -weekday(view)), End: () => addDays(view, 6 - weekday(view)),
    };
    if (by[e.key]) { e.preventDefault(); move(by[e.key]()); }
  };

  const first = { y: view.y, m: view.m, d: 1 };
  const lead = weekday(first);
  const days = new Date(view.y, view.m, 0).getDate();
  const cells: (Day | null)[] = [...Array<null>(lead).fill(null), ...Array.from({ length: days }, (_, i) => ({ y: view.y, m: view.m, d: i + 1 }))];
  while (cells.length % 7) cells.push(null);
  const weeks = Array.from({ length: cells.length / 7 }, (_, w) => cells.slice(w * 7, w * 7 + 7));

  return (
    <>
      <PickButton refEl={button} id={buttonId} label={label} labelledBy={labelledBy} expanded={overlay.open} controls={gridId} popup="dialog"
        icon="week" value={label1} disabled={disabled} size={size}
        onToggle={() => { if (overlay.open) overlay.close(true); else { setView(chosen); overlay.show(); } }}
        onKeyDown={(e) => { if (opensOn(e) && !overlay.open) { e.preventDefault(); setView(chosen); overlay.show(); } }} />
      <Overlay open={overlay.open} mode={overlay.mode} onClose={overlay.close} anchor={button} title={label} trap dialog initialFocus={focusDay}>
        <div className="cal">
          <div className="cal-h">
            <button type="button" className="icon-btn" aria-label={t('web.ds.prevMonth')} onClick={() => setView(addMonths(view, -1))}><Icon name="back" size={18} /></button>
            <h3 id={titleId} aria-live="polite">{month}</h3>
            <button type="button" className="icon-btn" aria-label={t('web.ds.nextMonth')} onClick={() => setView(addMonths(view, 1))}><Icon name="chev" size={18} /></button>
          </div>
          <div id={gridId} className="cal-g" role="grid" aria-labelledby={titleId} onKeyDown={onGridKey}>
            <div role="row">{mondays.map((d) => <span key={d.getDay()} role="columnheader" className="cal-d" title={dayLong.format(d)}>{dayName.format(d)}</span>)}</div>
            {weeks.map((week, w) => (
              <div key={w} role="row">
                {week.map((day, i) => {
                  if (!day) return <span key={i} role="gridcell" />;
                  const off = !!floor && before(day, floor);
                  const isView = same(day, view);
                  return (
                    <button key={i} ref={isView ? focusDay : undefined} type="button" role="gridcell" className={same(day, now) ? 'num today' : 'num'}
                      tabIndex={isView ? 0 : -1} aria-selected={same(day, chosen)} aria-disabled={off || undefined} aria-current={same(day, now) ? 'date' : undefined}
                      aria-label={fullDay.format(toDate(day))} onClick={() => choose(day)} onFocus={() => !isView && setView(day)}>
                      {day.d}
                    </button>
                  );
                })}
              </div>
            ))}
          </div>
        </div>
      </Overlay>
    </>
  );
}
