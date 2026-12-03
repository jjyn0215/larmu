import { useEffect, useMemo, useRef, useState } from 'react';
import type { ApiClient } from '../api';
import { Dialog } from '../components/Dialog';
import { Icon } from '../components/Icon';
import { Segmented } from '../components/Segmented';
import { useI18n } from '../i18n/I18nProvider';
import { useToast } from '../layout/Toaster';
import { isOnline } from '../platform/online';
import { useLoad } from '../schedules/data';
import { makeFormats, type Formats } from '../schedules/format';
import { useProfile } from '../session/SessionProvider';
import type { CommandOutcome, RingCommand } from './commands';
import { LOCAL_SNOOZES, snoozeFit, type RingingRound } from './ledger';
import type { AudioPort } from './sound';
import { useSoundState } from './sound';

type Answer<K extends 'alarmDevices' | 'groups'> = Extract<Awaited<ReturnType<ApiClient[K]>>, { ok: true }>['value'];
/** Nothing to ask the server (no alarm or no group). */
const NOTHING = { ok: true as const, value: null, status: 200, replayed: false };

/** The server counts at most this many snoozes per occurrence (“내 기기 모두”, PRD snooze rule). */
const SERVER_SNOOZES = 3;

/** The lengths −/+ step through and what fits (ledger.ts: the leader checks the same rule again when it carries a snooze out). */
export { SNOOZE_STEPS, snoozeFit } from './ledger';

/** Whether the alarm is applied on an Android device of mine (then “휴대폰은 따로 울려요”, else the hedged wording). */
export function usePhoneApplied(api: ApiClient, alarmId: string | null): boolean {
  const devices = useLoad<Answer<'alarmDevices'> | null>(async () => (alarmId ? api.alarmDevices(alarmId) : NOTHING), [api, alarmId]);
  return devices.status === 'ok' && devices.value !== null
    && devices.value.devices.some((d) => d.platform === 'ANDROID' && d.alarmEnabled && d.applyState === 'APPLIED');
}

/** What a command's answer says when it did not happen (`gone`: the round changed — the screen already shows that). */
export function outcomeProblem(outcome: CommandOutcome, t: ReturnType<typeof useI18n>['t']): string | null {
  if (outcome.ok || outcome.reason === 'gone') return null;
  if (outcome.reason === 'offline') return t('web.wr.needOnline');
  if (outcome.reason === 'noLeader') return t('web.ring.noLeader');
  if (outcome.reason === 'closes') return t('app.ring.noMore'); // the occurrence closes before any length ends (Codex M4)
  return t('web.ring.actFailed', { code: outcome.code ?? 'NO_ANSWER' });
}

/** The planned time as the big line: the digits, and 오전/PM apart (smaller, on whichever side the language puts it). */
function timeParts(f: Formats, at: number): { main: string; ap: string | null; apFirst: boolean } {
  const parts = new Intl.DateTimeFormat(f.locale, f.h12
    ? { hour: 'numeric', minute: '2-digit', hourCycle: 'h12', timeZone: f.zone }
    : { hour: '2-digit', minute: '2-digit', hourCycle: 'h23', timeZone: f.zone }).formatToParts(at);
  const apAt = parts.findIndex((p) => p.type === 'dayPeriod');
  const main = parts.filter((p) => p.type !== 'dayPeriod').map((p) => p.value).join('').trim();
  return { main, ap: apAt >= 0 ? parts[apAt].value : null, apFirst: apAt >= 0 && apAt < parts.findIndex((p) => p.type === 'hour') };
}

type Scope = 'here' | 'all';

/**
 * The web ring screen, after the app's 울림 화면 D (user decision 2026-12-03; design/ring-ux, PRD 4 울림 화면 원칙): the name
 * small, the planned time in one big line (web-check bug 1: never the server's whole `localLabel` with its date), the date
 * under it, a round 끄기, and N분 뒤 다시 with −/+ (this snooze only, 1–30 minutes before the occurrence closes); the snoozes
 * left under it once one is used, 더 미룰 수 없어요 in its place when none is. Where it acts is one line: 이 브라우저만 (the
 * default, PRD: the web's) or 내 기기 모두 (SELF on the server, online only). The web never sends a group action (FR-030,
 * server 403), so nothing reaches the group and nothing is held: the app's 나만 hold is for actions that go to the group only.
 * Several ringing: one at a time with 이어서 {time} {name} on top (no dismiss-all, as the app). An `alertdialog` only its
 * buttons end (no Esc, no scrim), focus first on the title. Every tab of the browser shows it; the leader carries out presses.
 * Last, small: a backup alarm that rings only while the tab, browser and PC are awake (PRD 11, the status bar's `web.top.on`).
 */
