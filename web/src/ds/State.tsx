import type { CSSProperties, ReactNode } from 'react';
import { useT } from '../i18n/I18nProvider';
import { Button } from './Button';
import { Icon, type IconName } from './Icon';

/**
 * Loading, empty and failed (web v4 plan 2.2 C7). Skeletons take the real layout's shape and shimmer (still when motion is
 * reduced). A state block is one picture, one line and one action. Status is written as an icon and words in the status colour,
 * never a pill badge and never colour alone.
 */
export function Skeleton({ width, height = 16, radius }: { width: CSSProperties['width']; height?: CSSProperties['height']; radius?: 'r' | 'r-sm' | 'r-round' }) {
  return <span className="skel" aria-hidden="true" style={{ width, height, ...(radius ? { borderRadius: `var(--b2-${radius})` } : {}) }} />;
}

export function StateBlock({ kind, icon, title, body, action, onRetry }: {
  kind: 'empty' | 'error' | 'loading'; icon?: IconName; title?: ReactNode; body?: ReactNode; action?: ReactNode; onRetry?: () => void;
}) {
  const t = useT();
  if (kind === 'loading') {
    return (
      <div className="state" role="status" aria-busy="true">
        <span className="vh">{t('web.loading')}</span>
        <Skeleton width="40%" height={12} /><Skeleton width="60%" height={40} /><Skeleton width="50%" height={12} />
      </div>
    );
  }
  return (
    <div className="state" role={kind === 'error' ? 'alert' : undefined}>
      <span className={kind === 'error' ? 'st-ic danger' : 'st-ic'} aria-hidden="true"><Icon name={icon ?? (kind === 'error' ? 'alert' : 'bell')} size={24} /></span>
      {title ? <h2>{title}</h2> : null}
      {body ? <p>{body}</p> : null}
      {action ?? (kind === 'error' && onRetry ? <Button icon="sync" onClick={onRetry}>{t('exp.retry')}</Button> : null)}
    </div>
  );
}

export type StatusTone = 'ok' | 'warn' | 'danger' | 'info' | 'off';
const STATUS_ICON: Record<StatusTone, IconName> = { ok: 'check', warn: 'alert', danger: 'alert', info: 'info', off: 'off' };

export function Status({ tone, icon, children }: { tone: StatusTone; icon?: IconName; children: ReactNode }) {
  return <span className={`status ${tone}`}><Icon name={icon ?? STATUS_ICON[tone]} size={16} />{children}</span>;
}
