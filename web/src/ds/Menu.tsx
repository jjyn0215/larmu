import { useId, useRef, useState, type KeyboardEvent } from 'react';
import { Icon, type IconName } from './Icon';
import { Overlay, useOverlay } from './Overlay';
import { Tooltip } from './Tooltip';

/**
 * The “more” menu (web v4 plan 2.2 C4): an icon button that opens a menu of actions. Keys (README 키보드): ↑ ↓ (round), Home
 * End, a letter goes to the next item starting with it, Enter or Space runs it, Escape closes with focus on the button, Tab
 * closes and goes on. Closed, ↑ ↓ open it on the last or first item. Dangerous items come last, under a line, in red.
 */
export interface MenuItem {
  label: string;
  onSelect: () => void;
  icon?: IconName;
  danger?: boolean;
  /** A line above this item. */
  separated?: boolean;
  disabled?: boolean;
}

export function Menu({ label, items, icon = 'more', id }: { label: string; items: readonly MenuItem[]; icon?: IconName; id?: string }) {
  const auto = useId();
  const buttonId = id ?? `mn${auto}`;
  const menuId = `${buttonId}-m`;
  const button = useRef<HTMLButtonElement>(null);
  const list = useRef<HTMLUListElement>(null);
  const overlay = useOverlay(button);
  const [active, setActive] = useState(0);
  const usable = items.map((it, i) => (it.disabled ? -1 : i)).filter((i) => i >= 0);
  const focusItem = (i: number) => {
    setActive(i);
    list.current?.querySelectorAll<HTMLElement>('[role="menuitem"]')[i]?.focus();
  };
  const show = (at: 'first' | 'last') => {
    setActive(at === 'first' ? usable[0] ?? 0 : usable[usable.length - 1] ?? 0);
    overlay.show();
  };
  const run = (i: number) => {
    const it = items[i];
    if (!it || it.disabled) return;
    overlay.close(true);
    it.onSelect();
  };
  const onMenuKey = (e: KeyboardEvent<HTMLUListElement>) => {
    const at = Math.max(0, usable.indexOf(active));
    const n = usable.length;
    if (!n) return;
    if (e.key === 'ArrowDown') { e.preventDefault(); focusItem(usable[(at + 1) % n]); }
    else if (e.key === 'ArrowUp') { e.preventDefault(); focusItem(usable[(at - 1 + n) % n]); }
    else if (e.key === 'Home') { e.preventDefault(); focusItem(usable[0]); }
    else if (e.key === 'End') { e.preventDefault(); focusItem(usable[n - 1]); }
    else if (e.key.length === 1 && e.key !== ' ' && !e.ctrlKey && !e.metaKey && !e.altKey) {
      const k = e.key.toLowerCase();
      for (let s = 1; s <= n; s++) {
        const i = usable[(at + s) % n];
        if (items[i].label.toLowerCase().startsWith(k)) { e.preventDefault(); focusItem(i); break; }
      }
    }
  };
  return (
    <>
      <Tooltip text={label}>
        <button ref={button} type="button" id={buttonId} className="icon-btn" aria-label={label} aria-haspopup="menu" aria-expanded={overlay.open}
          aria-controls={overlay.open ? menuId : undefined} onClick={() => (overlay.open ? overlay.close(true) : show('first'))}
          onKeyDown={(e) => {
            if (overlay.open) return;
            if (e.key === 'ArrowDown') { e.preventDefault(); show('first'); }
            else if (e.key === 'ArrowUp') { e.preventDefault(); show('last'); }
          }}>
          <Icon name={icon} />
        </button>
      </Tooltip>
      <Overlay open={overlay.open} mode={overlay.mode} onClose={overlay.close} anchor={button} title={label}
        initialFocus={{ get current() { return list.current?.querySelectorAll<HTMLElement>('[role="menuitem"]')[active] ?? null; } }}>
        <ul ref={list} id={menuId} className="menu" role="menu" aria-label={label} onKeyDown={onMenuKey}>
          {items.map((it, i) => [
            it.separated ? <li key={`sep${i}`} className="menu-sep" role="separator" /> : null,
            <li key={i} role="none">
              <button type="button" role="menuitem" tabIndex={i === active ? 0 : -1} className={it.danger ? 'mi danger' : 'mi'}
                aria-disabled={it.disabled || undefined} onClick={() => run(i)} onFocus={() => setActive(i)}>
                {it.icon ? <Icon name={it.icon} size={18} /> : null}<span>{it.label}</span>
              </button>
            </li>,
          ])}
        </ul>
      </Overlay>
    </>
  );
}
