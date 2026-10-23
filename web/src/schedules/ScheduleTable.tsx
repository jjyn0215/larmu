import type { Alarm, Group } from '../api';
import { Badge } from '../components/Badge';
import { Button } from '../components/Button';
import { Switch } from '../components/Switch';
import { Table, type Column } from '../components/Table';
import { useT } from '../i18n/I18nProvider';
import { applySummary, type AlarmDeviceList, type PlanItem } from './data';
import type { Formats } from './format';
import { StatusLine } from './StatusLine';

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
}

export const isPersonal = (a: Alarm) => a.definition.scope === 'PERSONAL';
/** Rings for me: on, and mine or joined (design LA.armed). */
export const armed = (a: Alarm) => a.definition.schedule.enabled && (isPersonal(a) || a.participation?.optedIn === true);

const roleKey = (g: Group) => `role.${g.role.toLowerCase() as 'owner' | 'admin' | 'member'}` as const;

/** `개인 · 평일` / `그룹 · 우리 가족 · 소유자 · 매일`. */
export function alarmSub(t: ReturnType<typeof useT>, f: Formats, a: Alarm, group: Group | undefined): string {
  const who = isPersonal(a) ? t('badge.personal') : group ? `${t('badge.groupOf', { name: group.name })} · ${t(roleKey(group))}` : t('badge.groupOf', { name: '—' });
  return `${who} · ${f.days(a.definition.schedule.weekdays)}`;
}

/**
 * Schedules table (design web.js table): time in the alarm's own zone, name, next ring from the server plan, device apply
 * state, on/joined, open in the peek. Personal alarms switch on/off here (a CAS write); group alarms switch my participation
 * (W4, participation CAS; leaving also ends my remote consents).
 */
export function ScheduleTable({ alarms, groups, next, planStatus, devices, f, selected, onOpen, onToggle, onJoin, busy }: ScheduleRowsProps) {
  const t = useT();
  const columns: Column<Alarm>[] = [
    {
      key: 'time', header: t('web.col.time'),
      cell: (a) => (
        <>
          <span className="tm thin">{f.wallTime(a.definition.schedule.localTime)}</span>
          {a.definition.schedule.zoneId !== f.zone ? <div className="sub">{f.zoneCity(a.definition.schedule.zoneId)}</div> : null}
        </>
      ),
    },
    {
      key: 'name', header: t('web.col.name'), rowHeader: true,
      cell: (a) => (
        <>
          <div className="nm">{a.definition.title}</div>
          <div className="sub">{alarmSub(t, f, a, a.definition.groupId ? groups.get(a.definition.groupId) : undefined)}</div>
        </>
      ),
    },
    {
      key: 'next', header: t('web.col.next'),
      cell: (a) => {
        if (!a.definition.schedule.enabled) return <Badge tone="off">{t('badge.off')}</Badge>;
        if (!isPersonal(a) && !a.participation?.optedIn) return <Badge tone="off">{t('badge.notJoined')}</Badge>;
        const item = next.get(a.definition.alarmId);
        if (item) return <span className="num">{f.whenLabel(item.plannedAt, item.displayLocalDate)}</span>;
        return <span className="muted">{t(planStatus === 'ok' ? 'web.noNextWeek' : planStatus === 'error' ? 'web.loadFailed' : 'web.loading')}</span>;
      },
    },
    {
      key: 'apply', header: t('web.col.apply'),
      cell: (a) => {
        const list = devices.get(a.definition.alarmId);
        if (!list) return <span className="muted small">{t('web.loading')}</span>;
        const kind = applySummary(list);
        if (!kind) return <span className="muted small">{t('web.noAlarmDevices')}</span>;
        return <StatusLine kind={kind} extra={kind === 'applied' ? `rev ${a.definition.revision}` : undefined} />;
      },
    },
    {
      key: 'on', header: t('web.col.onJoin'),
      cell: (a) => isPersonal(a)
        ? <Switch checked={a.definition.schedule.enabled} disabled={!a.canEdit} label={`${a.definition.title} ${t('sw.on')}`} onChange={(v) => onToggle(a, v)} />
        : <Switch checked={a.participation?.optedIn === true} disabled={!a.definition.schedule.enabled || busy.has(a.definition.alarmId)}
            aria-busy={busy.has(a.definition.alarmId) || undefined} label={`${a.definition.title} ${t('sw.join')}`} onChange={(v) => onJoin(a, v)} />,
    },
    {
      key: 'open', header: t('web.col.open'), hideHeader: true, align: 'end',
      cell: (a) => (
        <Button size="sm" icon="peek" aria-label={t('web.openA11y', { name: a.definition.title })} onClick={() => onOpen(a.definition.alarmId)}>{t('web.open')}</Button>
      ),
    },
  ];
  return (
    <Table caption={t('web.sched')} columns={columns} rows={alarms} rowKey={(a) => a.definition.alarmId} selectedKey={selected} isDim={(a) => !armed(a)}
      empty={<span>{t('web.noAlarms')}</span>} />
  );
}
