import { useState, type MouseEvent, type ReactNode } from 'react';
import { IconButton } from '../components/Button';
import { Icon, type IconName } from '../components/Icon';
import { Logo } from '../components/Logo';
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
}

/**
 * Side navigation (design/web-v2 관리 레이아웃): the brand and the fold button on the first line, then the four pages and the
 * account at the bottom. Folded to icons, every link keeps its name (read by screen readers, shown beside it on hover and
 * keyboard focus — Esc hides those until focus or the pointer moves on, WCAG 1.4.13), the current page stays marked, and the tab
 * order is the same. In the drawer the button closes it.
 */
export function SideNav({ id, items, current, mode, footer, onToggle, onClose, onNavigate }: SideNavProps) {
  const t = useT();
  const wide = mode !== 'rail';
  const [tipsHidden, setTipsHidden] = useState(false);
  return (
    <nav id={id} className="web-nav" data-mode={mode} data-tips={tipsHidden ? 'hidden' : undefined} aria-label={t('web.menu')}
      onKeyDown={(e) => { if (e.key === 'Escape' && mode === 'rail') setTipsHidden(true); }} onFocus={() => setTipsHidden(false)}
      onPointerOver={(e) => { if (tipsHidden && !(e.target as Element).closest('.tip-host')?.contains(document.activeElement)) setTipsHidden(false); }}>
      <div className="nav-top">
        <span className="logo"><Logo size={28} /><span className="nav-label">{t('appName')}</span></span>
        {mode === 'drawer' ? (
          <IconButton icon="close" label={t('web.nav.close')} onClick={onClose} />
        ) : (
          <IconButton icon="sidebar" label={t(wide ? 'web.nav.collapse' : 'web.nav.expand')} aria-controls={id} aria-expanded={wide} onClick={onToggle} />
        )}
      </div>
      <ul className="nav-list">
        {items.map((item) => (
          <li key={item.path} className="tip-host">
            <Link to={item.path} aria-current={item.path === current ? 'page' : undefined} onClick={onNavigate && ((e) => onNavigate(e, item.path))}>
              <Icon name={item.icon} size={22} />
              <span className="nav-label">{t(item.label)}</span>
            </Link>
            {mode === 'rail' ? <span className="nav-tip" aria-hidden="true">{t(item.label)}</span> : null}
          </li>
        ))}
      </ul>
      {footer ? <div className="me">{footer}</div> : null}
    </nav>
  );
}
