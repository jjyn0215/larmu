import { useEffect, useMemo, useRef, useState } from 'react';
import type { ApiClient } from '../api';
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
export function timeParts(f: Formats, at: number): { main: string; ap: string | null; apFirst: boolean } {
  const parts = new Intl.DateTimeFormat(f.locale, f.h12
    ? { hour: 'numeric', minute: '2-digit', hourCycle: 'h12', timeZone: f.zone }
    : { hour: '2-digit', minute: '2-digit', hourCycle: 'h23', timeZone: f.zone }).formatToParts(at);
  const apAt = parts.findIndex((p) => p.type === 'dayPeriod');
  const main = parts.filter((p) => p.type !== 'dayPeriod').map((p) => p.value).join('').trim();
  return { main, ap: apAt >= 0 ? parts[apAt].value : null, apFirst: apAt >= 0 && apAt < parts.findIndex((p) => p.type === 'hour') };
}

export type Scope = 'here' | 'all';

/**
 * One ringing round on the screen (shared by the old ring screen and v4): the first round ringing and the one after it
 * (“이어서”), the group's name, per round the scope (이 브라우저만 by default, or 내 기기 모두: SELF on the server, online only)
 * and this snooze's length (from the alarm's, −/+ through what still fits before the occurrence closes, counted on the
 * server's clock), the snoozes left for that scope, and the presses: each goes through [run] (the leader carries it out) and
 * says in a toast what happened or why not. What −/+ chose and a new “이어서” are said politely (`said`).
 */
export function useRingRound({ api, rounds, clockOffsetMs = 0, audio, run }: {
  api: ApiClient; rounds: RingingRound[]; clockOffsetMs?: number; audio: AudioPort;
  run(command: RingCommand): Promise<CommandOutcome>;
}) {
  const { t, lang } = useI18n();
  const toast = useToast();
  const profile = useProfile();
  const f = useMemo(() => makeFormats(t, lang, profile), [t, lang, profile]);
  const sound = useSoundState(audio);
  const [busy, setBusy] = useState(false);
  const main = rounds[0] as RingingRound | undefined;
  const next = rounds[1] as RingingRound | undefined;
  const phone = usePhoneApplied(api, main?.alarmId ?? null);
  const groupId = main?.item.scope === 'GROUP' ? main.item.groupId ?? null : null;
  const groups = useLoad<Answer<'groups'> | null>(async () => (groupId ? api.groups() : NOTHING), [api, groupId]);
  const group = groupId && groups.status === 'ok' && groups.value ? groups.value.groups.find((g) => g.groupId === groupId) ?? null : null;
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
  /** What the last press of this round could not do (said in a toast as well; a screen over the toasts shows it itself). */
  const [problem, setProblem] = useState<{ key: string; text: string } | null>(null);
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
  const setScope = (v: Scope) => set({ scope: v });
  const step = (to: number) => { set({ minutes: to }); setSaid(t('app.ring.again', { min: to })); };
  const i = fit.steps.indexOf(minutes);
  const shorter = i > 0 ? () => step(fit.steps[i - 1]) : null;
  const longer = i >= 0 && i < fit.steps.length - 1 ? () => step(fit.steps[i + 1]) : null;

  /** [done]: what the toast says when it happened ([taken]: the minutes a snooze here took, fewer when time ran short). */
  const failed = (text: string) => { setProblem({ key: roundKey, text }); toast.show(text); };
  const press = async (command: RingCommand, done: (taken: number | undefined) => string) => {
    setProblem(null);
    if (command.kind === 'all' && !isOnline()) { failed(t('web.wr.needOnline')); return; }
    setBusy(true);
    try {
      const outcome = await run(command);
      const problem = outcomeProblem(outcome, t);
      if (problem) { failed(problem); return; }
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
  const date = new Intl.DateTimeFormat(f.locale, { timeZone: f.zone, month: 'long', day: 'numeric', weekday: 'long' }).format(at);
  const again = t('app.ring.again', { min: minutes });
  const used = left < max;
  /** The snooze button's name: with the snoozes left once one is used. */
  const againLabel = used ? t('app.ring.againA11y', { min: minutes, n: left }) : again;

  return {
    main, next, title: name(main), group, upNext, time, date, sound, busy, scope, setScope, minutes, again, againLabel,
    left, used, canSnooze, shorter, longer, said, problem: problem?.key === roundKey ? problem.text : null, stop, snooze,
  };
}
