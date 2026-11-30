import { useEffect, useState } from 'react';
import type { ApiClient } from '../api';
import { Badge } from '../components/Badge';
import { Button } from '../components/Button';
import { Dialog } from '../components/Dialog';
import { Icon } from '../components/Icon';
import { useI18n } from '../i18n/I18nProvider';
import { useToast } from '../layout/Toaster';
import { useOnline } from '../platform/online';
import { useLoad } from '../schedules/data';
import type { CommandOutcome, RingCommand } from './commands';
import type { RingingRound } from './ledger';
import type { AudioPort } from './sound';
import { useSoundState } from './sound';

type Answer<K extends 'alarmDevices' | 'groups'> = Extract<Awaited<ReturnType<ApiClient[K]>>, { ok: true }>['value'];
/** Nothing to ask the server (no alarm or no group). */
const NOTHING = { ok: true as const, value: null, status: 200, replayed: false };

/** The server counts at most this many snoozes per occurrence (“내 기기 모두”, PRD snooze rule). */
const SERVER_SNOOZES = 3;

/** Whether the alarm is applied on an Android device of mine (then “휴대폰은 따로 울려요”, else the hedged wording). */
export function usePhoneApplied(api: ApiClient, alarmId: string | null): boolean {
  const devices = useLoad<Answer<'alarmDevices'> | null>(async () => (alarmId ? api.alarmDevices(alarmId) : NOTHING), [api, alarmId]);
  return devices.status === 'ok' && devices.value !== null
    && devices.value.devices.some((d) => d.platform === 'ANDROID' && d.alarmEnabled && d.applyState === 'APPLIED');
}

/** What a command's answer says when it did not happen (`gone`: the round changed — the screen already shows that). */
export function outcomeProblem(outcome: CommandOutcome, t: ReturnType<typeof useI18n>['t']): string | null {
  if (outcome.ok || outcome.reason === 'gone') return null;
  if (outcome.reason === 'offline') return t('wr.needOnline');
  if (outcome.reason === 'noLeader') return t('web.ring.noLeader');
  return t('web.ring.actFailed', { code: outcome.code ?? 'NO_ANSWER' });
}

/**
 * The web ring screen (design webring.js ringDialog, W9): an `alertdialog` only its buttons end (no Esc, no scrim); the first
 * focus is the title, so Enter dismisses only from a focused button. Big “스누즈 · 이 브라우저만” (this browser's own count,
 * apart from the server's) and “해제 · 이 브라우저만”; “내 기기 모두” as smaller buttons (SELF on the server, online only); no
 * group command on the web. Says whether the phone rings separately, when it stops by itself, and — with sound on — whether the
 * page's sound is locked. Every tab of the browser shows it; the leader tab carries out the presses.
 */
