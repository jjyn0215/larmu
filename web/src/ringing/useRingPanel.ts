import { useEffect, useMemo, useState } from 'react';
import type { ApiClient } from '../api';
import { useT } from '../i18n/I18nProvider';
import { useToast } from '../layout/Toaster';
import { useMobileKind } from '../platform/media';
import { useSearchParam } from '../router/router';
import { loadAlarms, useLoad } from '../schedules/data';
import { ringOffSet } from '../schedules/ringPrefs';
import { armed } from '../schedules/ScheduleTable';
import { useRingingEnv } from './env';
import { useNotificationPermission } from './permission';
import type { SetupStep, StoreCheck } from './useRingSetup';
import { useRingOn } from './settings';
import { useSoundState } from './sound';
import { openRoundStoreOnce } from './storageOpen';

/** Why this browser has no ringing setting: a phone or tablet (W-D9), plain HTTP (I4), or missing APIs. */
export type NoRinging = 'mobile' | 'insecure' | 'unsupported';

/**
 * “이 브라우저에서 울리기” (W7, shared by the old devices page's panel and v4): off by default and kept in this browser only.
 * The switch opens the onboarding at its first step (blocked notifications: how to allow them); off is immediate and tells
 * the ringer registration, and without an answer says so (`unsent`) with a retry. On: permission, this page's sound and how
 * many alarms ring here (participating, not turned off per alarm). `?ring=setup|fix` opens the setup once. Phone and tablet
 * browsers and browsers without the needed APIs get no setting (`none`).
 */
export function useRingPanel(api: ApiClient, userId: string, onRegistrationChanged?: () => void) {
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

  // Plain HTTP (the Tailscale deployment until HTTPS, I4): no Web Locks, notifications always denied — not the browser's age.
  const none: NoRinging | null = mobile ? 'mobile'
    : !env.supported() ? (typeof window !== 'undefined' && window.isSecureContext === false ? 'insecure' : 'unsupported')
    : null;
  const denied = on && permission === 'denied';
  /** Stops ringing here at once; then tells the server and waits — without an answer it says so and offers a retry. */
  const turnOff = async () => {
    setOn(null);
    const r = await registration.unregister();
    setUnsent(!r.ok);
    if (r.ok) { toast.show(t('wrp.offToast')); onRegistrationChanged?.(); }
  };
  /** The switch: on opens the onboarding (blocked: how to allow), off turns off at once. */
  const toggle = (v: boolean) => {
    if (v) { setUnsent(false); setSetup(permission === 'denied' ? 'denied' : 'limits'); } else void turnOff();
  };
  const checkStorage = async (): Promise<StoreCheck> => {
    const opening = await openRoundStoreOnce(env.openStore, userId);
    if (opening.ok) { opening.store.close(); return 'ok'; }
    return opening.refused ? 'refused' : 'failed';
  };
  /** The onboarding registered this browser (after switching another one off: [from], its name). */
  const done = (deviceId: string, from?: string) => {
    setSetup(null);
    setOn(deviceId);
    toast.show(from ? t('wrl.switched', { name: from }) : t('web.wrs.onToast'));
    onRegistrationChanged?.();
  };
  return { env, registration, none, on, denied, permission, sound, count, unsent, setup, setSetup, toggle, turnOff, checkStorage, done };
}
