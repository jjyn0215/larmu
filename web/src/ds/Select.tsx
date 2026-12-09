import { useId, useMemo, useRef, useState, type KeyboardEvent, type ReactNode, type RefObject } from 'react';
import { Icon, type IconName } from './Icon';
import { scrollBehavior } from './motion';
import { Overlay, useOverlay } from './Overlay';

/**
 * B2's drop-down (listbox) and the searchable time-zone combobox (web v4 plan 2.2 C4, design/web-v4 README “키보드”). Both open
 * a list in the layer engine (ds/Overlay.tsx: a popover from 600 px, a modal bottom sheet under it) — never the system's
 * picker, so the list looks the same in every browser and theme.
 */
export interface Option<V extends string = string> {
  value: V;
  label: string;
  /** A second, quieter line (UTC+9, a count…). */
  sub?: string;
  /** More words a search finds it by (the combobox: English names, countries). */
  keywords?: string;
  disabled?: boolean;
}

interface Labelled {
  /** The control's name (also the sheet's title). */
  label: string;
  /** Labelled by a visible label instead (its id). Either way the button's name is the label, then the value it shows. */
  labelledBy?: string;
  id?: string;
}

const enabled = <V extends string>(options: readonly Option<V>[]) => options.filter((o) => !o.disabled);
const optId = (base: string, i: number) => `${base}-o${i}`;

/** Moves through enabled options: a step (±1, ±8), the first or the last; stops at the ends. */
function moved<V extends string>(options: readonly Option<V>[], from: number, by: number | 'home' | 'end'): number {
  const ok = options.map((o, i) => (o.disabled ? -1 : i)).filter((i) => i >= 0);
  if (!ok.length) return -1;
  if (by === 'home') return ok[0];
  if (by === 'end') return ok[ok.length - 1];
  const at = Math.max(0, ok.indexOf(from));
  return ok[Math.min(ok.length - 1, Math.max(0, (from < 0 ? (by > 0 ? -1 : ok.length) : at) + by))];
}

function OptionRows<V extends string>({ base, options, selected, active, onPick, onHover }: {
  base: string; options: readonly Option<V>[]; selected: V; active: number; onPick: (i: number) => void; onHover: (i: number) => void;
}) {
  return options.map((o, i) => (
    <li key={o.value} id={optId(base, i)} role="option" className={i === active ? 'opt active' : 'opt'} aria-selected={o.value === selected}
      aria-disabled={o.disabled || undefined} onClick={() => !o.disabled && onPick(i)} onPointerMove={() => !o.disabled && i !== active && onHover(i)}>
      <span>{o.label}</span>{o.sub ? <small>{o.sub}</small> : null}<Icon name="check" size={16} className="ok-ic" />
    </li>
  ));
}

function PickButton({ refEl, id, label, labelledBy, expanded, controls, popup, icon, value, sub, invalid, disabled, size, onToggle, onKeyDown }: {
  refEl: RefObject<HTMLButtonElement | null>; id: string; label: string; labelledBy?: string; expanded: boolean; controls?: string;
  popup: 'listbox' | 'dialog'; icon?: IconName; value: ReactNode; sub?: string; invalid?: boolean; disabled?: boolean; size?: 'lg';
  onToggle: () => void; onKeyDown: (e: KeyboardEvent<HTMLButtonElement>) => void;
}) {
  return (
    // The name is the label and the value shown (“Group Home”, “Time zone Seoul UTC+9”): a closed picker says what it holds.
    <button ref={refEl} type="button" id={id} className={size ? `pick ${size}` : 'pick'} aria-haspopup={popup} aria-expanded={expanded}
      aria-controls={expanded ? controls : undefined} aria-labelledby={`${labelledBy ?? `${id}-l`} ${id}-v`}
      aria-invalid={invalid || undefined} disabled={disabled} onClick={onToggle} onKeyDown={onKeyDown}>
      {labelledBy ? null : <span id={`${id}-l`} className="vh">{label}</span>}
      {icon ? <Icon name={icon} size={18} /> : null}
      <span id={`${id}-v`} className="pv">{value}{sub ? <> <small>{sub}</small></> : null}</span>
      <Icon name="chevDown" size={16} className="chev" />
    </button>
  );
}

/** Keys of a closed picker's button: ↑ ↓ open it (Enter and Space press it). */
const opensOn = (e: KeyboardEvent) => e.key === 'ArrowDown' || e.key === 'ArrowUp';

