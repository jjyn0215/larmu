import { useT } from '../i18n/I18nProvider';
import type { Formats } from './format';

const pad = (n: number) => String(n).padStart(2, '0');

/**
 * Every minute, 00–59 (user decision 2026-10-29): the phone's dial snaps to 5 minutes but its input field and −/+ reach any
 * minute, and the design had carried over only the snap. With two-digit labels the select's type-ahead goes to “37” as typed.
 */
const MINUTES = Array.from({ length: 60 }, (_, m) => m);
/** 12, 1 … 11: the hours of a half day as a 12-hour clock shows them (0 is 12). */
const HALF_DAY = Array.from({ length: 12 }, (_, h) => h);

/**
 * The time of a rule as the account writes times (web polish 2026-12-03): 00–23 and the minute, or, for a 12-hour account,
 * 오전/오후 (the language's day periods, where the language puts them: before the hour in ko and ja, after it in en), 12, 1 … 11
 * and the minute. The selects say the whole time, so nothing repeats it beside them.
 */
export function TimeFields({ value, f, onChange }: { value: string; f: Formats; onChange(hhmm: string): void }) {
  const t = useT();
  const [hour, minute] = value.split(':').map(Number);
  const set = (h: number, m: number) => onChange(`${pad(h)}:${pad(m)}`);
  const minutes = (
    <select className="field sm" aria-label={t('edit.unit.m')} value={minute} onChange={(e) => set(hour, Number(e.target.value))}>
      {MINUTES.map((m) => <option key={m} value={m}>{pad(m)}</option>)}
    </select>
  );
  const colon = <span className="colon" aria-hidden="true">:</span>;
  if (!f.h12) {
    return (
      <div className="peek-time">
        <select className="field sm" aria-label={t('edit.unit.h')} value={hour} onChange={(e) => set(Number(e.target.value), minute)}>
          {Array.from({ length: 24 }, (_, h) => <option key={h} value={h}>{pad(h)}</option>)}
        </select>
        {colon}{minutes}
      </div>
    );
  }
  const afternoon = hour >= 12;
  const period = (
    <select className="field sm" aria-label={t('edit.ampm')} value={afternoon ? 1 : 0} onChange={(e) => set((hour % 12) + Number(e.target.value) * 12, minute)}>
      {f.dayPeriods.map((p, i) => <option key={p} value={i}>{p}</option>)}
    </select>
  );
  return (
    <div className="peek-time">
      {f.periodFirst ? period : null}
      <select className="field sm" aria-label={t('edit.unit.h')} value={hour % 12} onChange={(e) => set(Number(e.target.value) + (afternoon ? 12 : 0), minute)}>
        {HALF_DAY.map((h) => <option key={h} value={h}>{h === 0 ? 12 : h}</option>)}
      </select>
      {colon}{minutes}
      {f.periodFirst ? null : period}
    </div>
  );
}
