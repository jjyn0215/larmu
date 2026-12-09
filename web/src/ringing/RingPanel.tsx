import type { ApiClient } from '../api';
import { Button } from '../components/Button';
import { Icon } from '../components/Icon';
import { Switch } from '../components/Switch';
import { useT } from '../i18n/I18nProvider';
import { StatusIcon } from '../schedules/StatusLine';
import { RingSetupDialog } from './RingSetupDialog';
import { useRingPanel } from './useRingPanel';

/**
 * “이 브라우저에서 울리기” on the devices page (design webring.js ringPanel, W7): off by default and kept in this browser only.
 * The switch opens the onboarding; off is immediate (and tells the ringer registration). On: permission, this page's sound and
 * how many alarms ring here (participating, not turned off per alarm). Blocked notifications: how to allow them. Phone and
 * tablet browsers get no setting (W-D9); a browser without the needed APIs says so. The conditions are shown where they
 * decide something — the onboarding's first step, before turning it on — and kept in the help; here one line and “ⓘ”
 * (design/web-v2 문구를 줄이는 위치).
 */
export function RingPanel({ api, userId, ringers, onRegistrationChanged }: {
  api: ApiClient; userId: string;
  /** Browsers ringing for this account now and the plan's number (GET /devices `activeWebRingers`/`webRingerLimit`), when known. */
  ringers?: { n: number; max: number };
  /** The server registration changed (on, off, switched): the page reloads what it shows from the server. */
  onRegistrationChanged?(): void;
}) {
  const t = useT();
  const { env, registration, none, on, denied, sound, count, unsent, setup, setSetup, toggle, turnOff, checkStorage, done } = useRingPanel(api, userId, onRegistrationChanged);
  if (none) {
    return (
      <section className="wring-panel" aria-labelledby="wrp-h">
        <h3 id="wrp-h">{t('wrp.title')}</h3>
        <p className="muted small">{t(none === 'insecure' ? 'web.ring.insecureShort' : none === 'mobile' ? 'web.ring.mobileShort' : 'web.ring.unsupportedShort')}</p>
      </section>
    );
  }
  return (
    <section className="wring-panel" aria-labelledby="wrp-h">
      <div className="opt">
        <div className="grow">
          <h3 id="wrp-h">{t('wrp.title')}</h3>
          <p className="muted small wrp-sub">{t('web.ring.subShort')}</p>
        </div>
        <Switch checked={on && !denied} labelledBy="wrp-h"
          onChange={toggle} />
      </div>
      {unsent ? (
        <div className="note callout" role="alert">
          <Icon name="wifiOff" size={20} />
          <span>{t('web.ring.offFailed')}</span>
          <Button size="sm" onClick={() => { void turnOff(); }}>{t('exp.retry')}</Button>
        </div>
      ) : null}
      {denied ? (
        <div className="note callout" role="status">
          <Icon name="alert" size={20} />
          <span><b>{t('wrs.deniedB').trim()}</b></span>
          <Button size="sm" onClick={() => setSetup('denied')}>{t('wr.howFix')}</Button>
        </div>
      ) : on ? (
        <>
          <div className="wrp-state">
            <div className="lg-row"><StatusIcon kind="applied" /><b>{t('wrp.permOk')}</b></div>
            <div className="lg-row"><StatusIcon kind={sound === 'ok' ? 'applied' : 'saved'} /><b>{t(sound === 'ok' ? 'wrp.soundOk' : 'web.wrp.soundLocked')}</b></div>
            <div className="lg-row"><Icon name="alarm" size={18} /><b>{count === null ? t('web.loading') : t('wrp.count', { n: count })}</b>
</div>
            {ringers ? <div className="lg-row"><Icon name="globe" size={18} /><span>{t('wrl.count', { n: ringers.n, max: ringers.max })}</span></div> : null}
          </div>
          {/* How to keep the tab awake is in the help (the onboarding shows it once). */}
        </>
      ) : null}
      {setup ? (
        <RingSetupDialog env={env} registration={registration} start={setup} onClose={() => setSetup(null)} checkStorage={checkStorage} onDone={done} />
      ) : null}
    </section>
  );
}
