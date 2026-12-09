import { useState } from 'react';
import type { Device } from '../api';
import { deviceName } from '../devices/deviceName';
import { useT } from '../i18n/I18nProvider';
import type { StringKey } from '../i18n/strings';
import { currentNotificationPermission } from '../layout/shellStatus';
import type { RingingEnv } from './env';
import { requestNotificationPermission } from './permission';
import type { RingerRegistration } from './registration';

export type SetupStep = 'limits' | 'perm' | 'denied' | 'sound' | 'limit';
/** `refused`: IndexedDB not allowed here at all; `failed`: it could not be opened now (try again). */
export type StoreCheck = 'ok' | 'refused' | 'failed';
/** A refusal by the plan limit (422 `activeRingers`, and the plan's number when the device list said it). */
export type RingerRefusal = { others: Device[]; limit?: number };

/**
 * The steps of turning on “이 브라우저에서 울리기” (W7, shared by the old dialog and v4): ① what a helper alarm cannot do
 * ② notification permission — asked inside the button's click, as browsers require; blocked → how to allow it and “다시 확인”
 * ③ a 2-second test sound (this click also unlocks the page's audio) → “들렸나요?”. “들렸어요” checks the storage, asks the
 * ringer registration (S1-d) and only then calls [onDone]; a refusal goes to the limit step with the browsers ringing now,
 * each of which can be switched off for this one.
 */
export function useRingSetup({ env, registration, start, refused, checkStorage, onDone }: {
  env: RingingEnv; registration: RingerRegistration; start: SetupStep; refused?: RingerRefusal;
  checkStorage?(): Promise<StoreCheck>;
  onDone(deviceId: string, switchedFrom?: string): void;
}) {
  const t = useT();
  const [step, setStep] = useState<SetupStep>(start);
  /** The browsers ringing now when the plan limit refused this one (422 `activeRingers`). */
  const [others, setOthers] = useState<Device[]>(refused?.others ?? []);
  const [limit, setLimit] = useState(refused?.limit);
  const [notice, setNotice] = useState<StringKey | null>(null);
  const [played, setPlayed] = useState(false);
  const [busy, setBusy] = useState(false);
  const go = (s: SetupStep) => { setNotice(null); setStep(s); };

  const ask = () => {
    if (currentNotificationPermission() === 'granted') { go('sound'); return; }
    // Called synchronously in the click: the browser shows its prompt only inside a user gesture.
    const answer = requestNotificationPermission();
    setBusy(true);
    void answer.then((p) => {
      setBusy(false);
      if (p === 'granted') go('sound');
      else if (p === 'denied') go('denied');
      else setNotice('web.ring.promptClosed');
    });
  };
  const recheck = () => {
    if (currentNotificationPermission() === 'granted') go('sound');
    else setNotice('web.wrs.stillDenied');
  };
  const play = async () => {
    setBusy(true);
    try {
      const ok = await env.audio.playTest();
      if (ok) { setPlayed(true); setNotice(null); } else setNotice('web.ring.soundFailed');
    } finally {
      setBusy(false);
    }
  };
  /** “안 들렸어요”: back to the play button, with what to check. */
  const notHeard = () => { setPlayed(false); setNotice('web.wrs.notHeard'); };
  const turnOn = async () => {
    setBusy(true);
    try {
      const storage = checkStorage ? await checkStorage() : 'ok';
      if (storage !== 'ok') { setNotice(storage === 'refused' ? 'web.ring.noStorage' : 'web.ring.storageFailed'); return; }
      const r = await registration.register();
      if (r.ok) onDone(r.deviceId);
      else if (r.reason === 'limit') { setOthers(r.activeRingers); setLimit(r.limit); go('limit'); }
      else setNotice('web.ring.registerFailed');
    } finally {
      setBusy(false);
    }
  };
  /** S1-d: turn the other browser off (PUT ringer false), then register this one again. */
  const switchHere = async (other: Device) => {
    setBusy(true);
    try {
      const off = await registration.turnOff(other.deviceId);
      if (!off.ok) { setNotice('web.ring.registerFailed'); return; }
      const r = await registration.register();
      if (r.ok) onDone(r.deviceId, deviceName(other, t));
      else if (r.reason === 'limit') { setOthers(r.activeRingers); setLimit(r.limit); }
      else setNotice('web.ring.registerFailed');
    } finally {
      setBusy(false);
    }
  };
  return { step, go, others, limit, notice, played, busy, ask, recheck, play, notHeard, turnOn, switchHere };
}
