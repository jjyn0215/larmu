import { lazy, Suspense, useCallback, useEffect, useId, useLayoutEffect, useRef, useState, type KeyboardEvent, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { focusElement } from '../a11y/focus';
import { useModal, useModalCount } from '../a11y/useModal';
import type { Alarm } from '../api';
import type { RouteDef } from '../app/routes';
import { loadProblemKey } from '../components/LoadProblem';
import { AlertDialog, Button, Icon, IconButton, Kbd, Orb, Segmented, Skeleton, StateBlock, Switch, groupColor } from '../ds';
import { leave } from '../ds/motion';
import { useI18n } from '../i18n/I18nProvider';
import { participationOf } from '../participation/participation';
import { useMediaQuery } from '../platform/media';
import { dayBit } from '../schedules/content';
import { isoDayOf } from '../schedules/format';
import { shownOn } from '../schedules/once';
import { useSchedules, type SchedulesState } from '../schedules/useSchedules';
import { ScheduleEditor } from './ScheduleEditor';
import { Clock, isArmed, isPersonal, minuteOfDay } from './scheduleParts';
import { useNewAlarm, useV4Frame } from './shellContext';
import { hhmm, WeekView } from './WeekView';
import './schedules.css';

/** Loaded the first time a save conflicts (rare). */
const ConflictDialogV4 = lazy(() => import('./ConflictDialogV4'));

/** Under 1024 px, or a window under 480 px high, the editor is a panel over the page (modal); full screen under 600. */
export const EDITOR_OVER = '(max-width: 1023px), (max-height: 479px)';
/** From 1280 px the inspector stays: today's alarms and the keys when nothing is being edited. */
export const INSPECTOR_ALWAYS = '(min-width: 1280px) and (min-height: 480px)';

/** The parts of the day the list is divided by, by the alarm's own wall time (design/web-v4/b2 list). */
const PERIODS = [['dawn', 0, 6], ['morning', 6, 12], ['day', 12, 18], ['night', 18, 24]] as const;
const hourOf = (a: Alarm) => Number(a.definition.schedule.localTime.slice(0, 2));

/**
 * The schedules in web v4 (docs/web-v4-plan.md V3, design/web-v4/b2 schedules): the head (title, list or week, “새 일정” under
 * 600 px), the today band (the next ring, how long until it, a flat orbit with today's alarms and the sun where now is), then
 * the alarms in rows divided by the part of the day, each with its switch (on, or taking part). Opening one puts the editor in
 * the inspector (from 1024 px), a panel over the page (600–1023) or the whole screen (under 600); from 1280 px the inspector
 * shows today's alarms and the keys when nothing is open. The logic is the old page's (schedules/useSchedules): the server's
 * projection only, CAS writes online only, the 409 comparison, delete with undo. The week: v4/WeekView (V4).
 */
export default function SchedulesScreen({ route }: { route: RouteDef }) {
  const { t } = useI18n();
  const s = useSchedules(route.path, { fromToday: true });
  const wide = useMediaQuery(INSPECTOR_ALWAYS);
  const phone = useMediaQuery('(max-width: 599px)');
  const openNew = useCallback(() => s.openNew(), [s.openNew]);
  useNewAlarm(openNew);
  /** An empty place of the week pressed: a new alarm on that weekday at that time (saved as it opens). */
  const newAt = (date: string, minute: number) => s.openNew({ weekdays: dayBit(isoDayOf(date)), localTime: hhmm(minute) });

  /** Where focus goes when the editor closes and what opened it is gone: that alarm's row, else “새 일정”, else the heading. */
  const editorReturn = () => {
    const id = s.edit?.alarmId;
    const row = id ? [...document.querySelectorAll<HTMLElement>('#main [data-peek-open]')].find((b) => b.dataset.peekOpen === id) ?? null : null;
    const add = [...document.querySelectorAll<HTMLElement>('.new-inline, .side .new')].find((b) => b.offsetParent !== null) ?? null;
    return row ?? add ?? document.getElementById('sched-title');
  };

  const failed = s.data.alarms.status === 'error' && s.alarms === null;
  let body: ReactNode;
  if (failed) body = <StateBlock kind="error" title={t(loadProblemKey(s.data.alarms.status === 'error' ? s.data.alarms.failure : undefined))} onRetry={s.data.alarms.reload} />;
  else if (s.loading) body = <Loading />;
  else if (s.mode === 'calendar') body = <WeekView s={s} onNew={newAt} />; else if (s.empty) {
    body = (
      <>
        <TodayBand s={s} />
        <StateBlock kind="empty" icon="bell" title={t('web.empty.alarms')} action={<Button variant="primary" icon="plus" onClick={openNew}>{t('web.newAlarm')}</Button>} />
      </>
    );
  } else body = <><TodayBand s={s} /><Rows s={s} /></>;

  return (
    <>
      <header className="mh">
        <h1 id="sched-title" tabIndex={-1}>{t(route.title)}</h1>
        {s.mode === 'calendar' ? (
          <div className="wnav">
            <IconButton icon="back" label={t('web.week.prev')} onClick={() => s.moveWeek(-1)} />
            <h2 aria-live="polite">{t('web.weekOf', { from: s.f.dayLabel(s.week[0]), to: s.f.dayLabel(s.week[6]) })}</h2>
            <IconButton icon="chev" label={t('web.week.next')} onClick={() => s.moveWeek(1)} />
            <Button size="sm" className="wnav-today" disabled={s.weekShift === 0} onClick={() => s.moveWeek(0)}>{t('today.title')}</Button>
          </div>
        ) : null}
        <div className="mh-end">
          <Segmented<'table' | 'calendar'> label={t('web.viewLabel')} value={s.mode} onChange={s.setMode} hideLabels={phone}
            options={[{ value: 'table', label: t('web.viewList'), icon: 'list' }, { value: 'calendar', label: t('web.viewWeek'), icon: 'week' }]} />
          <Button variant="primary" size="sm" icon="plus" className="new-inline" aria-keyshortcuts="N Alt+N" onClick={openNew}>{t('web.newAlarm')}</Button>
        </div>
      </header>
      <div className="sbody" aria-busy={s.loading || undefined}>{body}</div>

      {s.peek !== null && s.edit ? <EditorHost s={s} focusKey={s.edit.alarmId ?? 'new'} returnFallback={editorReturn} />
        : wide && !failed && !s.loading ? <Overview s={s} /> : null}

      <AlertDialog open={s.asking !== null} title={s.asking ? t('da.title', { name: s.asking.definition.title.trim() || t('alarm.groupDefault') }) : ''}
        description={t('da.bodyGroup')} cancelLabel={t('common.cancel')} confirmLabel={t('da.confirm')} danger onCancel={() => s.setAsking(null)} onConfirm={s.confirmRemove} />
      <AlertDialog open={s.leaving !== null} title={t('web.leave.title')} cancelLabel={t('web.leave.stay')} confirmLabel={t('web.leave.discard')} danger
        onCancel={s.stay} onConfirm={s.discard} />
      {s.conflicted ? (
        <Suspense fallback={null}>
          <ConflictDialogV4 conflict={s.conflict} f={s.f} online={s.online} saving={s.saving} onApply={(c) => { void s.applyConflict(c); }}
            onKeepLatest={s.keepLatest} onReedit={s.reedit} />
        </Suspense>
      ) : null}
    </>
  );
}

function Loading() {
  const { t } = useI18n();
  return (
    <div className="sk" role="status">
      <span className="vh">{t('web.loading')}</span>
      <div className="sk-band" aria-hidden="true"><div className="sk-col"><Skeleton width={64} height={12} /><Skeleton width={160} height={40} /><Skeleton width={200} height={16} /></div><Skeleton width="100%" height={88} /></div>
      {Array.from({ length: 5 }, (_, i) => (
        <div key={i} className="sk-row" aria-hidden="true"><Skeleton width={64} height={24} /><span className="sk-col"><Skeleton width="60%" height={16} /><Skeleton width="40%" height={12} /></span><Skeleton width="100%" height={14} /><Skeleton width={48} height={28} /></div>
      ))}
    </div>
  );
}

// ------------------------------------------------------------------ today band

/** The orbit's frame (design/web-v4/b2 app.js band): a flat half ellipse from 00:00 on the left to 24:00 on the right. */
const OW = 560, OH = 104, OCX = OW / 2, OCY = 84, ORX = 252, ORY = 70;
/** How far apart (in the orbit's units) two stars' times must be to both be written. */
const LABEL_GAP = 56;
const onOrbit = (minute: number): [number, number] => { const a = Math.PI * (1 - minute / 1440); return [OCX + ORX * Math.cos(a), OCY - ORY * Math.sin(a)]; };

/**
 * Today's rings on the orbit and in the inspector: those still to come of alarms that ring for me, and every one that already
 * went by today whatever its alarm is now (off, a one-time alarm that rang, not taken part in): it is shown as gone by.
 */
function todayItems(s: SchedulesState) {
  if (s.data.plan.status !== 'ok') return [];
  return s.data.plan.value.items.filter((o) => {
    const a = s.alarmsById.get(o.alarmId);
    return o.displayLocalDate === s.today && !!a && (Date.parse(o.plannedAt) <= s.now || isArmed(a, s.now));
  });
}

/**
 * The today band: the next ring of an alarm that rings for me (the server's plan), when and how long until it; the orbit marks
 * today's rings as stars (past ones dimmed) and the sun at now, in the account's display zone — drawn from the server's
 * instants, never planned here.
 */
function TodayBand({ s }: { s: SchedulesState }) {
  const { t } = useI18n();
  const { f, now, today } = s;
  let nx: { at: string; date: string; alarm: Alarm } | null = null;
  for (const a of s.alarms ?? []) {
    const item = s.next.get(a.definition.alarmId);
    if (!item || !isArmed(a, now)) continue;
    if (!nx || Date.parse(item.plannedAt) < Date.parse(nx.at)) nx = { at: item.plannedAt, date: item.displayLocalDate, alarm: a };
  }
  const items = todayItems(s);
  const [sx, sy] = onOrbit(minuteOfDay(f.zone, now));
  const colorOf = (a: Alarm | undefined) => (a && !isPersonal(a) && a.definition.groupId ? groupColor(s.groups.get(a.definition.groupId)?.color, a.definition.groupId) : 'me');
  const group = nx && !isPersonal(nx.alarm) && nx.alarm.definition.groupId ? s.groups.get(nx.alarm.definition.groupId) : undefined;
  const none = s.data.plan.status === 'ok' ? 'web.noNextWeek' : s.data.plan.status === 'error' ? 'web.loadFailed' : 'web.loading';
  return (
    <section className="band" aria-label={t('today.title')}>
      <div className="band-txt">
        <p className="eyebrow">{t('hero.next')}</p>
        {nx ? (
          <>
            <p className="band-time"><Clock text={f.instantTime(nx.at)} f={f} /></p>
            <p className="band-name">
              <Orb personal={isPersonal(nx.alarm)} groupId={nx.alarm.definition.groupId ?? undefined} color={group?.color} />
              <strong>{nx.alarm.definition.title}</strong>
              <span className="band-in">{f.relativeDay(nx.date, today) ?? f.dayLabel(nx.date)}</span>
              <span className="band-in">{f.remain(nx.at, now)}</span>
            </p>
          </>
        ) : <p className="band-none">{t(none)}</p>}
      </div>
      <svg className="orbit" viewBox={`0 0 ${OW} ${OH + 8}`} role="img" aria-label={t('web.today.orbit', { n: items.length })}>
        <defs><radialGradient id="sun-glow"><stop offset="0" className="sun-g0" /><stop offset=".45" className="sun-g1" /><stop offset="1" className="sun-g2" /></radialGradient></defs>
        <path d={`M ${OCX - ORX} ${OCY} A ${ORX} ${ORY} 0 0 1 ${OCX + ORX} ${OCY}`} className="o-line" />
        <path d={`M ${OCX - ORX} ${OCY} A ${ORX} ${ORY} 0 0 1 ${sx.toFixed(1)} ${sy.toFixed(1)}`} className="o-past" />
        <line x1={OCX - ORX - 8} x2={OCX + ORX + 8} y1={OCY} y2={OCY} className="o-hz" />
        {[0, 6, 12, 18, 24].map((h) => (
          <text key={h} className="hl" x={onOrbit(h * 60)[0].toFixed(1)} y={OCY + 18} textAnchor={h === 0 ? 'start' : h === 24 ? 'end' : 'middle'}>{String(h).padStart(2, '0')}</text>
        ))}
        {(() => {
          // A time beside each star still to come, unless the one before it is too close to read (the list says them all).
          let lastLabel = -Infinity;
          return items.map((o) => {
            const at = Date.parse(o.plannedAt);
            const [x, y] = onOrbit(minuteOfDay(f.zone, at));
            const done = at <= now;
            const label = !done && x - lastLabel >= LABEL_GAP;
            if (label) lastLabel = x;
            return (
              <g key={`${o.alarmId}:${o.occurrenceId}`} className={done ? 'star done' : 'star'}>
                <circle cx={x.toFixed(1)} cy={y.toFixed(1)} r={done ? 3.5 : 6} className={`s-${colorOf(s.alarmsById.get(o.alarmId))}`} />
                {label ? <text x={(x - 10).toFixed(1)} y={(y - 10).toFixed(1)} textAnchor="end">{f.instantTime(o.plannedAt)}</text> : null}
              </g>
            );
          });
        })()}
        <g className="sun" style={{ transform: `translate(${sx.toFixed(2)}px, ${sy.toFixed(2)}px)` }}><circle r="18" fill="url(#sun-glow)" /><circle r="6" className="sun-core" /></g>
      </svg>
    </section>
  );
}

// ------------------------------------------------------------------ rows

function Rows({ s }: { s: SchedulesState }) {
  const { t } = useI18n();
  const base = useId();
  const alarms = s.alarms ?? [];
  return (
    <>
      <div className="lhead" aria-hidden="true">
        <span>{t('web.col.time')}</span><span>{t('web.col.name')}</span><span className="c-rep">{t('web.p.repeat')}</span>
        <span className="c-grp">{t('filter.group')}</span><span className="c-next">{t('web.col.next')}</span><span />
      </div>
      <ul className="rows" aria-label={t('web.sched')}>
        {PERIODS.flatMap(([key, from, to]) => {
          const items = alarms.filter((a) => hourOf(a) >= from && hourOf(a) < to);
          if (!items.length) return [];
          return [
            <li key={`div-${key}`} className="div" aria-hidden="true"><span>{t(`web.tod.${key}`)}</span></li>,
            ...items.map((a) => <Row key={a.definition.alarmId} s={s} a={a} id={`${base}-${a.definition.alarmId}`} />),
          ];
        })}
      </ul>
    </>
  );
}

/**
 * One alarm: its time, its name (which opens the editor; the time, repeat, group and next ring describe it), its repeat, group
 * and next ring as columns (under 720 px under the name), and its switch.
 */
function Row({ s, a, id }: { s: SchedulesState; a: Alarm; id: string }) {
  const { t } = useI18n();
  const { f, now } = s;
  const alarmId = a.definition.alarmId;
  const personal = isPersonal(a);
  const group = a.definition.groupId ? s.groups.get(a.definition.groupId) : undefined;
  const where = personal ? t('badge.personal') : group?.name ?? t('alarm.groupDefault');
  const days = f.days(a.definition.schedule.weekdays);
  const zone = a.definition.schedule.zoneId !== f.zone ? f.zoneLabel(a.definition.schedule.zoneId) : null;
  const selected = s.peek === alarmId;
  const busy = s.part.busy.has(alarmId);
  const orb = <Orb personal={personal} groupId={a.definition.groupId ?? undefined} color={group?.color} />;
  let next: string;
  let quiet = true;
  if (!shownOn(a, now)) next = t('badge.off');
  else if (!personal && !participationOf(a).optedIn) next = t('badge.notJoined');
  else {
    const item = s.next.get(alarmId);
    if (item) { next = f.whenLabel(item.plannedAt, item.displayLocalDate); quiet = false; }
    else next = t(s.data.plan.status === 'ok' ? 'web.noNextWeek' : s.data.plan.status === 'error' ? 'web.loadFailed' : 'web.loading');
  }
  return (
    <li className={['row', !isArmed(a, now) && 'is-off', selected && 'sel'].filter(Boolean).join(' ')}>
      <span className="c-time" id={`${id}-t`}><Clock text={f.wallTime(a.definition.schedule.localTime)} f={f} /></span>
      <span className="c-name">
        <button type="button" className="stretch" data-peek-open={alarmId} aria-current={selected ? 'true' : undefined}
          aria-describedby={[`${id}-t`, `${id}-r`, zone ? `${id}-z` : null, `${id}-g`, `${id}-n`].filter(Boolean).join(' ')} onClick={() => s.openPeek(alarmId)}>
          {a.definition.title}
        </button>
        <small className="c-sub">
          <span className="c-rep2">{days}</span>
          {zone ? <span className="c-zone" id={`${id}-z`}><Icon name="globe" size={12} />{zone}</span> : null}
          <span className="c-grp2">{orb}{where}</span>
        </small>
      </span>
      <span className="c-rep" id={`${id}-r`}>{days}</span>
      <span className="c-grp" id={`${id}-g`}>{orb}{where}</span>
      <span className={quiet ? 'c-next quiet' : 'c-next'} id={`${id}-n`}>{next}</span>
      <span className="c-sw">
        {personal
          ? <Switch checked={shownOn(a, now)} disabled={!a.canEdit} label={`${a.definition.title} ${t('sw.on')}`} onChange={(on) => s.toggle(a, on)} />
          : <Switch checked={participationOf(a).optedIn} disabled={busy} label={`${a.definition.title} ${t('sw.join')}`} onChange={(on) => { void s.join(a, on); }} />}
      </span>
    </li>
  );
}

// ------------------------------------------------------------------ inspector

/** From 1280 px with nothing open: today's alarms (past dimmed, the next marked) and the keys (U9: N, Ctrl+Enter, Esc). */
function Overview({ s }: { s: SchedulesState }) {
  const { t } = useI18n();
  const { inspector } = useV4Frame();
  const titleId = useId();
  const keysId = useId();
  const { f, now, today } = s;
  if (!inspector) return null;
  const items = todayItems(s);
  const nextIndex = items.findIndex((o) => Date.parse(o.plannedAt) > now);
  return createPortal(
    <aside className="panel insp" aria-labelledby={titleId}>
      <div className="insp-b">
        <h2 className="ih" id={titleId}>{t('today.title')}<small>{f.dayLabel(today)}</small></h2>
        {items.length ? (
          <ol className="agenda">
            {items.map((o, i) => {
              const a = s.alarmsById.get(o.alarmId)!;
              const group = a.definition.groupId ? s.groups.get(a.definition.groupId) : undefined;
              const past = Date.parse(o.plannedAt) <= now;
              return (
                <li key={`${o.alarmId}:${o.occurrenceId}`} className={[past && 'past', i === nextIndex && 'nx'].filter(Boolean).join(' ') || undefined}>
                  <button type="button" onClick={() => s.openPeek(o.alarmId)}>
                    <span className="num">{f.instantTime(o.plannedAt)}</span>
                    <Orb personal={isPersonal(a)} groupId={a.definition.groupId ?? undefined} color={group?.color} />
                    <span className="ag-n">{a.definition.title}</span>
                    {i === nextIndex ? <small>{t('hero.next')}</small> : null}
                  </button>
                </li>
              );
            })}
          </ol>
        ) : <p className="ed-muted">{t('web.today.none')}</p>}
        <h2 className="ih" id={keysId}>{t('web.kbd.title')}</h2>
        <dl className="keys" aria-labelledby={keysId}>
          <div><dt><Kbd>N</Kbd></dt><dd>{t('web.newAlarm')}</dd></div>
          <div><dt><Kbd>Ctrl</Kbd><Kbd>Enter</Kbd></dt><dd>{t('common.save')}</dd></div>
          <div><dt><Kbd>Esc</Kbd></dt><dd>{t('common.close')}</dd></div>
        </dl>
      </div>
    </aside>,
    inspector,
  );
}

/**
 * Where the editor sits (web v4 plan C9 EditorHost): the inspector column from 1024 px (not modal: the list stays usable), a
 * panel over the page below that or in a window under 480 px high, the whole screen under 600 (modal: the page inert, Tab
 * inside, Escape and the scrim close). As the old side peek (components/SidePeek): focus goes to its heading when it opens or
 * shows another alarm; a change of width is not a close — focus stays in the field; closing gives focus back to what opened
 * it, or [returnFallback]. Escape (focus inside) asks before dropping changes; Ctrl+Enter saves. While a dialog is open over it
 * (“저장하지 않은 변경이 있어요”, the comparison, a sheet) a change of width waits: becoming modal then would put the editor on
 * top of that dialog and make it inert.
 */
function EditorHost({ s, focusKey, returnFallback }: { s: SchedulesState; focusKey: string; returnFallback(): HTMLElement | null }) {
  const { inspector } = useV4Frame();
  const wantOver = useMediaQuery(EDITOR_OVER);
  const [over, setOver] = useState(wantOver);
  const modals = useModalCount();
  useEffect(() => {
    if (wantOver !== over && modals - (over ? 1 : 0) === 0) setOver(wantOver);
  }, [wantOver, over, modals]);
  const layer = useRef<HTMLDivElement>(null);
  const panel = useRef<HTMLElement>(null);
  const heading = useRef<HTMLHeadingElement>(null);
  const titleId = useId();
  const opener = useRef<HTMLElement | null>(null);
  const focusWithin = useRef(false);
  const fallback = useRef(returnFallback);
  fallback.current = returnFallback;
  const close = s.requestClose;

  useModal(panel, over, { onEscape: close, initialFocus: heading, layer, returnFocus: () => false });
  useLayoutEffect(() => {
    const active = document.activeElement;
    if (opener.current === null && active instanceof HTMLElement && active !== document.body) opener.current = active;
    const el = layer.current;
    return () => leave(el, el?.parentElement);
  }, []);
  useEffect(() => () => {
    // Closed (declared after useModal: the page is no longer inert). Only when focus was inside or fell to <body> with it.
    const now = document.activeElement;
    if (!focusWithin.current && now !== null && now !== document.body) return;
    if (!focusElement(opener.current?.isConnected ? opener.current : null)) focusElement(fallback.current());
  }, []);
  useEffect(() => { focusElement(heading.current); }, [focusKey, inspector]);

  const inPanel = (target: EventTarget | null) => target instanceof Node && (panel.current?.contains(target) ?? false);
  const onKeyDown = (e: KeyboardEvent) => {
    if (e.defaultPrevented || !inPanel(e.target)) return;
    if (e.key === 'Escape' && !over) { e.preventDefault(); close(); }
    else if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) {
      e.preventDefault();
      panel.current?.querySelector<HTMLButtonElement>('.ed-f .btn.primary:not(:disabled)')?.click();
    }
  };
  if (!inspector) return null;
  return createPortal(
    <div ref={layer} className={over ? 'insp-host over' : 'insp-host'}>
      {over ? <div className="insp-scrim" aria-hidden="true" onClick={close} /> : null}
      <aside ref={panel} className="panel insp edit" aria-labelledby={titleId} onKeyDown={onKeyDown}
        onFocus={(e) => { if (inPanel(e.target)) focusWithin.current = true; }}
        onBlur={(e) => { if (inPanel(e.target)) focusWithin.current = inPanel(e.relatedTarget); }}
        {...(over ? { role: 'dialog', 'aria-modal': true } : {})}>
        <ScheduleEditor s={s} heading={heading} titleId={titleId} onClose={close} />
      </aside>
    </div>,
    inspector,
  );
}
