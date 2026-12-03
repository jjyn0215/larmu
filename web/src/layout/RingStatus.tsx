import { Button } from '../components/Button';
import { Icon } from '../components/Icon';
import { useT } from '../i18n/I18nProvider';
import { Band } from './Bands';
import type { BannerState } from './shellStatus';

/**
 * This browser's ringing at the top of <main> (PRD 개정 7 4절 Web 행, PRD 11 웹 보조 울림 과신; web polish 2026-12-03: off is
 * not shown). On: one quiet line that it is a backup alarm that rings only while the tab, the browser and the PC are awake —
 * a status, not a band, so it stays above the bands whatever they are. Notifications blocked: a required band (layout/Bands
 * BANDS: the banner's blocked state, PRD 4 Web) with the way to fix it, always open.
 * Off (the default), and phone and tablet browsers (which never ring): nothing here — the devices page says it and turns it on.
 */
export function RingStatus({ state, onFix }: { state: BannerState; onFix(): void }) {
  const t = useT();
  if (state === 'on') {
    return (
      <p className="ring-line" role="note" aria-label={t('web.top.ringLabel')} data-state="on"><Icon name="bell" size={18} /><span>{t('web.top.on')}</span></p>
    );
  }
  if (state === 'denied') {
    return (
      <Band kind="ringDenied">
        <div className="note glass wband warn" role="note" aria-label={t('web.top.ringLabel')} data-state="denied">
          <Icon name="alert" size={20} />
          <div className="grow"><b>{t('web.top.denied')}</b></div>
          <Button size="sm" onClick={onFix}>{t('wr.howFix')}</Button>
        </div>
      </Band>
    );
  }
  return null;
}
