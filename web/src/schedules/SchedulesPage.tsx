import { lazy, Suspense, useLayoutEffect, useRef, useState, type FocusEvent } from 'react';
import { focusElement } from '../a11y/focus';
import type { Alarm } from '../api';
import type { RouteDef } from '../app/routes';
import { Button } from '../components/Button';
import { Dialog } from '../components/Dialog';
import { LoadProblem } from '../components/LoadProblem';
import { Segmented } from '../components/Segmented';
import { useI18n } from '../i18n/I18nProvider';
import { useMediaQuery } from '../platform/media';
import { useWidthAtLeast } from '../platform/useWidth';
import { navigate } from '../router/router';
import { ScheduleList, ScheduleTable } from './ScheduleTable';
import { useSchedules } from './useSchedules';
import { WeekCalendar } from './WeekCalendar';

/** Loaded the first time a save conflicts (rare), keeping the first load small; then kept for its closing motion. */
const ConflictDialog = lazy(() => import('./ConflictDialog').then((m) => ({ default: m.ConflictDialog })));
/** Loaded when a peek first opens (a link with `?peek=` waits for it too). */
const SchedulePeek = lazy(() => import('./SchedulePeek').then((m) => ({ default: m.SchedulePeek })));

/** Panel width (content box) from which the schedules are a table; below it, a list. */
export const SCHEDULE_TABLE_MIN = 640;
/** Where the panel cannot be measured: the list up to this viewport width. */
export const SCHEDULE_LIST = '(max-width: 719px)';

/**
 * W2 schedules (design web.js schedulesPage): table ⇄ week calendar of the server's projection (`/alarms`, `/plan` with
 * the account's display zone, locale and hour cycle; `/alarms/{id}/plan` and `/devices` in the peek). Edits are CAS writes
 * (`baseRevision`) made only online; a 409 opens the comparison. The web computes no occurrence. The logic is useSchedules
 * (the v4 screen's too).
 */