export function RingScreen({ api, rounds, audio, soundOutput, run }: {
  api: ApiClient;
  rounds: RingingRound[];
  audio: AudioPort;
  /** Sound is played (W9 flag); otherwise the page's sound state is not this screen's concern. */
  soundOutput: boolean;
  run(command: RingCommand): Promise<CommandOutcome>;
}) {
  const { t } = useI18n();
  const toast = useToast();
  const online = useOnline();
  const sound = useSoundState(audio);
  const [busy, setBusy] = useState(false);
  const main = rounds[0];
  const others = rounds.slice(1);
  const phone = usePhoneApplied(api, main?.alarmId ?? null);
  const now = useMinuteClock();
  const name = (r: RingingRound) => r.item.title.trim() || t('ring.generic');
  const groupId = main?.item.groupId ?? null;
  const groups = useLoad<Answer<'groups'> | null>(async () => (groupId ? api.groups() : NOTHING), [api, groupId]);
  const group = groups.status === 'ok' ? groups.value?.groups.find((g) => g.groupId === groupId)?.name ?? null : null;
  const minutesLeft = main ? Math.max(1, Math.ceil((main.endsAt - now) / 60_000)) : 0;
  const serverSnoozesLeft = main ? SERVER_SNOOZES - main.item.snoozeCount : 0;

  const press = async (commands: RingCommand[], done: string) => {
    setBusy(true);
    try {
      for (const command of commands) {
        const outcome = await run(command);
        const problem = outcomeProblem(outcome, t);
        if (problem) { toast.show(problem); return; }
        if (!outcome.ok) return; // gone: the screen follows the ledger
      }
      toast.show(done);
    } finally {
      setBusy(false);
    }
  };
  const all = (type: 'DISMISS' | 'SNOOZE') => {
    if (!online) { toast.show(t('wr.needOnline')); return; }
    void press([{ kind: 'all', type, occurrenceId: main.occurrenceId, cycle: main.cycle }],
      type === 'SNOOZE' ? t('wr.snoozedAll', { min: main.item.snoozeMinutes }) : t('wr.dismissedAllDevices'));
  };

  if (!main) return null;
  const dismissedHere = t(phone ? 'wr.dismissedHere' : 'wr.dismissedHereMaybe');
  return (
    <Dialog open role="alertdialog" dismissible={false} initialFocus="title" className="wring"
      title={<><span className="wr-time thin num">{main.item.localLabel}</span><span className="wr-name">{name(main)}</span></>}
      // What happens next, read with the title: this browser only, so whether the phone rings on (design/web-v2 문제 9).
      description={<span className="wr-note"><Icon name="phone" size={16} />{t(phone ? 'wr.phoneStill' : 'wr.phoneMaybe')}</span>}>
      <div className="wr-top">
        {main.lateMinutes > 0 ? <p className="wr-late"><Icon name="clock" size={18} />{t('wr.late', { n: main.lateMinutes })}</p> : null}
        {main.resumed ? <p className="wr-late"><Icon name="sync" size={18} />{t('wr.resumed')}</p> : null}
        {main.cycle > 0 ? <p className="wr-late"><Icon name="snooze" size={18} />{t('wr.again', { n: main.cycle })}</p> : null}
        <div className="badges">
          <Badge tone="warn">{t('ring.ringing')}</Badge>
          {main.item.groupId ? (group ? <Badge tone="group">{t('badge.groupOf', { name: group })}</Badge> : null) : <Badge>{t('badge.personal')}</Badge>}
          <Badge tone="off">{t('wr.assist')}</Badge>
        </div>
      </div>
      {soundOutput && sound === 'locked' ? (
        <button type="button" className="wr-sound" onClick={() => { void audio.unlock(); }}>
          <Icon name="volume" size={18} /><span><b>{t('wr.soundLockedB')}</b>{t('wr.soundLocked')}</span>
        </button>
      ) : null}
      {others.length ? (
        <div className="wr-others">
          <div className="small muted">{t('ring.alsoRinging', { n: others.length })}</div>
          {others.map((o) => <div key={o.occurrenceId} className="ro-row"><span className="thin num">{o.item.localLabel}</span><span>{name(o)}</span></div>)}
        </div>
      ) : null}
      <div className="wr-acts">
        <button type="button" className="rbtn rbtn-snooze" disabled={busy || main.snoozesLeft <= 0}
          aria-label={main.snoozesLeft > 0 ? t('wr.snoozeA11y', { min: main.item.snoozeMinutes, n: main.snoozesLeft }) : t('ring.snoozeSpent')}
          onClick={() => { void press([{ kind: 'snoozeHere', occurrenceId: main.occurrenceId, cycle: main.cycle }], t('wr.snoozedHere', { min: main.item.snoozeMinutes })); }}>
          <span className="l1">{main.snoozesLeft > 0 ? t('ring.snooze', { min: main.item.snoozeMinutes }) : t('ring.snoozeSpentShort')}</span>
          <span className="l2">{t('wr.scopeHere')} · {t('wr.leftHere', { n: main.snoozesLeft })}</span>
        </button>
        <button type="button" className="rbtn rbtn-dismiss" disabled={busy} aria-label={`${t('ring.dismiss')}, ${t('wr.scopeHere')}`}
          onClick={() => { void press([{ kind: 'dismissHere', occurrenceId: main.occurrenceId, cycle: main.cycle }], dismissedHere); }}>
          <span className="l1">{t('ring.dismiss')}</span>
          <span className="l2">{t('wr.scopeHere')}</span>
        </button>
      </div>
      {others.length ? (
        <div className="wr-more">
          <Button size="sm" disabled={busy} onClick={() => {
            void press(rounds.map((r) => ({ kind: 'dismissHere' as const, occurrenceId: r.occurrenceId, cycle: r.cycle })), t('wr.dismissedAll', { n: rounds.length }));
          }}>{t('wr.dismissAllHere', { n: rounds.length })}</Button>
        </div>
      ) : null}
      {/* The other scope on its own: all my devices (the phone too), online only, with the server's snooze count. */}
      <div className="wr-all" role="group" aria-labelledby="wr-all-h">
        <p id="wr-all-h" className="small"><b>{t('web.wr.allH')}</b> · {t('web.wr.allSnoozes', { n: Math.max(0, serverSnoozesLeft) })}</p>
        <div className="wr-more">
          <Button size="sm" disabled={busy || serverSnoozesLeft <= 0} onClick={() => all('SNOOZE')}>{t('wr.snoozeAll', { min: main.item.snoozeMinutes })}</Button>
          <Button size="sm" disabled={busy} onClick={() => all('DISMISS')}>{t('wr.dismissAll')}</Button>
        </div>
      </div>
      {/* The buttons say their scope; how the two differ (whose snooze count, the phone) is folded (design/web-v2 울림 범위). */}
      <p className="muted small">{online ? null : <>{t('wr.allOffline')} </>}{t('wr.autoStopIn', { n: minutesLeft })}</p>
      {online ? <details className="more-inline"><summary>{t('web.wr.scopes')}</summary><p className="muted small">{t('wr.allNote')}</p></details> : null}
    </Dialog>
  );
}

/** Now, again every 30 s (the “N분 뒤 저절로 멈춰요” line). */
function useMinuteClock(): number {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const id = setInterval(() => setNow(Date.now()), 30_000);
    return () => clearInterval(id);
  }, []);
  return now;
}
