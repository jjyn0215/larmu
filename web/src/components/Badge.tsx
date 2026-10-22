import type { ReactNode } from 'react';
import { Icon, type IconName } from './Icon';

/** group · warn (draft, other zone, DST) · ok · danger (failed) · off (off, not joined) · neutral (plain label). */
export type BadgeTone = 'neutral' | 'group' | 'warn' | 'ok' | 'danger' | 'off';

/**
 * Small status pill (README 컴포넌트: 배지). Colour is never the only signal: the text says the state, the dot/icon is
 * decorative. Use `live` when the badge changes while the user looks at it (status → polite announcement).
 */
export function Badge({ tone = 'neutral', icon, live, children }: { tone?: BadgeTone; icon?: IconName; live?: boolean; children: ReactNode }) {
  return (
    <span className={`badge b-${tone}`} {...(live ? { role: 'status' } : {})}>
      {icon ? <Icon name={icon} size={14} /> : tone !== 'neutral' ? <span className="dot" aria-hidden="true" /> : null}
      <span className="badge-t">{children}</span>
    </span>
  );
}
