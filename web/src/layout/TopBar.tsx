import { forwardRef, type ReactNode } from 'react';
import { Button } from '../components/Button';
import { Icon, type IconName } from '../components/Icon';
import { useHelp } from '../help/help';
import { useT } from '../i18n/I18nProvider';
import type { StringKey } from '../i18n/strings';
import type { BannerState } from './shellStatus';

interface RingCopy {
  icon: IconName;
  /** The state's short name (design/web-v2 관리 레이아웃: ‘보조 울림 꺼짐’, ‘알림 차단’). */
  text: StringKey;
  action?: StringKey;
}

/**
 * This browser's ringing in a few words (PRD 개정 7 4절 Web 행, design/web-v2 문구를 줄이는 위치): on, it says it rings only
 * while the tab is open — always in view, as the banner did; off, blocked, signed out and phone or tablet browsers say what
 * applies. Why and how (tab sleeping, the PC asleep, the phone alarm) is in the help, one press away.
 */
export const RING_COPY: Record<BannerState, RingCopy> = {
  on: { icon: 'bell', text: 'web.top.on' },
  off: { icon: 'bellOff', text: 'web.top.off', action: 'web.ringTurnOn' },
  denied: { icon: 'alert', text: 'web.top.denied', action: 'wr.howFix' },
  signedOut: { icon: 'bell', text: 'web.top.signedOut' },
  mobile: { icon: 'bellOff', text: 'web.top.mobile' },
  tablet: { icon: 'bellOff', text: 'web.top.tablet' },
};

/**
 * The top bar of every page (design/web-v2 관리 레이아웃 상단 바): [lead] (up to 1023px: the menu button and the name), this
 * browser's ringing with the way to its setting (off, blocked: `onAction` opens the devices page, W7), and “도움말”.
 */
export const TopBar = forwardRef<HTMLElement, { state: BannerState; onAction?(state: BannerState): void; lead?: ReactNode }>(
  function TopBar({ state, onAction, lead }, ref) {
    const t = useT();
    const help = useHelp();
    const copy = RING_COPY[state];
    return (
      <header ref={ref} className="web-top">
        {lead}
        <div className="top-ring" role="note" aria-label={t('web.top.ringLabel')} data-state={state}>
          <Icon name={copy.icon} size={20} className={state === 'denied' ? 'warn-ink' : undefined} />
          <span className="top-ring-t">{t(copy.text)}</span>
          {copy.action && onAction ? <Button size="sm" onClick={() => onAction(state)}>{t(copy.action)}</Button> : null}
        </div>
        {/* Focus comes back to it on close even where a click does not focus a button (Safari). */}
        {help ? <Button size="sm" icon="info" className="top-help" onClick={(e) => { const b = e.currentTarget; help.open(null, () => b); }}>{t('web.help.title')}</Button> : null}
      </header>
    );
  },
);
