import { useCallback, useEffect, useLayoutEffect, useRef, useState, type MouseEvent, type ReactNode } from 'react';
import { IconButton } from '../components/Button';
import { Icon, type IconName } from '../components/Icon';
import { Logo } from '../components/Logo';
import { useHelp } from '../help/help';
import { useT } from '../i18n/I18nProvider';
import type { StringKey } from '../i18n/strings';
import { Link } from '../router/Link';
import type { NavMode } from './navLayout';

export interface NavItem {
  path: string;
  label: StringKey;
  icon: IconName;
}

export interface SideNavProps {
  id: string;
  items: readonly NavItem[];
  current: string;
  mode: NavMode;
  footer?: ReactNode;
  /** Wide/rail: fold or unfold (the remembered choice). */
  onToggle?: () => void;
  /** Drawer: close it (its button). */
  onClose?: () => void;
  /** Drawer: a link was clicked (the drawer decides: a modifier key opens elsewhere, the current page closes it onto its heading). */
  onNavigate?: (e: MouseEvent, path: string) => void;
  /** Drawer: where focus goes when the help opened from it closes (the drawer is gone by then). */
  helpReturn?: () => HTMLElement | null;
}

/**
 * Side navigation (design/web-v2 관리 레이아웃), from the top of the window to its bottom (web polish 2026-12-03): the brand and
 * the fold button, the four pages, then the help and the account menu at the bottom. Folded to icons, the brand is the button
 * that unfolds it (the fold icon shows on hover and focus), every link and button keeps its name (read by screen readers,
 * shown beside it on hover and keyboard focus — the pointer can move onto the name, and Esc anywhere in the page hides it
 * until focus or the pointer moves on to another one, not when Esc gives focus back to a button, WCAG 1.4.13), the
 * current page stays marked, and the tab order is the same. In the drawer the first button closes it.
 */
