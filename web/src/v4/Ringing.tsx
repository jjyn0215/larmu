import { useEffect, useId, useRef, useState, type KeyboardEvent, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { focusElement } from '../a11y/focus';
import { useModal } from '../a11y/useModal';
import type { ApiClient } from '../api';
import { deviceName } from '../devices/deviceName';
import { Button, Dialog, Icon, Orb, type IconName } from '../ds';
import { roved } from '../ds/Segmented';
import { useI18n } from '../i18n/I18nProvider';
import type { CommandOutcome, RingCommand } from '../ringing/commands';
import type { RingingEnv } from '../ringing/env';
import type { RingingRound } from '../ringing/ledger';
import type { RingerRegistration } from '../ringing/registration';
import type { AudioPort } from '../ringing/sound';
import { useRingRound, type Scope } from '../ringing/useRingRound';
import { useRingSetup, type RingerRefusal, type SetupStep, type StoreCheck } from '../ringing/useRingSetup';
import { makeFormats } from '../schedules/format';
import { useProfile } from '../session/SessionProvider';
import './ring.css';

/**
 * The ring screen in web v4 (docs/web-v4-plan.md V6, design/web-v4/b2 ring): its own sky that brightens from below while a sun
 * rises (both stop when motion is reduced), the date, the planned time big, the name and its group, a round 끄기 that breathes,
 * N분 뒤 다시 with −/+, and where it acts: 이 브라우저만 by default, 내 기기 모두 under 다른 기기 (online only). The web never
 * sends a group action (FR-030), so there is no hold and no 나만 끄기 (plan 5.1). An `alertdialog` only its buttons end (no Esc),
 * focus first on the name; the round's logic is the old screen's (ringing/useRingRound), the leader carries out presses.
 */
export function RingScreenV4({ api, rounds, clockOffsetMs = 0, audio, soundOutput, run }: {
  api: ApiClient; rounds: RingingRound[]; clockOffsetMs?: number; audio: AudioPort; soundOutput: boolean;
  run(command: RingCommand): Promise<CommandOutcome>;
}) {
  const [host, setHost] = useState<HTMLElement | null>(null);
  useEffect(() => {
    const el = document.createElement('div');
    el.className = 'ring-host';
    document.body.append(el);
    setHost(el);
    return () => { el.remove(); setHost(null); };
  }, []);
  return host ? createPortal(<Screen api={api} rounds={rounds} clockOffsetMs={clockOffsetMs} audio={audio} soundOutput={soundOutput} run={run} />, host) : null;
}

function Screen({ api, rounds, clockOffsetMs, audio, soundOutput, run }: {
  api: ApiClient; rounds: RingingRound[]; clockOffsetMs: number; audio: AudioPort; soundOutput: boolean;
  run(command: RingCommand): Promise<CommandOutcome>;
}) {
  const { t } = useI18n();
  const layer = useRef<HTMLDivElement>(null);
  const panel = useRef<HTMLDivElement>(null);
  const heading = useRef<HTMLHeadingElement>(null);
  const nameId = useId();
  const timeId = useId();
  const moreId = useId();
  const round = useRingRound({ api, rounds, clockOffsetMs, audio, run });
  const roundKey = round ? `${round.main.occurrenceId}#${round.main.cycle}` : '';
  // 다른 기기 opens 내 기기 모두; a new round starts closed again (its scope is 이 브라우저만 again).
  const [open, setOpen] = useState<string | null>(null);
  // One modal for every round: the layer and the panel stay, only what is in them changes (V6 review P1-1) — the modal's
  // inert page, Tab inside and focus back to where it was all hold on these elements.
  useModal(panel, round !== null, { initialFocus: heading, layer });
  // The next round in the same screen (the one before stopped or snoozed): its name takes focus, as the first one's did.
  const shownRound = useRef(roundKey);
  useEffect(() => {
    if (shownRound.current === roundKey) return;
    shownRound.current = roundKey;
    if (roundKey) focusElement(heading.current);
  }, [roundKey]);
  if (!round) return null;
  const { main, title, group, upNext, time, date, sound, busy, scope, setScope, again, againLabel, used, left, canSnooze, shorter, longer, said, problem, stop, snooze } = round;
  const more = open === roundKey || scope === 'all';
  const ap = time.ap ? <span className="ap">{time.ap}</span> : null;

  return (
    <div ref={layer} className="ring4">
      <div className="ring-sky" aria-hidden="true"><i className="ring-dawn" /><i className="ring-sun" /></div>
      <div ref={panel} className="ring-in" role="alertdialog" aria-modal="true" aria-labelledby={nameId} aria-describedby={timeId} tabIndex={-1}>
        {upNext ? <p className="ring-plate">{upNext}</p> : null}
        {main.lateMinutes > 0 ? <p className="ring-plate"><Icon name="clock" size={16} />{t('web.wr.lateShort', { n: main.lateMinutes })}</p> : null}
        {main.resumed ? <p className="ring-plate"><Icon name="sync" size={16} />{t('wr.resumed')}</p> : null}
        <div className="ring-head">
          <p className="ring-date">{date}</p>
          <p className="ring-time" id={timeId}>{time.apFirst ? ap : null}<span className="num">{time.main}</span>{time.apFirst ? null : ap}</p>
          <h1 ref={heading} id={nameId} tabIndex={-1}>{title}</h1>
          {group ? <p className="ring-group"><Orb color={group.color} groupId={group.groupId} size="sm" />{group.name}</p> : null}
        </div>
        {soundOutput && sound === 'locked' ? (
          <button type="button" className="ring-sound" onClick={() => { void audio.unlock(); }}><Icon name="volume" size={18} />{t('wr.soundOn')}</button>
        ) : null}
        <button type="button" className="ring-stop" disabled={busy} onClick={stop}>{t('app.ring.stop')}</button>
        <div className="ring-ctl">
          {canSnooze ? (
            <div className="ring-sn">
              <button type="button" className="ring-step" disabled={busy || !shorter} aria-label={t('app.ring.shorter')} onClick={() => shorter?.()}><Icon name="minus" /></button>
              <button type="button" className="ring-again" disabled={busy} onClick={snooze} aria-label={againLabel}>{again}</button>
              <button type="button" className="ring-step" disabled={busy || !longer} aria-label={t('app.ring.longer')} onClick={() => longer?.()}><Icon name="plus" /></button>
            </div>
          ) : <p className="ring-plate ring-nomore">{t('app.ring.noMore')}</p>}
          {canSnooze && used ? <p className="ring-left" aria-hidden="true">{t('app.ring.left', { n: left })}</p> : null}
          <div className="ring-foot">
            <span><Icon name={scope === 'here' ? 'browser' : 'devices'} size={16} />{t(scope === 'here' ? 'wr.scopeHere' : 'web.wr.scopeAll')}</span>
            <button type="button" className="ring-link" aria-expanded={more} aria-controls={moreId}
              onClick={() => { if (more) { setOpen(null); setScope('here'); } else setOpen(roundKey); }}>
              {t('web.dev.others')}<Icon name="chevDown" size={16} />
            </button>
          </div>
          <div id={moreId} className="ring-more" hidden={!more}>
            <ScopePicker label={t('web.wr.scope')} value={scope} onChange={setScope}
              options={[
                { value: 'here', label: t('wr.scopeHere'), icon: 'browser' },
                { value: 'all', label: t('web.wr.scopeAll'), note: t('web.wr.onlineOnly'), icon: 'devices' },
              ]} />
          </div>
        </div>
        {/* What a press could not do, here: the ring screen is above the toasts (V6 review P1-2). */}
        {problem ? <p className="ring-plate ring-problem" role="alert">{problem}</p> : null}
        {/* PRD 11 웹 보조 울림 과신: in the status bar's words, one small line, last. */}
        <p className="ring-backup">{t('web.top.on')}</p>
        <p className="vh" aria-live="polite">{said}</p>
      </div>
    </div>
  );
}

/** Where a press acts: radios on the ring's plate (← → ↑ ↓ move and choose, as a radio group). */
function ScopePicker({ label, value, options, onChange }: {
  label: string; value: Scope; onChange(v: Scope): void;
  options: readonly { value: Scope; label: string; note?: string; icon: IconName }[];
}) {
  const refs = useRef<(HTMLButtonElement | null)[]>([]);
  const id = useId();
  const at = options.findIndex((o) => o.value === value);
  const onKeyDown = (e: KeyboardEvent) => {
    const to = roved(e.key, at, options.length);
    if (to === null) return;
    e.preventDefault();
    onChange(options[to].value);
    refs.current[to]?.focus();
  };
  return (
    <div className="ring-scope" role="radiogroup" aria-label={label} onKeyDown={onKeyDown}>
      {options.map((o, i) => (
        <button key={o.value} ref={(el) => { refs.current[i] = el; }} type="button" role="radio" aria-checked={o.value === value}
          aria-describedby={o.note ? `${id}-${o.value}` : undefined} tabIndex={o.value === value ? 0 : -1} onClick={() => onChange(o.value)}>
          <Icon name={o.icon} size={18} />
          <span>{o.label}{o.note ? <small id={`${id}-${o.value}`} aria-hidden="true">{o.note}</small> : null}</span>
          {o.value === value ? <Icon name="check" size={18} /> : null}
        </button>
      ))}
    </div>
  );
}

/**
 * Turning on “이 브라우저에서 울리기” in web v4 (design/web-v4/b2 ringsetup): three steps under a bar — ① a backup alarm (when
 * it does not ring; how to keep the tab awake folded below) ② notification permission (asked inside the click; blocked: how
 * to allow it per browser and “다시 확인”) ③ a test sound, then “들렸나요?”. A refusal by the plan's number shows the browsers
 * ringing now, each with “그 브라우저 끄고 여기서 울리기”. The steps are the old dialog's (ringing/useRingSetup).
 */
export function RingSetupV4({ env, registration, start, refused, checkStorage, onDone, onClose }: {
  env: RingingEnv; registration: RingerRegistration; start: SetupStep; refused?: RingerRefusal;
  checkStorage?(): Promise<StoreCheck>;
  onDone(deviceId: string, switchedFrom?: string): void; onClose(): void;
}) {
  const { t, lang } = useI18n();
  const profile = useProfile();
  const f = makeFormats(t, lang, profile);
  const s = useRingSetup({ env, registration, start, refused, checkStorage, onDone });
  const cancel = <Button onClick={onClose} disabled={s.busy}>{t('common.cancel')}</Button>;
  const at = s.step === 'limits' ? 1 : s.step === 'perm' ? 2 : s.step === 'sound' ? 3 : 0;
  let title: string;
  let icon: IconName = 'bell';
  let body: ReactNode = null;
  let actions: ReactNode;
  if (s.step === 'limits') {
    title = t('wrs.limitsT');
    body = <>
      <p>{t('wrs.limit2')}</p>
      <details className="rs-more"><summary>{t('web.help.more')}<Icon name="chevDown" size={16} /></summary><p>{t('wrs.sleepTip')}</p></details>
    </>;
    actions = <>{cancel}<Button variant="primary" onClick={() => s.go('perm')}>{t('cs.next')}</Button></>;
  } else if (s.step === 'perm') {
    title = t('wrs.permT');
    icon = 'alert';
    actions = <>{cancel}<Button variant="primary" onClick={s.ask} loading={s.busy} disabled={s.busy}>{t('wrs.ask')}</Button></>;
  } else if (s.step === 'denied') {
    title = t('wrs.deniedT');
    icon = 'alert';
    body = <ul className="rs-fix">{(['web.wrs.fix1', 'wrs.fix2', 'wrs.fix3'] as const).map((k) => <li key={k}>{t(k)}</li>)}</ul>;
    actions = <><Button onClick={onClose}>{t('common.close')}</Button><Button variant="primary" onClick={s.recheck}>{t('wrs.recheck')}</Button></>;
  } else if (s.step === 'sound') {
    title = t('wrs.soundT');
    icon = 'volume';
    body = s.played ? <p className="rs-heard">{t('wrs.heardQ')}</p> : null;
    actions = s.played
      ? <><Button onClick={s.notHeard} disabled={s.busy}>{t('wrs.no')}</Button>
        <Button variant="primary" onClick={() => { void s.turnOn(); }} loading={s.busy} disabled={s.busy}>{t('web.wrs.yes')}</Button></>
      : <>{cancel}<Button variant="primary" icon="play" onClick={() => { void s.play(); }} loading={s.busy} disabled={s.busy}>{t('wrs.play')}</Button></>;
  } else {
    title = t('wrl.title', { n: s.limit ?? Math.max(s.others.length, 1) });
    icon = 'browser';
    body = <>
      <p>{t(s.others.length ? 'wrl.body' : 'web.ring.limitBody')}</p>
      {s.others.length ? (
        <ul className="li-list rs-others">
          {s.others.map((o) => (
            <li key={o.deviceId} className="li">
              <span className="li-ic"><Icon name="browser" size={18} /></span>
              <span className="li-t"><strong>{deviceName(o, t)}</strong><small>{t('web.wrl.seen', { when: o.lastSeenAt ? f.ago(o.lastSeenAt) : '—' })}</small></span>
              <Button size="sm" variant="primary" disabled={s.busy} aria-label={t('web.ring.switchA11y', { name: deviceName(o, t) })}
                onClick={() => { void s.switchHere(o); }}>{t('wrl.switch')}</Button>
            </li>
          ))}
        </ul>
      ) : null}
    </>;
    actions = <Button onClick={onClose} disabled={s.busy}>{t(s.others.length ? 'common.cancel' : 'common.close')}</Button>;
  }
  return (
    <Dialog open role="alertdialog" onClose={s.busy ? () => undefined : onClose} dismissible={!s.busy} title={title} actions={actions}>
      {at ? (
        <div className="rs-steps">
          <ol aria-hidden="true">{[1, 2, 3].map((i) => <li key={i} className={i < at ? 'done' : i === at ? 'cur' : undefined} />)}</ol>
          <span className="rs-n">{`${at}/3`}</span>
        </div>
      ) : null}
      <div className="rs-b" key={s.step}>
        <span className="rs-ic" aria-hidden="true"><Icon name={icon} size={24} /></span>
        <div className="rs-t">{body}</div>
      </div>
      {s.notice ? <p className="rs-notice" role="status">{t(s.notice)}</p> : null}
    </Dialog>
  );
}
