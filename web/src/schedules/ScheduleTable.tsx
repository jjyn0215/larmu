import { useId } from 'react';
import type { Alarm, Group } from '../api';
import { IconButton } from '../components/Button';
import { InfoTip } from '../components/InfoTip';
import { Switch } from '../components/Switch';
import { Table, type Column } from '../components/Table';
import { useT } from '../i18n/I18nProvider';
import { applySummary, type AlarmDeviceList, type PlanItem } from './data';
import { shownOn } from './once';
import type { Formats } from './format';
import { StatusLine } from './StatusLine';
import { useZonePlaces } from './zoneNames';

export interface ScheduleRowsProps {
  alarms: readonly Alarm[];
  groups: ReadonlyMap<string, Group>;
  next: ReadonlyMap<string, PlanItem>;
  /** The `/plan` answer: an error is said as such, never as “nothing in 7 days”. */
  planStatus: 'loading' | 'ok' | 'error';
  devices: ReadonlyMap<string, AlarmDeviceList>;
  f: Formats;
  selected: string | null;
  onOpen(alarmId: string): void;
  onToggle(alarm: Alarm, on: boolean): void;
  /** W4: join or leave a group alarm. */
  onJoin(alarm: Alarm, on: boolean): void;
  /** Alarms with a participation write in flight. */
  busy: ReadonlySet<string>;
  /** The page's minute clock: a one-time alarm whose time went by shows off from then (DI-05). */
  now: number;
}

export const isPersonal = (a: Alarm) => a.definition.scope === 'PERSONAL';
/** Rings for me: on (a one-time alarm whose time went by is not, DI-05), and mine or joined (design LA.armed). */
export const armed = (a: Alarm, now: number = Date.now()) => shownOn(a, now) && (isPersonal(a) || a.participation?.optedIn === true);

/**
 * A group alarm's group by its name alone (copy-diet §2: no “그룹 ·” prefix, no role); `그룹 알람` while the name is unknown.
 * A personal alarm says nothing: the screen is mine.
 */
export function groupLabel(t: ReturnType<typeof useT>, a: Alarm, group: Group | undefined): string | null {
  return isPersonal(a) ? null : group?.name ?? t('alarm.groupDefault');
}

/**
 * Schedules table (design web.js table): time in the alarm's own zone, name, next ring from the server plan, device apply
 * state, on/joined, open in the peek. Personal alarms switch on/off here (a CAS write); group alarms switch my participation
 * (W4, participation CAS; leaving also ends my remote consents).
 */
export function ScheduleTable({ alarms, groups, next, planStatus, devices, f, selected, onOpen, onToggle, onJoin, busy, now }: ScheduleRowsProps) {
  const t = useT();
  useZonePlaces(f.lang);
  const columns: Column<Alarm>[] = [
    {
      key: 'time', header: t('web.col.time'), className: 'nw',
      cell: (a) => (
        <>
          <span className="tm thin">{f.wallTime(a.definition.schedule.localTime)}</span>
          <div className="sub">{f.days(a.definition.schedule.weekdays)}</div>
          {a.definition.schedule.zoneId !== f.zone ? <div className="sub">{f.zoneLabel(a.definition.schedule.zoneId)}</div> : null}
        </>
      ),
    },
    {
      key: 'name', header: t('web.col.name'), rowHeader: true,
      cell: (a) => {
        const group = groupLabel(t, a, a.definition.groupId ? groups.get(a.definition.groupId) : undefined);
        return (
          <>
            <div className="nm">{a.definition.title}</div>
            {group ? <div className="sub">{group}</div> : null}
          </>
        );
      },
    },
    { key: 'next', header: t('web.col.next'), className: 'nw', cell: (a) => <NextRing a={a} next={next} planStatus={planStatus} f={f} now={now} /> },
    // The one “ⓘ” left on the screens (web-simple): an apply state is not a record of ringing.
    { key: 'apply', header: t('web.col.apply'), headerAddon: <InfoTip about={t('web.col.apply')} more="apply">{t('web.applyNote')}</InfoTip>,
      className: 'nw', cell: (a) => <Apply a={a} devices={devices} /> },
    { key: 'on', header: t('web.col.toggle'), className: 'nw', cell: (a) => <OnSwitch a={a} onToggle={onToggle} onJoin={onJoin} busy={busy} now={now} /> },
    {
      key: 'open', header: t('web.col.open'), hideHeader: true, align: 'end',
      // An icon (its name says which alarm): the words need room the name column uses better (web v2 step 3).
      cell: (a) => <IconButton icon="peek" label={t('web.openA11y', { name: a.definition.title })} data-peek-open={a.definition.alarmId}
        onClick={() => onOpen(a.definition.alarmId)} />,
    },
  ];
  return (
    <Table caption={t('web.sched')} columns={columns} rows={alarms} rowKey={(a) => a.definition.alarmId} selectedKey={selected} isDim={(a) => !armed(a, now)}
      noStack className="sched-tbl" />
  );
}

