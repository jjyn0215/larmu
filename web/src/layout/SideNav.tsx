import type { ReactNode } from 'react';
import { Icon, type IconName } from '../components/Icon';
import { Logo } from '../components/Logo';
import { useT } from '../i18n/I18nProvider';
import type { StringKey } from '../i18n/strings';
import { Link } from '../router/Link';

export interface NavItem {
  path: string;
  label: StringKey;
  icon: IconName;
}

/**
 * Side navigation (web.css `.web-nav`): logo + app name, page links with aria-current="page", account at the bottom.
 * At ≤768px it becomes a wrapping row under the banner (CSS).
 */
export function SideNav({ items, current, footer }: { items: readonly NavItem[]; current: string; footer?: ReactNode }) {
  const t = useT();
  return (
    <nav className="web-nav" aria-label={t('web.menu')}>
      <div className="logo"><Logo size={28} /><span>{t('appName')}</span></div>
      <ul className="nav-list">
        {items.map((item) => (
          <li key={item.path}>
            <Link to={item.path} aria-current={item.path === current ? 'page' : undefined}>
              <Icon name={item.icon} size={22} />
              <span>{t(item.label)}</span>
            </Link>
          </li>
        ))}
      </ul>
      {footer ? <div className="me">{footer}</div> : null}
    </nav>
  );
}
