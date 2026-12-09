import { useRef, type CSSProperties, type KeyboardEvent } from 'react';
import { useT } from '../i18n/I18nProvider';
import { Icon } from './Icon';

/**
 * The time of day (web v4 plan 2.2 C5): hour and minute as spinbuttons, B2's big digits with + and − buttons for the mouse (out
 * of the Tab order: the keys do the same). Keys (README 키보드): ↑ ↓ one, PageUp PageDown three hours or ten minutes, Home End
 * the first and last value, digits typed set it (two within 1.2 s make one number). Values wrap. In 12-hour form the hour
 * reads 1–12 and AM/PM is a radio pair. The value is 24-hour `HH:MM` either way; the screens keep their own time logic.
 */
export const TYPE_WINDOW_MS = 1200;
const pad = (n: number) => String(n).padStart(2, '0');
export const parseTime = (s: string) => { const [h, m] = s.split(':').map(Number); return { h: h || 0, m: m || 0 }; };
export const timeString = (h: number, m: number) => `${pad(((h % 24) + 24) % 24)}:${pad(((m % 60) + 60) % 60)}`;

export function TimeField({ value, onChange, h12, label, small, minuteStep = 5, id = 'time' }: {
  value: string; onChange: (value: string) => void; h12?: boolean; label: string; small?: boolean; minuteStep?: number; id?: string;
}) {
  const t = useT();
  const { h, m } = parseTime(value);
  const typed = useRef({ part: '', text: '', at: 0 });
  const pm = h >= 12;
  const shownHour = h12 ? h % 12 || 12 : h;
  const set = (nh: number, nm: number) => { const next = timeString(nh, nm); if (next !== value) onChange(next); };
  const step = (part: 'h' | 'm', by: number) => (part === 'h' ? set(h + by, m) : set(h, m + by));

  const onKey = (part: 'h' | 'm') => (e: KeyboardEvent<HTMLSpanElement>) => {
    const steps: Record<string, number> = { ArrowUp: 1, ArrowDown: -1, PageUp: part === 'h' ? 3 : 10, PageDown: part === 'h' ? -3 : -10 };
    if (e.key in steps) { e.preventDefault(); step(part, steps[e.key]); return; }
    if (e.key === 'Home' || e.key === 'End') {
      e.preventDefault();
      if (part === 'm') set(h, e.key === 'Home' ? 0 : 59);
      else if (h12) set((e.key === 'Home' ? 1 : 12) % 12 + (pm ? 12 : 0), m);
      else set(e.key === 'Home' ? 0 : 23, m);
      return;
    }
    if (/^[0-9]$/.test(e.key)) {
      e.preventDefault();
      const now = Date.now();
      const prev = typed.current;
      const text = prev.part === part && now - prev.at < TYPE_WINDOW_MS ? (prev.text + e.key).slice(-2) : e.key;
      typed.current = { part, text, at: now };
      const n = Number(text);
      if (part === 'm') { if (n <= 59) set(h, n); return; }
      if (h12) { if (n >= 1 && n <= 12) set((n % 12) + (pm ? 12 : 0), m); }
      else if (n <= 23) set(n, m);
    }
  };
  const spin = (part: 'h' | 'm') => {
    const now = part === 'h' ? shownHour : m;
    const [min, max] = part === 'm' ? [0, 59] : h12 ? [1, 12] : [0, 23];
    return (
      <div className="tc">
        <button type="button" className="step" tabIndex={-1} aria-hidden="true" onClick={() => step(part, part === 'h' ? 1 : minuteStep)}><Icon name="plus" size={16} /></button>
        <span id={`${id}-${part}`} className="spinv num" role="spinbutton" tabIndex={0} aria-label={t(part === 'h' ? 'edit.unit.h' : 'edit.unit.m')}
          aria-valuenow={now} aria-valuemin={min} aria-valuemax={max}
          aria-valuetext={part === 'h' && h12 ? `${now} ${t(pm ? 'time.pm' : 'time.am')}` : String(now)} onKeyDown={onKey(part)}>{pad(now)}</span>
        <button type="button" className="step" tabIndex={-1} aria-hidden="true" onClick={() => step(part, part === 'h' ? -1 : -minuteStep)}><Icon name="minus" size={16} /></button>
      </div>
    );
  };
  const ampm = (to: boolean) => { if (to !== pm) set(h + (to ? 12 : -12), m); };
  return (
    <div className={small ? 'tp sm' : 'tp'} role="group" aria-label={label}>
      {spin('h')}
      <span className="tcolon" aria-hidden="true">:</span>
      {spin('m')}
      {h12 ? (
        <div className="seg ampm" role="radiogroup" aria-label={`${t('time.am')} / ${t('time.pm')}`}
          onKeyDown={(e) => { if (['ArrowUp', 'ArrowDown', 'ArrowLeft', 'ArrowRight'].includes(e.key)) { e.preventDefault(); ampm(!pm); (e.currentTarget.querySelector<HTMLElement>(`[aria-checked="false"]`))?.focus(); } }}>
          <button type="button" role="radio" aria-checked={!pm} tabIndex={pm ? -1 : 0} onClick={() => ampm(false)}>{t('time.am')}</button>
          <button type="button" role="radio" aria-checked={pm} tabIndex={pm ? 0 : -1} onClick={() => ampm(true)}>{t('time.pm')}</button>
        </div>
      ) : null}
    </div>
  );
}

/**
 * A range (the snooze minutes, web v4 plan 2.2 C5): the native slider in B2's colours, its value written above it and read as
 * `format(value)` (aria-valuetext); the ends under it. The browser's keys (← → Home End PageUp PageDown).
 */
export function Slider({ label, value, min, max, step = 1, onChange, format = String, id = 'slider', disabled }: {
  label: string; value: number; min: number; max: number; step?: number; onChange: (v: number) => void; format?: (v: number) => string; id?: string; disabled?: boolean;
}) {
  const pct = ((value - min) / (max - min)) * 100;
  return (
    <div className="sl">
      <div className="sl-top"><label className="field-l" htmlFor={id}>{label}</label><output id={`${id}-o`} htmlFor={id}>{format(value)}</output></div>
      <input type="range" className="slider" id={id} min={min} max={max} step={step} value={value} disabled={disabled} aria-valuetext={format(value)}
        style={{ '--val': `${pct}%` } as CSSProperties} onChange={(e) => onChange(Number(e.target.value))} />
      <div className="sl-scale" aria-hidden="true"><span>{format(min)}</span><span>{format(max)}</span></div>
    </div>
  );
}
