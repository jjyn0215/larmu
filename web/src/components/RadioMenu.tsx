import { useCallback, useEffect, useId, useRef, useState, type KeyboardEvent, type ReactNode } from 'react';
import type { Translate } from '../i18n/I18nProvider';
import { useT } from '../i18n/I18nProvider';
import { leaveGhost } from './exitGhost';
import { Icon } from './Icon';

export interface MenuOption<V extends string> {
  value: V;
  label: string;
  description?: string;
  disabled?: boolean;
}

export interface RadioMenuProps<V extends string> {
  /** Accessible name of the button (says what it changes and the current value). */
  buttonLabel: string;
  /** Visible button content (current value). */
  children: ReactNode;
  /** Accessible name of the menu. */
  menuLabel: string;
  options: readonly MenuOption<V>[];
  value: V;
  /** Called after the menu has closed and focus is back on the button, so a confirm dialog opened here returns there. */
  onSelect(value: V): void;
  note?: ReactNode;
  disabled?: boolean;
}

/**
 * Menu button with a single-choice menu (WAI-ARIA menu button + `menuitemradio`, README: 웹 역할 메뉴). Enter/Space/↓ open
 * on the checked item (↑ from the end), ↑/↓ wrap, Home/End, Esc closes back to the button, Tab closes and moves on,
 * a click outside closes. Each item shows its description (linked with aria-describedby).
 */
export function RadioMenu<V extends string>({ buttonLabel, children, menuLabel, options, value, onSelect, note, disabled }: RadioMenuProps<V>) {
  const [open, setOpen] = useState(false);
  const [start, setStart] = useState<'checked' | 'last'>('checked');
  const anchor = useRef<HTMLDivElement>(null);
  const button = useRef<HTMLButtonElement>(null);
  const menu = useRef<HTMLDivElement | null>(null);
  /** The menu fades out as it faded in (leaveGhost) when it closes. */
  const menuRef = useCallback((el: HTMLDivElement | null) => {
    if (el) menu.current = el;
    else { leaveGhost(menu.current); menu.current = null; }
  }, []);
  const menuId = useId();
  const baseId = useId();

  const items = () => Array.from(menu.current?.querySelectorAll<HTMLElement>('[role="menuitemradio"]:not([aria-disabled="true"])') ?? []);

  useEffect(() => {
    if (!open) return;
    const list = items();
    const checked = list.find((el) => el.getAttribute('aria-checked') === 'true');
    (start === 'last' ? list[list.length - 1] : checked ?? list[0])?.focus();
    const onPointerDown = (e: PointerEvent) => {
      if (!anchor.current?.contains(e.target as Node)) setOpen(false);
    };
    document.addEventListener('pointerdown', onPointerDown);
    return () => document.removeEventListener('pointerdown', onPointerDown);
  }, [open, start]);

  const close = (refocus: boolean) => {
    setOpen(false);
    if (refocus) button.current?.focus();
  };

  const onButtonKeyDown = (e: KeyboardEvent) => {
    if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
      e.preventDefault();
      setStart(e.key === 'ArrowUp' ? 'last' : 'checked');
      setOpen(true);
    }
  };

  const onMenuKeyDown = (e: KeyboardEvent) => {
    const list = items();
    const at = list.indexOf(document.activeElement as HTMLElement);
    const move = (i: number) => list[(i + list.length) % list.length]?.focus();
    switch (e.key) {
      case 'ArrowDown': e.preventDefault(); move(at + 1); break;
      case 'ArrowUp': e.preventDefault(); move(at - 1); break;
      case 'Home': e.preventDefault(); move(0); break;
      case 'End': e.preventDefault(); move(list.length - 1); break;
      case 'Escape':
        // Handled here so an enclosing peek or dialog does not close too.
        e.preventDefault();
        e.stopPropagation();
        close(true);
        break;
      case 'Tab': close(false); break;
    }
  };

  const choose = (next: V) => {
    close(true);
    onSelect(next);
  };

  return (
    <div ref={anchor} className="menu-anchor">
      <button ref={button} type="button" className="btn btn-glass btn-sm" aria-haspopup="menu" aria-expanded={open} aria-controls={open ? menuId : undefined}
        aria-label={buttonLabel} disabled={disabled} onKeyDown={onButtonKeyDown}
        onClick={() => { setStart('checked'); setOpen((o) => !o); }}>
        {children}
        <Icon name="chevDown" size={16} />
      </button>
      {open ? (
        <div ref={menuRef} id={menuId} className="role-menu glass" role="menu" aria-label={menuLabel} onKeyDown={onMenuKeyDown}>
          {options.map((o, i) => (
            <button key={o.value} type="button" role="menuitemradio" tabIndex={-1} className="rm-item" aria-checked={o.value === value}
              aria-disabled={o.disabled || undefined} aria-describedby={o.description ? `${baseId}-${i}` : undefined}
              onClick={() => { if (!o.disabled) choose(o.value); }}>
              <span className="rm-t">{o.label}{o.value === value ? <Icon name="check" size={18} /> : null}</span>
              {o.description ? <span className="rm-d" id={`${baseId}-${i}`}>{o.description}</span> : null}
            </button>
          ))}
          {note ? <p className="rm-note">{note}</p> : null}
        </div>
      ) : null}
    </div>
  );
}

export type GroupRole = 'owner' | 'admin' | 'member';
export const GROUP_ROLES: readonly GroupRole[] = ['owner', 'admin', 'member'];

/** What each role may do, in the web's words (no “·” lists: copy-diet §3 E). */
const ROLE_DESC = { owner: 'web.role.owner', admin: 'web.role.admin', member: 'role.desc.member' } as const;

export const roleOptions = (t: Translate): MenuOption<GroupRole>[] =>
  GROUP_ROLES.map((r) => ({ value: r, label: t(`role.${r}`), description: t(ROLE_DESC[r]) }));

/**
 * A member's role menu (group members tab, W3): owner/admin/member with what each may do, and the reminder that a role
 * is not remote-control consent. Choosing owner is an immediate transfer: the caller asks with an alertdialog first.
 */
export function RoleMenu({ memberName, role, onSelect, disabled }: { memberName: string; role: GroupRole; onSelect(role: GroupRole): void; disabled?: boolean }) {
  const t = useT();
  return (
    <RadioMenu buttonLabel={t('mem.changeRole', { name: memberName, role: t(`role.${role}`) })} menuLabel={t('role.title', { name: memberName })}
      options={roleOptions(t)} value={role} onSelect={onSelect} note={t('web.role.note')} disabled={disabled}>
      {t(`role.${role}`)}
    </RadioMenu>
  );
}
