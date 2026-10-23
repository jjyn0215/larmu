import { useEffect, useMemo, useRef, useState } from 'react';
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
import { RingSetupDialog, type RingerRefusal } from './RingSetupDialog';
import { ringDevice, setRingOn, useRingOn } from './settings';

/** Asking the registration again after it could not be read or written: 1 min, doubling, at most 15 min (and when back online). */
const RETRY_FIRST_MS = 60_000;
const RETRY_MAX_MS = 15 * 60_000;

/**
 * Runs the W8 scheduler while this browser rings: signed in, “이 브라우저에서 울리기” on, notifications allowed, not a phone or
 * tablet browser, the APIs there. The server registration is the truth (S1-d), checked at start and on a `/ring-plan` 403
 * RINGER_NOT_ENABLED (review M1): the server makes a new browser row at every web sign-in, so
 * - this browser's row is registered → ring (and keep that row as the one registered);
 * - the row registered here is now off → turned off elsewhere: off here too, said once;
 * - a different row (signed in again) → register it without a word; the plan limit refusing it (422) → the limit step, where
 *   closing turns ringing off here and “그 브라우저 끄고 여기서 울리기” switches.
 * Also unlocks the page's sound on the first click or key press. W9 draws the ring screen from the decisions.
 */
export function RingRuntime({ api, userId, onAccountMismatch }: { api: ApiClient; userId: string; onAccountMismatch(): void }) {
  const t = useT();
  const toast = useToast();
  // Read when used (review L1): a language change must not restart the scheduler.
  const tRef = useRef(t);
  tRef.current = t;
  const toastRef = useRef(toast);
  toastRef.current = toast;
  const env = useRingingEnv();
  const { sessionEnded } = useSession();
  const mobile = useIsMobileBrowser();
  const [on, setOn] = useRingOn(userId);
  const permission = useNotificationPermission();
  const registration = useMemo(() => env.registration(api), [env, api]);
  const [refused, setRefused] = useState<RingerRefusal | null>(null);
  const active = on && permission === 'granted' && !mobile && env.supported() && !refused;

  useEffect(() => {
    if (!active) return;
    let live = true;
    let scheduler: RingScheduler | null = null;
    let unsubscribe = () => {};
    let retry: ReturnType<typeof setTimeout> | undefined;
    let wait = RETRY_FIRST_MS;
    let checking = false;

    const run = () => {
      if (scheduler) return;
      const s = new RingScheduler({
        api, userId, startTimer: env.startTimer, openEvents: env.openEvents(apiBaseUrl), isOff: (id) => ringOffSet(userId).has(id),
        onRing: emitRing, onMissed: emitMissed, onAccountMismatch, onRingerDisabled: () => { halt(); void check(); },
        onSessionRevoked: sessionEnded, doc: document, win: window,
      });
      scheduler = s;
      unsubscribe = subscribeRingPrefs(() => s.reevaluate());
      wait = RETRY_FIRST_MS;
      s.start();
    };
    const halt = () => { unsubscribe(); unsubscribe = () => {}; scheduler?.stop(); scheduler = null; };
    const later = () => {
      clearTimeout(retry);
      retry = setTimeout(() => { void check(); }, wait);
      wait = Math.min(wait * 2, RETRY_MAX_MS);
    };
    /** The rule above; without an answer (offline, server down) it asks again later and when back online. */
    const check = async () => {
      if (checking || !live) return;
      checking = true;
      try {
        const status = await registration.status();
        if (!live) return;
        if (!status) { later(); return; }
        if (status.enabled) {
          if (ringDevice(userId) !== status.deviceId) setRingOn(userId, status.deviceId);
          run();
          return;
        }
        if (ringDevice(userId) === status.deviceId) {
          setRingOn(userId, null);
          toastRef.current.show(tRef.current('web.ring.offElsewhere'));
          return;
        }
        const r = await registration.register();
        if (!live) return;
        if (r.ok) { setRingOn(userId, r.deviceId); run(); }
        else if (r.reason === 'limit') setRefused({ others: r.activeRingers, limit: r.limit });
        else later();
      } finally {
        checking = false;
      }
    };
    const online = () => { if (!scheduler) void check(); };
    window.addEventListener('online', online);
    void check();
    return () => { live = false; clearTimeout(retry); window.removeEventListener('online', online); halt(); };
  }, [active, api, userId, env, registration, onAccountMismatch, sessionEnded]);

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

  if (!refused) return null;
  return (
    <RingSetupDialog env={env} registration={registration} start="limit" refused={refused}
      onClose={() => { setRefused(null); setOn(null); }}
      onDone={(deviceId, from) => {
        setRefused(null);
        setOn(deviceId);
        if (from) toast.show(t('wrl.switched', { name: from }));
      }} />
  );
}