export default function SchedulesPage({ route }: { route: RouteDef }) {
  const { t } = useI18n();
  const s = useSchedules(route.path);
  const { api, profile, f, view, online, now, data, alarms, alarmsById, groups, next, deviceState, mode, setMode, showOff, setShowOff, today, week, weekPlan,
    peek, openPeek, edit, peekAlarm, saving, conflict, part, ringHere, loading, empty } = s;

  // ------------------------------------------------------------------ render
  // The table needs about 640px; a narrower panel (a phone, a drawer band, beside an open peek) gets the list.
  const [panel, setPanel] = useState<HTMLElement | null>(null);
  const tableFits = useWidthAtLeast(panel, SCHEDULE_TABLE_MIN);
  const narrowFallback = useMediaQuery(SCHEDULE_LIST);
  const asList = tableFits !== null ? !tableFits : narrowFallback;
  const newButton = useRef<HTMLButtonElement>(null);
  /** The open button of [alarmId] in the table or list now shown (`data-peek-open`). */
  const rowOpen = (alarmId: string | null) => (alarmId && panel
    ? [...panel.querySelectorAll<HTMLElement>('[data-peek-open]')].find((b) => b.dataset.peekOpen === alarmId) ?? null : null);
  /**
   * Focus after the peek closes when its opener is gone (a table row that became a list row): that alarm's row as shown now,
   * else “새 개인 일정”, else the page heading.
   */
  const peekReturn = () => rowOpen(edit?.alarmId ?? null) ?? (newButton.current?.isConnected ? newButton.current : null)
    ?? document.getElementById('sched-title');
  /** The row control that had focus last (an alarm's open button or switch), so a switch of table ⇄ list keeps it. */
  const rowFocus = useRef<{ el: Element; alarmId: string; control: 'open' | 'switch' } | null>(null);
  const onPanelFocus = (e: FocusEvent) => {
    const target = e.target as Element;
    const alarmId = target.closest('tr, li.sched-item')?.querySelector<HTMLElement>('[data-peek-open]')?.dataset.peekOpen;
    rowFocus.current = alarmId ? { el: target, alarmId, control: target.getAttribute('role') === 'switch' ? 'switch' : 'open' } : null;
  };
  useLayoutEffect(() => {
    // The table and the list are different elements: the one that had focus is gone with the switch — focus the same
    // control of the same alarm, unless focus has gone somewhere else since.
    const was = rowFocus.current;
    if (!was || was.el.isConnected) return;
    const active = document.activeElement;
    if (active && active !== document.body) return;
    const open = rowOpen(was.alarmId);
    focusElement((was.control === 'switch' ? open?.closest('tr, li')?.querySelector<HTMLElement>('[role="switch"]') : null) ?? open);
  }, [asList]);
  const rowsProps = {
    alarms: alarms ?? [], groups, next, planStatus: data.plan.status, devices: deviceState.devices, f, selected: peek, onOpen: openPeek,
    onToggle: s.toggle, onJoin: (a: Alarm, on: boolean) => { void s.join(a, on); }, busy: part.busy, now,
  };

  return (
    <>
      {/* The title and its one action on the first line, the view below (design/web-v2 일정 목록). */}
      <div className="web-head">
        <div>
          <h1 id="sched-title" tabIndex={-1}>{t(route.title)}</h1>
        </div>
        <Button ref={newButton} variant="primary" icon="plus" onClick={() => openPeek('new')}>{t('web.newPersonal')}</Button>
      </div>
      <div className="sched-tools">
        <Segmented label={t('web.viewLabel')} value={mode} onChange={setMode}
          options={[{ value: 'table', label: t('web.viewList') }, { value: 'calendar', label: t('web.viewWeek') }]} />
      </div>

      <section ref={setPanel} className="panel glass sched-panel" aria-labelledby="sched-title" aria-busy={loading || undefined} onFocus={onPanelFocus}>
        {data.alarms.status === 'error' && alarms === null ? (
          <LoadProblem failure={data.alarms.failure} onRetry={data.alarms.reload} />
        ) : loading ? (
          <p className="muted" role="status">{t('web.loading')}</p>
        ) : mode === 'calendar' ? (
          <WeekCalendar week={week} today={today} plan={weekPlan} alarms={alarmsById} groups={groups} f={f} showOff={showOff} onShowOff={setShowOff}
            onOpen={openPeek} onRetry={weekPlan.reload} now={now} />
        ) : empty ? (
          // No alarm yet: the reason and the one next step, in the place the list would be (design/web-v2 오류·빈 상태).
          <div className="empty-state">
            <p>{t('web.empty.alarms')}</p>
            <Button variant="primary" icon="plus" onClick={() => openPeek('new')}>{t('web.newPersonal')}</Button>
          </div>
        ) : asList ? <ScheduleList {...rowsProps} /> : <ScheduleTable {...rowsProps} />}
      </section>

      {/* web-simple: what the web can do and how to read the apply states are in the help (top bar), the table's “ⓘ” only. */}

      {peek !== null && edit ? (
        <Suspense fallback={null}><SchedulePeek api={api} userId={profile.userId} alarm={peekAlarm} group={peekAlarm?.definition.groupId ? groups.get(peekAlarm.definition.groupId) : undefined}
          edit={edit} f={f} view={view} online={online} saving={saving} ringHere={ringHere}
          onDraft={s.setDraft} onReset={s.resetDraft}
          onSave={s.savePeek} onToggleEnabled={(on) => peekAlarm && s.toggle(peekAlarm, on)} onRingSetup={() => navigate('/devices?ring=setup')} onClose={s.requestClose} now={now}
          onJoin={(on) => { if (peekAlarm) void s.join(peekAlarm, on); }} onRevoke={(type) => { if (peekAlarm) void s.revokeConsent(peekAlarm, type); }}
          onSound={(sound) => { if (peekAlarm) void s.setSound(peekAlarm, sound); }} onDelete={() => { if (peekAlarm) s.remove(peekAlarm); }}
          partBusy={peekAlarm ? part.busy.has(peekAlarm.definition.alarmId) : false} returnFallback={peekReturn} /></Suspense>
      ) : null}

      <Dialog open={s.asking !== null} role="alertdialog" onClose={() => s.setAsking(null)}
        title={s.asking ? t('da.title', { name: s.asking.definition.title.trim() || t('alarm.groupDefault') }) : ''} description={t('da.bodyGroup')}
        actions={<>
          <Button onClick={() => s.setAsking(null)}>{t('common.cancel')}</Button>
          <Button variant="danger-solid" onClick={s.confirmRemove}>{t('da.confirm')}</Button>
        </>} />

      <Dialog open={s.leaving !== null} role="alertdialog" onClose={s.stay} title={t('web.leave.title')}
        actions={<>
          <Button onClick={s.stay}>{t('web.leave.stay')}</Button>
          <Button variant="danger-solid" onClick={s.discard}>{t('web.leave.discard')}</Button>
        </>} />

      {s.conflicted ? (
        <Suspense fallback={null}>
          <ConflictDialog conflict={conflict} f={f} online={online} saving={saving} onApply={(c) => { void s.applyConflict(c); }} onKeepLatest={s.keepLatest} onReedit={s.reedit} />
        </Suspense>
      ) : null}
    </>
  );
}

