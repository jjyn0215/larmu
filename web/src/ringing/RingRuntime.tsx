import { useEffect, useMemo } from 'react';
import type { ApiClient } from '../api';
import { apiBaseUrl } from '../app/config';
import { useT } from '../i18n/I18nProvider';
import { useToast } from '../layout/Toaster';
import { useIsMobileBrowser } from '../platform/media';
import { ringOffSet, subscribeRingPrefs } from '../schedules/ringPrefs';
import { useSession } from '../session/SessionProvider';
import { useRingingEnv } from './env';
import { useNotificationPermission } from './permission';
import { emitMissed, emitRing } from './ringBus';
import { RingScheduler } from './scheduler';
import { setRingOn, useRingOn } from './settings';

/**
 * Runs the W8 scheduler while this browser rings: signed in, “이 브라우저에서 울리기” on, notifications allowed, not a phone or
 * tablet browser, the APIs there. The server registration is the truth (S1-d): turned off elsewhere (found at start, or a
 * `/ring-plan` 403 RINGER_NOT_ENABLED later) → off here too, said once. Also unlocks the page's sound on the first click or key
 * press. Renders nothing; W9 draws the ring screen from the decisions.
 */
export function RingRuntime({ api, userId, onAccountMismatch }: { api: ApiClient; userId: string; onAccountMismatch(): void }) {
  const t = useT();
  const toast = useToast();
  const env = useRingingEnv();
  const { sessionEnded } = useSession();
  const mobile = useIsMobileBrowser();
  const [on] = useRingOn(userId);
  const permission = useNotificationPermission();
  const registration = useMemo(() => env.registration(api), [env, api]);
  const active = on && permission === 'granted' && !mobile && env.supported();

  useEffect(() => {
    if (!active) return;
    let live = true;
    const offElsewhere = () => {
      if (!live) return;
      setRingOn(userId, false);
      toast.show(t('web.ring.offElsewhere'));
    };
    const scheduler = new RingScheduler({
      api, userId, startTimer: env.startTimer, openEvents: env.openEvents(apiBaseUrl), isOff: (id) => ringOffSet(userId).has(id),
      onRing: emitRing, onMissed: emitMissed, onAccountMismatch, onRingerDisabled: offElsewhere, onSessionRevoked: sessionEnded,
      doc: document, win: window,
    });
    // The setting here says on; the server may have been told otherwise (another browser, the app) while this tab was closed.
    void registration.enabled().then((enabled) => {
      if (!live) return;
      if (enabled === false) offElsewhere();
      else scheduler.start();
    });
    const unsubscribe = subscribeRingPrefs(() => scheduler.reevaluate());
    return () => { live = false; unsubscribe(); scheduler.stop(); };
  }, [active, api, userId, env, registration, onAccountMismatch, sessionEnded, t, toast]);

  useEffect(() => {
    if (!active) return;
    const unlock = () => { if (env.audio.state() === 'locked') void env.audio.unlock(); };
    document.addEventListener('pointerdown', unlock, true);
    document.addEventListener('keydown', unlock, true);
    return () => {
      document.removeEventListener('pointerdown', unlock, true);
      document.removeEventListener('keydown', unlock, true);
    };
  }, [active, env]);

  return null;
}
