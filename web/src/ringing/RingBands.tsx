import { useId, useMemo, useState } from 'react';
import type { ApiClient } from '../api';
import { Button } from '../components/Button';
import { Icon } from '../components/Icon';
import { useI18n } from '../i18n/I18nProvider';
import { Band } from '../layout/Bands';
import { useToast } from '../layout/Toaster';
import { makeFormats } from '../schedules/format';
import { useProfile } from '../session/SessionProvider';
import type { CommandOutcome, RingCommand } from './commands';
import type { MissedRound, RingView, SnoozedRound } from './ledger';
import { outcomeProblem, usePhoneApplied } from './RingScreen';
import type { AudioPort } from './sound';
import { useSoundState } from './sound';


/**
 * Bands above the page while ringing here is on (design webring.js bands, W9): the page's sound is locked (one click unlocks
 * it — needed after every reload; until then only the notification), and each round waiting after a snooze — “{name} ·
 * {time}에 다시 울려요” with who snoozed it and “스누즈 끝내기” (ends it in this browser only); W10: the alarms this browser
 * missed (the tab slept, the PC was off — no cause asserted) in one band until they expire or “닫기” (design/web-v2 문제 9).
 * Each is a Band (layout/Bands BANDS): the missed alarms are required (PRD 11: 놓친 알람 즉시 표시) and always open; the sound
 * and the snoozes are among the bands of which only the first shows, the rest behind “{n}개 더 보기”.
 */
export function RingBands({ api, view, audio, soundOutput, run }: {
  api: ApiClient; view: RingView; audio: AudioPort; soundOutput: boolean; run(command: RingCommand): Promise<CommandOutcome>;
}) {
  const { t } = useI18n();
  const sound = useSoundState(audio);
  return (
    <>
      {soundOutput && sound === 'locked' && !view.ringing.length ? (
        <Band kind="soundLocked">
          <div className="note glass wband" role="status">
            <Icon name="volume" size={20} />
            <div className="grow"><b>{t('wr.soundLockedB').trim()}</b></div>
            <Button size="sm" onClick={() => { void audio.unlock(); }}>{t('wr.soundOn')}</Button>
          </div>
        </Band>
      ) : null}
      {view.snoozed.map((s) => <SnoozedBand key={`${s.occurrenceId}#${s.cycle}`} api={api} round={s} run={run} />)}
      {view.missed.length ? <MissedBand rounds={view.missed} run={run} /> : null}
    </>
  );
}

function SnoozedBand({ api, round, run }: { api: ApiClient; round: SnoozedRound; run(command: RingCommand): Promise<CommandOutcome> }) {
  const { t, lang } = useI18n();
  const toast = useToast();
  const profile = useProfile();
  const f = useMemo(() => makeFormats(t, lang, profile), [t, lang, profile]);
  const phone = usePhoneApplied(api, round.alarmId);
  const [busy, setBusy] = useState(false);
  const name = round.item.title.trim() || t('ring.generic');
  const end = async () => {
    setBusy(true);
    try {
      const outcome = await run({ kind: 'dismissHere', occurrenceId: round.occurrenceId, cycle: round.cycle });
      const problem = outcomeProblem(outcome, t);
      if (problem) toast.show(problem);
      else if (outcome.ok) toast.show(t(phone ? 'web.wr.dismissedHere' : 'web.wr.dismissedHereMaybe'));
    } finally {
      setBusy(false);
    }
  };
  return (
    <Band kind="snoozed">
      <div className="note glass wband" role="status">
        <Icon name="snooze" size={20} />
        <div className="grow"><b>{name}</b><div className="small">{t('web.wr.snzAt', { time: f.instantTime(new Date(round.until).toISOString()) })}</div></div>
        <Button size="sm" disabled={busy} onClick={() => { void end(); }}>{t('wr.endSnooze')}</Button>
      </div>
    </Band>
  );
}

/**
 * “이 브라우저에서 놓친 알람 {n}개” with “보기” (which ones, when, and why it may have happened) and “닫기” (acknowledges them
 * all): one line however many were missed, instead of a sentence each across the top of the page.
 */
function MissedBand({ rounds, run }: { rounds: readonly MissedRound[]; run(command: RingCommand): Promise<CommandOutcome> }) {
  const { t } = useI18n();
  const toast = useToast();
  const [shown, setShown] = useState(false);
  const [busy, setBusy] = useState(false);
  const listId = useId();
  /** One at a time (a follower tab waits for the ringing tab's answer); the first that fails is told and the rest wait. */
  const close = async () => {
    setBusy(true);
    try {
      for (const round of rounds) {
        const outcome = await run({ kind: 'ackMissed', occurrenceId: round.occurrenceId, cycle: 0 });
        const problem = outcomeProblem(outcome, t);
        if (problem) { toast.show(problem); return; }
      }
    } finally {
      setBusy(false);
    }
  };
  return (
    <Band kind="missed">
    <div className="note glass wband warn missed-band" role="status">
      <Icon name="alert" size={20} />
      <div className="grow">
        <b>{t('web.missed.title', { n: rounds.length })}</b>
        <div id={listId} className="missed-list" hidden={!shown}>
          <ul>
            {rounds.map((r) => (
              <li key={r.occurrenceId}><span className="num">{r.item.localLabel}</span> {r.item.title.trim() || t('ring.generic')}</li>
            ))}
          </ul>
        </div>
      </div>
      <div className="band-acts">
        <Button size="sm" variant="text" aria-expanded={shown} aria-controls={listId} onClick={() => setShown((v) => !v)}>
          {t(shown ? 'web.missed.hide' : 'web.missed.show')}
        </Button>
        <Button size="sm" disabled={busy} aria-busy={busy || undefined} onClick={() => { void close(); }}>{t('web.missed.close')}</Button>
      </div>
    </div>
    </Band>
  );
}