export interface SelectProps<V extends string> extends Labelled {
  value: V;
  options: readonly Option<V>[];
  onChange: (value: V) => void;
  icon?: IconName;
  size?: 'lg';
  invalid?: boolean;
  disabled?: boolean;
  /** Show the chosen option's second line on the button too. */
  showSub?: boolean;
}

/**
 * Keys (README 키보드): closed ↑ ↓ Enter Space open it. Open: ↑ ↓ move, Home End, PageUp PageDown by eight, Enter or Space
 * choose (and close), Escape closes with focus on the button, Tab closes and goes on (in the sheet Tab stays inside), a letter
 * goes to the next option starting with it.
 */
export function Select<V extends string>({ label, labelledBy, id, value, options, onChange, icon, size, invalid, disabled, showSub }: SelectProps<V>) {
  const auto = useId();
  const buttonId = id ?? `sel${auto}`;
  const listId = `${buttonId}-lb`;
  const button = useRef<HTMLButtonElement>(null);
  const list = useRef<HTMLUListElement>(null);
  const overlay = useOverlay(button);
  const [active, setActive] = useState(-1);
  const current = options.find((o) => o.value === value) ?? options[0];

  const show = () => {
    const at = options.findIndex((o) => o.value === value && !o.disabled);
    setActive(at >= 0 ? at : moved(options, -1, 'home'));
    overlay.show();
  };
  const go = (i: number) => {
    if (i < 0) return;
    setActive(i);
    list.current?.ownerDocument.getElementById(optId(listId, i))?.scrollIntoView?.({ block: 'nearest', behavior: scrollBehavior() });
  };
  const pick = (i: number) => {
    const o = options[i];
    if (!o || o.disabled) return;
    overlay.close(true);
    if (o.value !== value) onChange(o.value);
  };
  const typed = useRef({ text: '', at: 0 });
  const onListKey = (e: KeyboardEvent<HTMLUListElement>) => {
    const k = e.key;
    const step: Record<string, number | 'home' | 'end'> = { ArrowDown: 1, ArrowUp: -1, PageDown: 8, PageUp: -8, Home: 'home', End: 'end' };
    if (k in step) { e.preventDefault(); go(moved(options, active, step[k])); }
    else if (k === 'Enter' || k === ' ') { e.preventDefault(); pick(active); }
    else if (k.length === 1 && !e.ctrlKey && !e.metaKey && !e.altKey) {
      e.preventDefault();
      // Letters typed together within a second find the option starting with all of them; one letter again goes to the next.
      const now = Date.now();
      const text = now - typed.current.at < 1000 && typed.current.text !== k ? typed.current.text + k.toLowerCase() : k.toLowerCase();
      typed.current = { text, at: now };
      const n = options.length;
      const from = Math.max(0, text.length > 1 ? active : active + 1);
      for (let s = 0; s < n; s++) {
        const i = (from + s) % n;
        if (!options[i].disabled && options[i].label.toLowerCase().startsWith(text)) { go(i); break; }
      }
    }
  };

  return (
    <>
      <PickButton refEl={button} id={buttonId} label={label} labelledBy={labelledBy} expanded={overlay.open} controls={listId} popup="listbox"
        icon={icon} value={current?.label ?? ''} sub={showSub ? current?.sub : undefined} invalid={invalid} disabled={disabled} size={size}
        onToggle={() => (overlay.open ? overlay.close(true) : show())} onKeyDown={(e) => { if (opensOn(e) && !overlay.open) { e.preventDefault(); show(); } }} />
      <Overlay open={overlay.open} mode={overlay.mode} onClose={overlay.close} anchor={button} title={label} initialFocus={list}>
        <ul ref={list} id={listId} className="listbox" role="listbox" tabIndex={0} aria-label={label}
          aria-activedescendant={active >= 0 ? optId(listId, active) : undefined} onKeyDown={onListKey}>
          <OptionRows base={listId} options={options} selected={value} active={active} onPick={pick} onHover={setActive} />
        </ul>
      </Overlay>
    </>
  );
}

export interface ComboboxProps<V extends string> extends Labelled {
  value: V;
  options: readonly Option<V>[];
  onChange: (value: V) => void;
  /** The search field's hint and name (`app.tz.search`). */
  searchLabel: string;
  /** Shown when nothing matches (`app.tz.none`). */
  emptyText: string;
  icon?: IconName;
  size?: 'lg';
  disabled?: boolean;
}

