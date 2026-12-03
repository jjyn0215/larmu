import { useCallback, useEffect, useId, useRef, useState, type KeyboardEvent } from 'react';
import { leaveGhost } from '../components/exitGhost';
import { Icon } from '../components/Icon';
import { useT } from '../i18n/I18nProvider';
import { useSession } from './SessionProvider';

/** `ji•••@gmail.com`: enough to recognise the account on a shared screen (design web nav). */
export function maskEmail(email: string): string {
  const at = email.lastIndexOf('@');
  if (at <= 0) return email;
  return Array.from(email.slice(0, at)).slice(0, 2).join('') + '•••' + email.slice(at);
}

/**
 * Who is signed in, at the bottom of the side nav, as a menu button (web polish 2026-12-03: a sign-out icon alone at the end
 * of the folded nav was one slip away): the avatar with the name and the masked email (folded to icons: the avatar, its
 * name beside it on hover and keyboard focus), and the menu with 로그아웃. WAI-ARIA menu button: Enter, Space, ↓ and ↑ open
 * on the item, Esc closes back to the button, Tab closes and moves on, a click outside closes.
 */
export function AccountMenu() {
  const t = useT();
  const { state, signOut } = useSession();
  const [open, setOpen] = useState(false);
  const anchor = useRef<HTMLDivElement>(null);
  const button = useRef<HTMLButtonElement>(null);
  const menuEl = useRef<HTMLDivElement | null>(null);
  const menuId = useId();
  const menuRef = useCallback((el: HTMLDivElement | null) => {
    if (el) menuEl.current = el;
    else { leaveGhost(menuEl.current); menuEl.current = null; }
  }, []);

  useEffect(() => {
    if (!open) return;
    menuEl.current?.querySelector<HTMLElement>('[role="menuitem"]')?.focus();
    const away = (e: PointerEvent) => { if (!anchor.current?.contains(e.target as Node)) setOpen(false); };
    document.addEventListener('pointerdown', away);
    return () => document.removeEventListener('pointerdown', away);
  }, [open]);

  if (state.status !== 'signedIn') return null;
  const { displayName, email } = state.profile;
  const close = (refocus: boolean) => { setOpen(false); if (refocus) button.current?.focus(); };
  const onButtonKey = (e: KeyboardEvent) => {
    if (e.key === 'ArrowDown' || e.key === 'ArrowUp') { e.preventDefault(); setOpen(true); }
  };
  const onMenuKey = (e: KeyboardEvent) => {
    const items = Array.from(menuEl.current?.querySelectorAll<HTMLElement>('[role="menuitem"]') ?? []);
    const at = items.indexOf(document.activeElement as HTMLElement);
    const move = (i: number) => items[(i + items.length) % items.length]?.focus();
    switch (e.key) {
      case 'ArrowDown': e.preventDefault(); move(at + 1); break;
      case 'ArrowUp': e.preventDefault(); move(at - 1); break;
      case 'Home': e.preventDefault(); move(0); break;
      case 'End': e.preventDefault(); move(items.length - 1); break;
      case 'Escape': e.preventDefault(); e.stopPropagation(); close(true); break;
      case 'Tab': close(false); break;
    }
  };

  return (
    <div ref={anchor} className="me-anchor tip-host">
      <button ref={button} type="button" className="me-menu-btn" aria-haspopup="menu" aria-expanded={open} aria-controls={open ? menuId : undefined}
        aria-label={t('web.me.menuA11y', { name: displayName })} onKeyDown={onButtonKey} onClick={() => setOpen((v) => !v)}>
        <span className="avatar sm" aria-hidden="true">{Array.from(displayName.trim())[0] ?? <Icon name="user" size={16} />}</span>
        <span className="me-text" aria-hidden="true">
          <span className="me-n">{displayName}</span>
          {email ? <span className="muted me-e">{maskEmail(email)}</span> : null}
        </span>
      </button>
      {/* Folded to icons, the name beside the avatar (drawn from the attribute: the name is in the page once). */}
      <span className="nav-tip" aria-hidden="true" data-tip={displayName} />
      {open ? (
        <div ref={menuRef} id={menuId} className="role-menu me-menu" role="menu" aria-label={displayName} onKeyDown={onMenuKey}>
          <button type="button" role="menuitem" tabIndex={-1} className="rm-item me-item" onClick={() => { setOpen(false); void signOut(); }}>
            <span className="rm-t"><Icon name="logout" size={18} />{t('set.logout')}</span>
          </button>
        </div>
      ) : null}
    </div>
  );
}
