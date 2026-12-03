import { useMemo, useState, type ReactNode } from 'react';
import type { Device } from '../api';
import { Button } from '../components/Button';
import { Dialog } from '../components/Dialog';
import { Icon } from '../components/Icon';
import { deviceName } from '../devices/deviceName';
import { useI18n } from '../i18n/I18nProvider';
import type { StringKey } from '../i18n/strings';
import { currentNotificationPermission } from '../layout/shellStatus';
import { makeFormats } from '../schedules/format';
import { useProfile } from '../session/SessionProvider';
import { requestNotificationPermission } from './permission';
import type { RingingEnv } from './env';
import type { RingerRegistration } from './registration';

export type SetupStep = 'limits' | 'perm' | 'denied' | 'sound' | 'limit';
/** `refused`: IndexedDB not allowed here at all; `failed`: it could not be opened now (try again). */
export type StoreCheck = 'ok' | 'refused' | 'failed';
/** A refusal by the plan limit (422 `activeRingers`, and the plan's number when the device list said it). */
export type RingerRefusal = { others: Device[]; limit?: number };

/**
 * Turning on “이 브라우저에서 울리기” (design webring.js setupDialog, web-ring-setup 1~3 · web-ring-denied, W7):
 * ① what a helper alarm cannot do ② notification permission — asked inside the button's click, as browsers require; blocked →
 * how to allow it per browser and “다시 확인” ③ a 2-second test sound (this click also unlocks the page's audio) → “들렸나요?”.
 * “들렸어요” asks the ringer registration (S1-d) and only then turns ringing on with the registered row; a refusal shows
 * the limit step (design webring.js `wrl`, the plan's number from the server) with “그 브라우저 끄고 여기서 울리기” per browser
 * ringing now. [refused] opens that step directly (signed in again and the new row was refused, review M1).
 */
export function RingSetupDialog({ env, registration, start, refused, checkStorage, onDone, onClose }: {
  env: RingingEnv; registration: RingerRegistration; start: SetupStep; refused?: RingerRefusal;
  /** Whether this browser can keep the shared round ledger (IndexedDB) — without it ringing is not supported (W11 review L1). */
  checkStorage?(): Promise<StoreCheck>;
  onDone(deviceId: string, switchedFrom?: string): void; onClose(): void;
}) {
  const { t, lang } = useI18n();
  const profile = useProfile();
  const f = useMemo(() => makeFormats(t, lang, profile), [t, lang, profile]);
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

  const cancel = <Button onClick={onClose} disabled={busy}>{t('common.cancel')}</Button>;
  let label: string | null = null;
  let title: string;
  let body: ReactNode;
  let actions: ReactNode;
  let more: ReactNode = null;
  if (step === 'limits') {
    label = '1/3';
    title = t('wrs.limitsT');
    // PRD 11 (revision 7, 웹 보조 울림 과신): the first turn-on says when it does not ring, tab sleeping included, in one line;
    // how to keep the tab awake folded below (out of the dialog's description).
    body = <p>{t('wrs.limit2')}</p>;
    more = <details className="peek-more"><summary><span>{t('web.help.more')}</span><Icon name="chevDown" size={20} /></summary><p className="small">{t('wrs.sleepTip')}</p></details>;
    actions = <>{cancel}<Button variant="primary" onClick={() => go('perm')}>{t('cs.next')}</Button></>;
  } else if (step === 'perm') {
    label = '2/3';
    title = t('wrs.permT');
    body = null;
    actions = <>{cancel}<Button variant="primary" onClick={ask} disabled={busy} aria-busy={busy || undefined}>{t('wrs.ask')}</Button></>;
  } else if (step === 'denied') {
    title = t('wrs.deniedT');
    body = <ul className="rules">{(['web.wrs.fix1', 'wrs.fix2', 'wrs.fix3'] as const).map((k) => <li key={k}>{t(k)}</li>)}</ul>;
    actions = <><Button onClick={onClose}>{t('common.close')}</Button><Button variant="primary" onClick={recheck}>{t('wrs.recheck')}</Button></>;
  } else if (step === 'sound') {
    label = '3/3';
    title = t('wrs.soundT');
    body = played ? <p className="wr-heard">{t('wrs.heardQ')}</p> : null;
    actions = played
      ? <><Button onClick={() => { setPlayed(false); setNotice('web.wrs.notHeard'); }} disabled={busy}>{t('wrs.no')}</Button>
        <Button variant="primary" onClick={() => { void turnOn(); }} disabled={busy} aria-busy={busy || undefined}>{t('web.wrs.yes')}</Button></>
      : <>{cancel}<Button variant="primary" icon="volume" onClick={() => { void play(); }} disabled={busy} aria-busy={busy || undefined}>{t('wrs.play')}</Button></>;
  } else {
    // The plan's number: the device list's `webRingerLimit` (always there with S1-d's `PUT ringer`), else the browsers ringing
    // now (they fill it).
    title = t('wrl.title', { n: limit ?? Math.max(others.length, 1) });
    body = <>
      <p>{t(others.length ? 'wrl.body' : 'web.ring.limitBody')}</p>
      {others.length ? (
        <ul className="ring-others">
          {others.map((o) => (
            <li key={o.deviceId} className="lg-row">
              <span className="grow"><span className="ro-name">{deviceName(o, t)}</span><span className="small muted">{t('web.wrl.seen', { when: o.lastSeenAt ? f.ago(o.lastSeenAt) : '—' })}</span></span>
              <Button size="sm" variant="primary" disabled={busy} aria-busy={busy || undefined} aria-label={t('web.ring.switchA11y', { name: deviceName(o, t) })}
                onClick={() => { void switchHere(o); }}>{t('wrl.switch')}</Button>
            </li>
          ))}
        </ul>
      ) : null}
    </>;
    actions = <Button onClick={onClose} disabled={busy}>{t(others.length ? 'common.cancel' : 'common.close')}</Button>;
  }

  return (
    <Dialog open role="alertdialog" onClose={busy ? undefined : onClose} title={title}
      description={<>{label ? <span className="sheet-step">{label}</span> : null}{body}</>} actions={actions}>
      {more}
      {notice ? <p className="notice-line" role="status">{t(notice)}</p> : null}
    </Dialog>
  );
}