/** Each word typed must be in the option's name, second line or keywords. */
export function matches<V extends string>(options: readonly Option<V>[], query: string): number[] {
  const words = query.trim().toLowerCase().split(/\s+/).filter(Boolean);
  return options.map((o, i) => [i, `${o.label} ${o.sub ?? ''} ${o.keywords ?? ''}`.toLowerCase()] as const)
    .filter(([, key]) => words.every((w) => key.includes(w))).map(([i]) => i);
}

/**
 * The searchable combobox (time zones): opening puts focus in its search field; typing filters by name, English name and
 * UTC offset; ↑ ↓ PageUp PageDown move through what is shown, Enter chooses, Escape closes (focus on the button).
 */
export function ZoneCombobox<V extends string>({ label, labelledBy, id, value, options, onChange, searchLabel, emptyText, icon = 'globe', size, disabled }: ComboboxProps<V>) {
  const auto = useId();
  const buttonId = id ?? `cb${auto}`;
  const listId = `${buttonId}-lb`;
  const button = useRef<HTMLButtonElement>(null);
  const input = useRef<HTMLInputElement>(null);
  const list = useRef<HTMLUListElement>(null);
  const overlay = useOverlay(button);
  const [query, setQuery] = useState('');
  const [active, setActive] = useState(-1);
  const shown = useMemo(() => matches(options, query), [options, query]);
  const current = options.find((o) => o.value === value) ?? options[0];

  const show = () => {
    setQuery('');
    const at = options.findIndex((o) => o.value === value);
    setActive(at >= 0 ? at : 0);
    overlay.show();
  };
  const go = (i: number | undefined) => {
    if (i === undefined) return;
    setActive(i);
    list.current?.ownerDocument.getElementById(optId(listId, i))?.scrollIntoView?.({ block: 'nearest', behavior: scrollBehavior() });
  };
  const pick = (i: number) => {
    const o = options[i];
    if (!o || o.disabled) return;
    overlay.close(true);
    if (o.value !== value) onChange(o.value);
  };
  const onInputKey = (e: KeyboardEvent<HTMLInputElement>) => {
    const at = shown.indexOf(active);
    const step: Record<string, number> = { ArrowDown: 1, ArrowUp: -1, PageDown: 8, PageUp: -8 };
    if (e.key in step) {
      e.preventDefault();
      if (shown.length) go(shown[Math.min(shown.length - 1, Math.max(0, (at < 0 ? -1 : at) + step[e.key]))]);
    } else if (e.key === 'Enter') {
      e.preventDefault();
      if (at >= 0) pick(active);
    }
  };
  const visible = shown.map((i) => options[i]);

  return (
    <>
      <PickButton refEl={button} id={buttonId} label={label} labelledBy={labelledBy} expanded={overlay.open} controls={listId} popup="listbox"
        icon={icon} value={current?.label ?? ''} sub={current?.sub} disabled={disabled} size={size}
        onToggle={() => (overlay.open ? overlay.close(true) : show())} onKeyDown={(e) => { if (opensOn(e) && !overlay.open) { e.preventDefault(); show(); } }} />
      <Overlay open={overlay.open} mode={overlay.mode} onClose={overlay.close} anchor={button} title={label} initialFocus={input}>
        <div className="combo">
          <div className="pop-search">
            <Icon name="search" size={16} />
            <input ref={input} type="text" role="combobox" aria-expanded="true" aria-autocomplete="list" aria-controls={listId}
              aria-activedescendant={shown.includes(active) ? optId(listId, active) : undefined} aria-label={searchLabel} placeholder={searchLabel}
              autoComplete="off" value={query} onKeyDown={onInputKey}
              onChange={(e) => { setQuery(e.target.value); const next = matches(options, e.target.value); setActive(next[0] ?? -1); }} />
          </div>
          <ul ref={list} id={listId} className="listbox" role="listbox" aria-label={label}>
            {visible.map((o, j) => {
              const i = shown[j];
              return (
                <li key={o.value} id={optId(listId, i)} role="option" className={i === active ? 'opt active' : 'opt'} aria-selected={o.value === value}
                  aria-disabled={o.disabled || undefined} onClick={() => pick(i)} onPointerMove={() => i !== active && setActive(i)}>
                  <span>{o.label}</span>{o.sub ? <small>{o.sub}</small> : null}<Icon name="check" size={16} className="ok-ic" />
                </li>
              );
            })}
          </ul>
          {visible.length ? null : <p className="opt-empty" role="status">{emptyText}</p>}
        </div>
      </Overlay>
    </>
  );
}

export { PickButton, opensOn };