function NextRing({ a, next, planStatus, f, now }: { a: Alarm; next: ReadonlyMap<string, PlanItem>; planStatus: ScheduleRowsProps['planStatus']; f: Formats; now: number }) {
  const t = useT();
  // Off: the switch says so (copy-diet §2), the cell is empty to the eye. Not joined differs from off, so it stays in words.
  if (!shownOn(a, now)) return <span className="muted"><span aria-hidden="true">—</span><span className="sr-only">{t('badge.off')}</span></span>;
  if (!isPersonal(a) && !a.participation?.optedIn) return <span className="muted">{t('badge.notJoined')}</span>;
  const item = next.get(a.definition.alarmId);
  if (item) return <span className="num">{f.whenLabel(item.plannedAt, item.displayLocalDate)}</span>;
  return <span className="muted">{t(planStatus === 'ok' ? 'web.noNextWeek' : planStatus === 'error' ? 'web.loadFailed' : 'web.loading')}</span>;
}

function Apply({ a, devices }: { a: Alarm; devices: ReadonlyMap<string, AlarmDeviceList> }) {
  const t = useT();
  // Not joined: the next ring already says so; devices being “off” for it would only repeat it (web polish 2026-12-03).
  if (!isPersonal(a) && !a.participation?.optedIn) return null;
  const list = devices.get(a.definition.alarmId);
  if (!list) return <span className="muted small">{t('web.loading')}</span>;
  const kind = applySummary(list);
  if (!kind) return <span className="muted small">{t('web.noAlarmDevices')}</span>;
  return <StatusLine kind={kind} />;
}

/** Personal alarms switch on/off (a CAS write); group alarms switch my participation (W4). */
function OnSwitch({ a, onToggle, onJoin, busy, now }: Pick<ScheduleRowsProps, 'onToggle' | 'onJoin' | 'busy' | 'now'> & { a: Alarm }) {
  const t = useT();
  return isPersonal(a)
    ? <Switch checked={shownOn(a, now)} disabled={!a.canEdit} label={`${a.definition.title} ${t('sw.on')}`} onChange={(v) => onToggle(a, v)} />
    : <Switch checked={a.participation?.optedIn === true} disabled={busy.has(a.definition.alarmId)}
        aria-busy={busy.has(a.definition.alarmId) || undefined} label={`${a.definition.title} ${t('sw.join')}`} onChange={(v) => onJoin(a, v)} />;
}

/**
 * The same schedules where the panel is narrow (web v2 step 3, design/web-v2 일정 목록): a list whose rows say the time, the
 * repeat days under the time, the name and its group, then the next ring and the device apply state, with the on / take-part switch at the end. The row opens
 * the peek: its name says which alarm, its description reads the time, the group and repeat, then the state line.
 */
export function ScheduleList({ alarms, groups, next, planStatus, devices, f, selected, onOpen, onToggle, onJoin, busy, now }: ScheduleRowsProps) {
  const t = useT();
  useZonePlaces(f.lang);
  const base = useId();
  return (
    <ul className="sched-list" aria-label={t('web.sched')}>
      {alarms.map((a, i) => {
        const id = a.definition.alarmId;
        const ids = { time: `${base}-${i}-t`, sub: `${base}-${i}-s`, state: `${base}-${i}-st` };
        const group = groupLabel(t, a, a.definition.groupId ? groups.get(a.definition.groupId) : undefined);
        const cls = ['sched-item', selected === id && 'sel', !armed(a, now) && 'dim'].filter(Boolean).join(' ');
        return (
          <li key={id} className={cls} aria-current={selected === id ? 'true' : undefined}>
            <button type="button" className="si-open" aria-label={t('web.openA11y', { name: a.definition.title })} aria-describedby={[ids.time, group ? ids.sub : null, ids.state].filter(Boolean).join(' ')}
              data-peek-open={id}
              onClick={() => onOpen(id)}>
              <span id={ids.time} className="si-time">
                <span className="tm thin">{f.wallTime(a.definition.schedule.localTime)}</span>
                <span className="sub">{f.days(a.definition.schedule.weekdays)}</span>
                {a.definition.schedule.zoneId !== f.zone ? <span className="sub">{f.zoneLabel(a.definition.schedule.zoneId)}</span> : null}
              </span>
              <span className="si-text">
                <span className="nm">{a.definition.title}</span>
                {group ? <span id={ids.sub} className="sub">{group}</span> : null}
                <span id={ids.state} className="si-state">
                  <NextRing a={a} next={next} planStatus={planStatus} f={f} now={now} /><Apply a={a} devices={devices} />
                </span>
              </span>
            </button>
            <OnSwitch a={a} onToggle={onToggle} onJoin={onJoin} busy={busy} now={now} />
          </li>
        );
      })}
    </ul>
  );
}