export function SideNav({ id, items, current, mode, footer, onToggle, onClose, onNavigate, helpReturn }: SideNavProps) {
  const t = useT();
  const help = useHelp();
  const rail = mode === 'rail';
  const [tipsHidden, setTipsHidden] = useState(false);
  // Folding swaps the button (the fold icon wide, the brand folded): focus that was on one goes to the other.
  const toggleButton = useRef<HTMLButtonElement>(null);
  const toggled = useRef(false);
  const fold = () => { toggled.current = document.activeElement === toggleButton.current; onToggle?.(); };
  useLayoutEffect(() => {
    if (toggled.current) toggleButton.current?.focus();
    toggled.current = false;
  }, [mode]);
  // WCAG 1.4.13 dismissible: Esc hides the names wherever focus is (a name shows on hover while focus is in the page), in the
  // capture phase so a handler that stops it (a menu closing) still lets it through. Nothing else is done with the key.
  // Focus that Esc itself moves (the account menu or the help closing gives it back to its button) does not bring a name
  // back: only focus after another key (Tab) or the pointer does.
  // Wide, the fold button has a name too (review: its Esc was only heard folded); the drawer shows none.
  const escaped = useRef(false);
  const tips = mode !== 'drawer';
  useEffect(() => {
    if (!tips) return undefined;
    const onKey = (e: KeyboardEvent) => {
      escaped.current = e.key === 'Escape';
      if (escaped.current) setTipsHidden(true);
    };
    const onPointer = () => { escaped.current = false; };
    document.addEventListener('keydown', onKey, true);
    document.addEventListener('pointerdown', onPointer, true);
    return () => {
      document.removeEventListener('keydown', onKey, true);
      document.removeEventListener('pointerdown', onPointer, true);
    };
  }, [tips]);
  // Wide, the nav scrolls (a low window: the help and the account stay reachable), so the fold button's name cannot hang out
  // of it as the folded names do: it is fixed to the window, beside the button (its edge as CSS --tip-x/--tip-y), placed again
  // when the pointer or focus comes to it and on any scroll or resize. It stays inside its item, so hovering it keeps it.
  const foldTip = useRef<HTMLSpanElement>(null);
  const placeFoldTip = useCallback(() => {
    const el = foldTip.current;
    const b = toggleButton.current;
    if (!el || !b) return;
    const r = b.getBoundingClientRect();
    const rtl = getComputedStyle(b).direction === 'rtl';
    el.style.setProperty('--tip-x', `${rtl ? document.documentElement.clientWidth - r.left : r.right}px`);
    el.style.setProperty('--tip-y', `${r.top + r.height / 2}px`);
  }, []);
  useLayoutEffect(() => {
    if (mode !== 'wide') return undefined;
    placeFoldTip();
    document.addEventListener('scroll', placeFoldTip, { capture: true, passive: true });
    window.addEventListener('resize', placeFoldTip);
    return () => {
      document.removeEventListener('scroll', placeFoldTip, { capture: true });
      window.removeEventListener('resize', placeFoldTip);
    };
  }, [mode, placeFoldTip]);
  // The item under the pointer: after Esc a name comes back only when the pointer moves on to another item (moving onto the
  // name itself, which is inside the item, does not bring it back), or leaves the nav and comes back.
  const hovered = useRef<Element | null>(null);
  const tip = (text: string) => (rail ? <span className="nav-tip" aria-hidden="true">{text}</span> : null);
  return (
    <nav id={id} className="web-nav" data-mode={mode} data-tips={tipsHidden ? 'hidden' : undefined} aria-label={t('web.menu')}
      onFocus={() => { if (!escaped.current) setTipsHidden(false); }}
      onPointerOver={(e) => {
        const host = (e.target as Element).closest('.tip-host');
        if (host === hovered.current) return;
        hovered.current = host;
        if (tipsHidden && host && !host.contains(document.activeElement)) setTipsHidden(false);
      }}
      onPointerLeave={() => { hovered.current = null; }}>
      <div className="nav-top">
        {rail ? (
          <span className="tip-host">
            <button ref={toggleButton} type="button" className="rail-toggle" aria-label={t('web.nav.expand')} aria-controls={id} aria-expanded={false} onClick={fold}>
              <Logo size={28} /><Icon name="sidebar" />
            </button>
            {tip(t('web.nav.expand'))}
          </span>
        ) : (
          <>
            <span className="logo"><Logo size={28} /><span className="nav-label">{t('appName')}</span></span>
            {mode === 'drawer' ? (
              <IconButton icon="close" label={t('web.nav.close')} onClick={onClose} />
            ) : (
              <span className="tip-host" onPointerEnter={placeFoldTip} onFocus={placeFoldTip}>
                <IconButton ref={toggleButton} icon="sidebar" label={t('web.nav.collapse')} aria-controls={id} aria-expanded onClick={fold} />
                <span ref={foldTip} className="nav-tip tip-fold" aria-hidden="true">{t('web.nav.collapse')}</span>
              </span>
            )}
          </>
        )}
      </div>
      <ul className="nav-list">
        {items.map((item) => (
          <li key={item.path} className="tip-host">
            <Link to={item.path} aria-current={item.path === current ? 'page' : undefined} onClick={onNavigate && ((e) => onNavigate(e, item.path))}>
              <Icon name={item.icon} size={22} />
              <span className="nav-label">{t(item.label)}</span>
            </Link>
            {tip(t(item.label))}
          </li>
        ))}
      </ul>
      <div className="nav-end">
        {help ? (
          <span className="tip-host">
            {/* Focus comes back to it on close even where a click does not focus a button (Safari); from the drawer, which
                closes first, to the menu button. */}
            <button type="button" className="nav-btn"
              onClick={(e) => {
                const b = e.currentTarget;
                if (mode === 'drawer') { onClose?.(); help.open(null, helpReturn); } else help.open(null, () => b);
              }}>
              <Icon name="info" size={22} />
              <span className="nav-label">{t('web.help.title')}</span>
            </button>
            {tip(t('web.help.title'))}
          </span>
        ) : null}
        {footer ? <div className="me">{footer}</div> : null}
      </div>
    </nav>
  );
}
