import { useLayoutEffect, useRef, type KeyboardEvent, type ReactNode, type RefObject } from 'react';
import { Icon, type IconName } from './Icon';

/**
 * Segments and tabs (web v4 plan 2.2 C2). Both mark the chosen one with a sliding indicator (`[data-ind] > .ind`, moved with
 * transform over --b2-dur; none when motion is reduced, the tokens make it 1 ms). Segments switch a view of the same screen
 * (a radio group); tabs move between things of a kind (a tab list). Keys: ← → (round), Home End; moving chooses at once.
 */
export interface Segment<V extends string> { value: V; label: string; icon?: IconName }

/** Keeps the indicator under the chosen item: its left and width, again when the container's size changes. */
function useIndicator(box: RefObject<HTMLElement | null>, selector: string, key: unknown) {
  const ind = useRef<HTMLElement>(null);
  useLayoutEffect(() => {
    const host = box.current;
    const mark = ind.current;
    if (!host || !mark) return;
    const place = () => {
      const on = host.querySelector<HTMLElement>(selector);
      mark.style.opacity = on ? '1' : '0';
      if (!on) return;
      mark.style.width = `${on.offsetWidth}px`;
      mark.style.transform = `translateX(${on.offsetLeft}px)`;
    };
    place();
    // Again when the box or any item changes size — the web font arriving changes the items, not always the box.
    let live = true;
    void host.ownerDocument.fonts?.ready.then(() => { if (live) place(); });
    if (typeof ResizeObserver === 'undefined') return () => { live = false; };
    const watch = new ResizeObserver(place);
    watch.observe(host);
    for (const item of host.children) if (item !== mark) watch.observe(item);
    return () => { live = false; watch.disconnect(); };
  }, [box, selector, key]);
  return ind;
}

/** Index after a roving key (← → round, Home End); null for other keys. */
export function roved(key: string, at: number, n: number): number | null {
  if (key === 'ArrowRight' || key === 'ArrowDown') return (at + 1) % n;
  if (key === 'ArrowLeft' || key === 'ArrowUp') return (at - 1 + n) % n;
  if (key === 'Home') return 0;
  if (key === 'End') return n - 1;
  return null;
}

export function Segmented<V extends string>({ label, options, value, onChange, hideLabels }: { label: string; options: readonly Segment<V>[]; value: V; onChange: (v: V) => void; hideLabels?: boolean }) {
  const box = useRef<HTMLSpanElement>(null);
  const ind = useIndicator(box, '[aria-checked="true"]', value);
  const onKey = (e: KeyboardEvent<HTMLSpanElement>) => {
    const at = options.findIndex((o) => o.value === value);
    const next = roved(e.key, Math.max(0, at), options.length);
    if (next === null || e.key === 'ArrowUp' || e.key === 'ArrowDown') return;
    e.preventDefault();
    onChange(options[next].value);
    requestAnimationFrame(() => box.current?.querySelectorAll<HTMLElement>('[role="radio"]')[next]?.focus());
  };
  return (
    <span ref={box} className="seg" role="radiogroup" aria-label={label} data-ind="" onKeyDown={onKey}>
      <i ref={ind} className="ind" aria-hidden="true" />
      {options.map((o) => (
        <button key={o.value} type="button" role="radio" aria-checked={o.value === value} tabIndex={o.value === value ? 0 : -1}
          aria-label={hideLabels ? o.label : undefined} onClick={() => onChange(o.value)}>
          {o.icon ? <Icon name={o.icon} size={18} /> : null}{hideLabels ? null : <span>{o.label}</span>}
        </button>
      ))}
    </span>
  );
}

export interface TabItem<V extends string> { value: V; label: string; icon?: IconName; lead?: ReactNode }

/** The tab list; the page renders the panels with `tabPanelProps(id, value)`. `underline` is the underlined variant. */
export function Tabs<V extends string>({ id, label, tabs, value, onChange, underline }: { id: string; label: string; tabs: readonly TabItem<V>[]; value: V; onChange: (v: V) => void; underline?: boolean }) {
  const box = useRef<HTMLDivElement>(null);
  const ind = useIndicator(box, '[aria-selected="true"]', value);
  const onKey = (e: KeyboardEvent<HTMLDivElement>) => {
    if (e.key === 'ArrowUp' || e.key === 'ArrowDown') return;
    const at = tabs.findIndex((x) => x.value === value);
    const next = roved(e.key, Math.max(0, at), tabs.length);
    if (next === null) return;
    e.preventDefault();
    onChange(tabs[next].value);
    requestAnimationFrame(() => box.current?.querySelectorAll<HTMLElement>('[role="tab"]')[next]?.focus());
  };
  return (
    <div ref={box} className={underline ? 'tabs ul' : 'tabs'} role="tablist" aria-label={label} data-ind="" onKeyDown={onKey}>
      <i ref={ind} className="ind" aria-hidden="true" />
      {tabs.map((x) => (
        <button key={x.value} type="button" role="tab" id={`${id}-tab-${x.value}`} className="tab" aria-selected={x.value === value}
          // Only the chosen tab's panel is on the page: the others point at nothing (APG allows the one that is there).
          aria-controls={x.value === value ? `${id}-panel-${x.value}` : undefined} tabIndex={x.value === value ? 0 : -1} onClick={() => onChange(x.value)}>
          {x.lead}{x.icon ? <Icon name={x.icon} size={18} /> : null}{x.label}
        </button>
      ))}
    </div>
  );
}

export const tabPanelProps = (id: string, value: string) => ({ id: `${id}-panel-${value}`, role: 'tabpanel', 'aria-labelledby': `${id}-tab-${value}`, tabIndex: 0 }) as const;

/**
 * The days of the week as toggles (aria-pressed), Monday first unless `order` says the week starts on another day (the
 * account's region); each is in the Tab order. `value` holds 1 (Monday) to 7. Names come from the browser in the page's
 * language: short on the button, the full name as its accessible name.
 */
const WEEK = [1, 2, 3, 4, 5, 6, 7] as const;

export function DayPicker({ label, value, onChange, lang, disabled, order = WEEK }: {
  label: string; value: readonly number[]; onChange: (days: number[]) => void; lang: string; disabled?: boolean; order?: readonly number[];
}) {
  const short = new Intl.DateTimeFormat(lang, { weekday: 'narrow' });
  const long = new Intl.DateTimeFormat(lang, { weekday: 'long' });
  const toggle = (d: number) => onChange(value.includes(d) ? value.filter((x) => x !== d) : [...value, d].sort((a, b) => a - b));
  return (
    <div className="days" role="group" aria-label={label}>
      {order.map((d) => {
        const date = new Date(2024, 0, d); // 1 January 2024 was a Monday
        return (
          <button key={d} type="button" className="day" aria-pressed={value.includes(d)} aria-label={long.format(date)} disabled={disabled} onClick={() => toggle(d)}>
            {short.format(date)}
          </button>
        );
      })}
    </div>
  );
}
