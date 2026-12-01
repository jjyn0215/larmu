import { useEffect, useMemo, useState } from 'react';
import type { ApiClient } from '../api';
import { Button } from '../components/Button';
import { Icon } from '../components/Icon';
import { Switch } from '../components/Switch';
import { useT } from '../i18n/I18nProvider';
import { useToast } from '../layout/Toaster';
import { useMobileKind } from '../platform/media';
import { useSearchParam } from '../router/router';
import { loadAlarms, useLoad } from '../schedules/data';
import { ringOffSet } from '../schedules/ringPrefs';
import { armed } from '../schedules/ScheduleTable';
import { StatusIcon } from '../schedules/StatusLine';
import { useRingingEnv } from './env';
import { useNotificationPermission } from './permission';
import { RingSetupDialog, type SetupStep } from './RingSetupDialog';
import { useRingOn } from './settings';
import { useSoundState } from './sound';
import { openRoundStoreOnce } from './storageOpen';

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
  const toast = useToast();
  const env = useRingingEnv();
  const registration = useMemo(() => env.registration(api), [env, api]);
  /** Turning off reached this browser but not the server (it still counts toward the plan limit): offer a retry. */
  const [unsent, setUnsent] = useState(false);
  const mobile = useMobileKind();
  const [on, setOn] = useRingOn(userId);
  const permission = useNotificationPermission();
  const sound = useSoundState(env.audio);
  const [setup, setSetup] = useState<SetupStep | null>(null);
  const alarms = useLoad(() => loadAlarms(api), [api]);
  const count = useMemo(() => {
    if (alarms.status !== 'ok') return null;
    const off = ringOffSet(userId);
    return alarms.value.filter((a) => armed(a) && !off.has(a.definition.alarmId)).length;
  }, [alarms, userId]);

  // Arrived from “켜기” or “고치는 법” (`?ring=setup|fix`, web-simple): the setup opens by itself, once; the address forgets it.
  const [ringParam, setRingParam] = useSearchParam('ring');
  useEffect(() => {
    if (!ringParam) return;
    setRingParam(null, { replace: true });
    if (mobile || !env.supported()) return;
    if (ringParam === 'fix' || permission === 'denied') setSetup('denied');
    else if (!on) setSetup('limits');
  }, [ringParam]); // once per arrival

  if (mobile || !env.supported()) {
    // Plain HTTP (the Tailscale deployment until HTTPS, I4): no Web Locks, notifications always denied — not the browser's age.
    const insecure = !mobile && typeof window !== 'undefined' && window.isSecureContext === false;
    return (
      <section className="wring-panel" aria-labelledby="wrp-h">
        <h3 id="wrp-h">{t('wrp.title')}</h3>
        <p className="muted small">{t(insecure ? 'web.ring.insecureShort' : mobile ? 'web.ring.mobileShort' : 'web.ring.unsupportedShort')}</p>
      </section>
    );
  }
  const denied = on && permission === 'denied';
  /** Stops ringing here at once; then tells the server and waits — without an answer it says so and offers a retry. */
  const turnOff = async () => {
    setOn(null);
    const r = await registration.unregister();
    setUnsent(!r.ok);
    if (r.ok) { toast.show(t('wrp.offToast')); onRegistrationChanged?.(); }
  };
  return (
    <section className="wring-panel" aria-labelledby="wrp-h">
      <div className="opt">
        <div className="grow">
          <h3 id="wrp-h">{t('wrp.title')}</h3>
          <p className="muted small wrp-sub">{t('web.ring.subShort')}</p>
        </div>
        <Switch checked={on && !denied} labelledBy="wrp-h"
          onChange={(v) => { if (v) { setUnsent(false); setSetup(permission === 'denied' ? 'denied' : 'limits'); } else void turnOff(); }} />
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
            <div className="lg-row"><StatusIcon kind={sound === 'ok' ? 'applied' : 'saved'} /><b>{t(sound === 'ok' ? 'wrp.soundOk' : 'wrp.soundLocked')}</b></div>
            <div className="lg-row"><Icon name="alarm" size={18} /><b>{count === null ? t('web.loading') : t('wrp.count', { n: count })}</b>
</div>
            {ringers ? <div className="lg-row"><Icon name="globe" size={18} /><span>{t('wrl.count', { n: ringers.n, max: ringers.max })}</span></div> : null}
          </div>
          {/* How to keep the tab awake is in the help (the onboarding shows it once). */}
        </>
      ) : null}
      {setup ? (
        <RingSetupDialog env={env} registration={registration} start={setup} onClose={() => setSetup(null)}
          checkStorage={async () => {
            const opening = await openRoundStoreOnce(env.openStore, userId);
            if (opening.ok) { opening.store.close(); return 'ok'; }
            return opening.refused ? 'refused' : 'failed';
          }}
          onDone={(deviceId, from) => {
            setSetup(null);
            setOn(deviceId);
            toast.show(from ? t('wrl.switched', { name: from }) : t('wrs.onToast', { n: count ?? 0 }));
            onRegistrationChanged?.();
          }} />
      ) : null}
    </section>
  );
}
