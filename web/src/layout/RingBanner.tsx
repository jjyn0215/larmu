import { forwardRef } from 'react';
import { Button } from '../components/Button';
import { Icon, type IconName } from '../components/Icon';
import { useT } from '../i18n/I18nProvider';
import type { StringKey } from '../i18n/strings';
import type { BannerState } from './shellStatus';

interface BannerCopy {
  icon: IconName;
  /** Bold lead sentence. */
  lead: StringKey;
  body: StringKey;
  action?: StringKey;
}

/**
 * Fixed banner copy (PRD 개정 7 4절 Web 행, web-ringing-plan W12, design webring.js W.banner): a browser rings only as a
 * backup while its tab is open. Off, blocked notifications, signed out and phone browsers each say what applies (tablets
 * say “tablet”, W6).
 */
export const BANNER_COPY: Record<BannerState, BannerCopy> = {
  on: { icon: 'bell', lead: 'web.bannerB', body: 'web.banner' },
  off: { icon: 'bellOff', lead: 'web.bannerOffB', body: 'web.bannerOff', action: 'web.ringTurnOn' },
  denied: { icon: 'alert', lead: 'web.bannerDeniedB', body: 'web.bannerDenied', action: 'wr.howFix' },
  signedOut: { icon: 'bell', lead: 'web.bannerB', body: 'web.bannerOut' },
  mobile: { icon: 'bellOff', lead: 'web.bannerMobileB', body: 'web.bannerMobile' },
  tablet: { icon: 'bellOff', lead: 'web.bannerTabletB', body: 'web.bannerMobile' },
};

/** `onAction` opens where the setting lives (devices page, W7); the button is only there for off/denied. */
export const RingBanner = forwardRef<HTMLDivElement, { state: BannerState; onAction?(state: BannerState): void }>(function RingBanner({ state, onAction }, ref) {
  const t = useT();
  const copy = BANNER_COPY[state];
  return (
    <div ref={ref} className="web-banner" role="note" data-state={state}>
      <Icon name={copy.icon} size={22} className={state === 'denied' ? 'warn-ink' : undefined} />
      <p className="grow">
        <b>{t(copy.lead)}</b>
        <span>{t(copy.body)}</span>
      </p>
      {copy.action && onAction ? <Button size="sm" onClick={() => onAction(state)}>{t(copy.action)}</Button> : null}
    </div>
  );
});