export function RingScreen({ api, rounds, clockOffsetMs = 0, audio, soundOutput, run }: {
  api: ApiClient;
  rounds: RingingRound[];
  /** Server time minus this PC's clock (the leader's view): the lengths that fit are counted on the server's time (Codex M4). */
  clockOffsetMs?: number;
  audio: AudioPort;
  /** Sound is played (W9 flag); otherwise the page's sound state is not this screen's concern. */
  soundOutput: boolean;
  run(command: RingCommand): Promise<CommandOutcome>;
}) {
  const { t, lang } = useI18n();
  const toast = useToast();
  const profile = useProfile();
  const f = useMemo(() => makeFormats(t, lang, profile), [t, lang, profile]);
  const sound = useSoundState(audio);
  const [busy, setBusy] = useState(false);
  const main = rounds[0];
  const next = rounds[1];
  const phone = usePhoneApplied(api, main?.alarmId ?? null);
  const groupId = main?.item.scope === 'GROUP' ? main.item.groupId ?? null : null;
  const groups = useLoad<Answer<'groups'> | null>(async () => (groupId ? api.groups() : NOTHING), [api, groupId]);
  const groupName = groupId && groups.status === 'ok' && groups.value ? groups.value.groups.find((g) => g.groupId === groupId)?.name ?? null : null;
  const name = (r: RingingRound) => r.item.title.trim() || t('ring.generic');

  // Per round (a new cycle starts again from the alarm's length and this browser's scope): the scope and this snooze's length.
  const roundKey = main ? `${main.occurrenceId}#${main.cycle}` : '';
  const [choice, setChoice] = useState<{ key: string; scope: Scope; minutes: number | null }>({ key: roundKey, scope: 'here', minutes: null });
  const current = choice.key === roundKey ? choice : { key: roundKey, scope: 'here' as Scope, minutes: null };
  // The lengths that still fit shrink as the occurrence nears its close: looked at again every 15 s.
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), 15_000);
    return () => clearInterval(timer);
  }, []);

  // Codex L6: what −/+ changed and a new “이어서” line are said (polite) — the pill's label and the line change silently otherwise.
  const [said, setSaid] = useState('');
  const upNext = next ? t('app.ring.upNext', { time: f.instantTime(next.item.plannedAt), name: name(next) }) : null;
  const lastUpNext = useRef(upNext);
  useEffect(() => {
    if (upNext && upNext !== lastUpNext.current) setSaid(upNext);
    lastUpNext.current = upNext;
  }, [upNext]);

  if (!main) return null;
  const fit = snoozeFit(current.minutes ?? main.item.snoozeMinutes, Date.parse(main.item.expiresAt), now + clockOffsetMs);
  const minutes = fit.minutes;
  const scope = current.scope;
  const left = scope === 'here' ? main.snoozesLeft : Math.max(0, SERVER_SNOOZES - main.item.snoozeCount);
  const max = scope === 'here' ? LOCAL_SNOOZES : SERVER_SNOOZES;
  const canSnooze = left > 0 && fit.steps.length > 0;
  const set = (patch: Partial<typeof current>) => setChoice({ ...current, ...patch });
  const step = (to: number) => { set({ minutes: to }); setSaid(t('app.ring.again', { min: to })); };

  /** [done]: what the toast says when it happened ([taken]: the minutes a snooze here took, fewer when time ran short). */
  const press = async (command: RingCommand, done: (taken: number | undefined) => string) => {
    if (command.kind === 'all' && !isOnline()) { toast.show(t('web.wr.needOnline')); return; }
    setBusy(true);
    try {
      const outcome = await run(command);
      const problem = outcomeProblem(outcome, t);
      if (problem) { toast.show(problem); return; }
      if (outcome.ok) toast.show(done(outcome.minutes));
    } finally {
      setBusy(false);
    }
  };
  const stop = () => {
    const round = { occurrenceId: main.occurrenceId, cycle: main.cycle };
    void (scope === 'here'
      ? press({ kind: 'dismissHere', ...round }, () => t(phone ? 'web.wr.dismissedHere' : 'web.wr.dismissedHereMaybe'))
      : press({ kind: 'all', type: 'DISMISS', ...round }, () => t('web.wr.dismissedAllDevices')));
  };
  const snooze = () => {
    const round = { occurrenceId: main.occurrenceId, cycle: main.cycle, minutes };
    void (scope === 'here'
      ? press({ kind: 'snoozeHere', ...round }, (taken) => t('wr.snoozedHere', { min: taken ?? minutes }))
      : press({ kind: 'all', type: 'SNOOZE', ...round }, () => t('wr.snoozedAll', { min: minutes })));
  };

  const at = Date.parse(main.item.plannedAt);
  const time = timeParts(f, at);
  const ap = time.ap ? <span className="wr-ap">{time.ap}</span> : null;
  const date = new Intl.DateTimeFormat(f.locale, { timeZone: f.zone, month: 'long', day: 'numeric', weekday: 'long' }).format(at);
  const i = fit.steps.indexOf(minutes);
  const again = t('app.ring.again', { min: minutes });
  const used = left < max;

  return (
    <Dialog open role="alertdialog" dismissible={false} initialFocus="title" className="wring"
      title={<>
        <span className="wr-name">{name(main)}</span>
        {groupName ? <span className="wr-group">{groupName}</span> : null}
        <span className="wr-time num">{time.apFirst ? ap : null}<span className="wr-hm">{time.main}</span>{time.apFirst ? null : ap}</span>
        <span className="wr-date">{date}</span>
      </>}>
      {upNext ? <p className="wr-next">{upNext}</p> : null}
      {main.lateMinutes > 0 ? <p className="wr-late"><Icon name="clock" size={18} />{t('web.wr.lateShort', { n: main.lateMinutes })}</p> : null}
      {main.resumed ? <p className="wr-late"><Icon name="sync" size={18} />{t('wr.resumed')}</p> : null}
      {soundOutput && sound === 'locked' ? (
        <button type="button" className="wr-sound" onClick={() => { void audio.unlock(); }}>
          <Icon name="volume" size={18} /><span><b>{t('wr.soundOn')}</b></span>
        </button>
      ) : null}
      <button type="button" className="wr-stop" disabled={busy} onClick={stop}>
        <span className="wr-stop-disc" aria-hidden="true"><Icon name="close" size={30} /></span>
        <span className="wr-stop-label">{t('app.ring.stop')}</span>
      </button>
      {canSnooze ? (
        <div className="wr-again">
          <div className="wr-pill">
            <button type="button" className="wr-step" disabled={busy || i <= 0} aria-label={t('app.ring.shorter')}
              onClick={() => step(fit.steps[i - 1])}><Icon name="minus" size={18} /></button>
            <button type="button" className="wr-snooze" disabled={busy} onClick={snooze}
              aria-label={used ? t('app.ring.againA11y', { min: minutes, n: left }) : again}>{again}</button>
            <button type="button" className="wr-step" disabled={busy || i < 0 || i >= fit.steps.length - 1} aria-label={t('app.ring.longer')}
              onClick={() => step(fit.steps[i + 1])}><Icon name="plus" size={18} /></button>
          </div>
          {used ? <p className="wr-left" aria-hidden="true">{t('app.ring.left', { n: left })}</p> : null}
        </div>
      ) : <p className="wr-nomore">{t('app.ring.noMore')}</p>}
      <p className="sr-only" aria-live="polite">{said}</p>
      <div className="wr-scope">
        <Segmented label={t('web.wr.scope')} value={scope} onChange={(v) => set({ scope: v })}
          options={[{ value: 'here', label: t('wr.scopeHere') }, { value: 'all', label: t('web.wr.scopeAll') }]} />
      </div>
      {/* PRD 11 웹 보조 울림 과신: the ring screen says it too, in the status bar's words, one small line. */}
      <p className="wr-backup">{t('web.top.on')}</p>
    </Dialog>
  );
}
