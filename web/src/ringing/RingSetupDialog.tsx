import { useState, type ReactNode } from 'react';
import { Button } from '../components/Button';
import { Dialog } from '../components/Dialog';
import { useT } from '../i18n/I18nProvider';
import type { StringKey } from '../i18n/strings';
import { currentNotificationPermission } from '../layout/shellStatus';
import { requestNotificationPermission } from './permission';
import type { RingingEnv } from './env';

export type SetupStep = 'limits' | 'perm' | 'denied' | 'sound' | 'limit';

/**
 * Turning on “이 브라우저에서 울리기” (design webring.js setupDialog, web-ring-setup 1~3 · web-ring-denied, W7):
 * ① what a helper alarm cannot do ② notification permission — asked inside the button's click, as browsers require; blocked →
 * how to allow it per browser and “다시 확인” ③ a 2-second test sound (this click also unlocks the page's audio) → “들렸나요?”.
 * “들렸어요 · 켜기” asks the ringer registration (S1-d plan limit; always allowed for now) and only then turns ringing on; a
 * refusal shows the “limit reached” step (no number in it: the limit depends on the plan).
 */
export function RingSetupDialog({ env, start, onDone, onClose }: {
  env: RingingEnv; start: SetupStep; onDone(): void; onClose(): void;
}) {
  const t = useT();
  const [step, setStep] = useState<SetupStep>(start);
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
    else setNotice('wrs.stillDenied');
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
      const r = await env.registration.register();
      if (r.ok) onDone();
      else if (r.reason === 'limit') go('limit');
      else setNotice('web.ring.registerFailed');
    } finally {
      setBusy(false);
    }
  };

  const cancel = <Button onClick={onClose} disabled={busy}>{t('common.cancel')}</Button>;
  let label: string | null = null;
  let title: StringKey;
  let body: ReactNode;
  let actions: ReactNode;
  if (step === 'limits') {
    label = '1/3';
    title = 'wrs.limitsT';
    body = <><ul className="rules">{(['wrs.limit1', 'wrs.limit2', 'wrs.limit3', 'wrs.limit4'] as const).map((k) => <li key={k}>{t(k)}</li>)}</ul>
      <p className="muted small mt">{t('wrs.sleepTip')}</p></>;
    actions = <>{cancel}<Button variant="primary" onClick={() => go('perm')}>{t('cs.next')}</Button></>;
  } else if (step === 'perm') {
    label = '2/3';
    title = 'wrs.permT';
    body = <><p>{t('wrs.perm')}</p><p className="muted small">{t('wrs.permNote')}</p></>;
    actions = <>{cancel}<Button variant="primary" onClick={ask} disabled={busy} aria-busy={busy || undefined}>{t('wrs.ask')}</Button></>;
  } else if (step === 'denied') {
    title = 'wrs.deniedT';
    body = <><p>{t('wrs.denied')}</p><ul className="rules">{(['wrs.fix1', 'wrs.fix2', 'wrs.fix3'] as const).map((k) => <li key={k}>{t(k)}</li>)}</ul></>;
    actions = <><Button onClick={onClose}>{t('common.close')}</Button><Button variant="primary" onClick={recheck}>{t('wrs.recheck')}</Button></>;
  } else if (step === 'sound') {
    label = '3/3';
    title = 'wrs.soundT';
    body = <><p>{t('wrs.sound')}</p>{played ? <p className="wr-heard">{t('wrs.heardQ')}</p> : null}</>;
    actions = played
      ? <><Button onClick={() => { setPlayed(false); setNotice('wrs.notHeard'); }} disabled={busy}>{t('wrs.no')}</Button>
        <Button variant="primary" onClick={() => { void turnOn(); }} disabled={busy} aria-busy={busy || undefined}>{t('wrs.yes')}</Button></>
      : <>{cancel}<Button variant="primary" icon="volume" onClick={() => { void play(); }} disabled={busy} aria-busy={busy || undefined}>{t('wrs.play')}</Button></>;
  } else {
    title = 'web.ring.limitT';
    body = <p>{t('web.ring.limitBody')}</p>;
    actions = <Button variant="primary" onClick={onClose}>{t('common.close')}</Button>;
  }

  return (
    <Dialog open role="alertdialog" onClose={busy ? undefined : onClose} title={t(title)}
      description={<>{label ? <span className="sheet-step">{label}</span> : null}{body}</>} actions={actions}>
      {notice ? <p className="notice-line" role="status">{t(notice)}</p> : null}
    </Dialog>
  );
}
