import { useMemo, useState } from 'react';
import type { ApiClient } from '../api';
import { Button } from '../components/Button';
import { Icon } from '../components/Icon';
import { useI18n } from '../i18n/I18nProvider';
import type { StringKey } from '../i18n/strings';
import { useToast } from '../layout/Toaster';
import { makeFormats } from '../schedules/format';
import { useProfile } from '../session/SessionProvider';
import type { CommandOutcome, RingCommand } from './commands';
import type { MissedRound, RingView, SnoozedRound, StopBy } from './ledger';
import { outcomeProblem, usePhoneApplied } from './RingScreen';
import type { AudioPort } from './sound';
import { useSoundState } from './sound';

const SNOOZED_BY: Record<StopBy, StringKey> = { here: 'wr.snzByHere', all: 'wr.snzByAll', phone: 'wr.snzByPhone', group: 'wr.snzByGroup' };

/**
 * Bands above the page while ringing here is on (design webring.js bands, W9): the page's sound is locked (one click unlocks
 * it — needed after every reload; until then only the notification), and each round waiting after a snooze — “{name} ·
 * {time}에 다시 울려요” with who snoozed it and “스누즈 끝내기” (ends it in this browser only); W10: each alarm this browser
 * missed (the tab slept, the PC was off — no cause asserted) until it expires or “확인”.
 */
export function RingBands({ api, view, audio, soundOutput, run }: {
  api: ApiClient; view: RingView; audio: AudioPort; soundOutput: boolean; run(command: RingCommand): Promise<CommandOutcome>;
}) {
  const { t } = useI18n();
  const sound = useSoundState(audio);
  return (
    <>
      {soundOutput && sound === 'locked' && !view.ringing.length ? (
        <div className="note glass wband" role="status">
          <Icon name="volume" size={20} />
          <div className="grow"><b>{t('wr.soundLockedB')}</b>{t('wr.soundBand')}</div>
          <Button size="sm" onClick={() => { void audio.unlock(); }}>{t('wr.soundOn')}</Button>
        </div>
      ) : null}
      {view.snoozed.map((s) => <SnoozedBand key={`${s.occurrenceId}#${s.cycle}`} api={api} round={s} run={run} />)}
      {view.missed.map((m) => <MissedBand key={m.occurrenceId} round={m} run={run} />)}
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
      else if (outcome.ok) toast.show(t(phone ? 'wr.dismissedHere' : 'wr.dismissedHereMaybe'));
    } finally {
      setBusy(false);
    }
  };
  return (
    <div className="note glass wband" role="status">
      <Icon name="snooze" size={20} />
      <div className="grow"><b>{t('wr.snzBandB', { name, time: f.instantTime(new Date(round.until).toISOString()) })}</b>{t(SNOOZED_BY[round.by])}</div>
      <Button size="sm" disabled={busy} onClick={() => { void end(); }}>{t('wr.endSnooze')}</Button>
    </div>
  );
}

function MissedBand({ round, run }: { round: MissedRound; run(command: RingCommand): Promise<CommandOutcome> }) {
  const { t } = useI18n();
  const name = round.item.title.trim() || t('ring.generic');
  return (
    <div className="note glass wband warn" role="status">
      <Icon name="alert" size={20} />
      <div className="grow"><b>{t('wr.missedB', { time: round.item.localLabel, name })}</b>{t('wr.missed')}</div>
      <Button size="sm" onClick={() => { void run({ kind: 'ackMissed', occurrenceId: round.occurrenceId, cycle: 0 }); }}>{t('common.ok')}</Button>
    </div>
  );
}
