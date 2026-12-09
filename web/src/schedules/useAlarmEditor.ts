import { useMemo } from 'react';
import type { z } from 'zod';
import type { Alarm, ApiClient, schemas, ViewQuery } from '../api';
import { useResync } from '../devices/useResync';
import { useT } from '../i18n/I18nProvider';
import { sameContent, validContent, type Content } from './content';
import { useLoad, type AlarmDeviceList } from './data';
import type { Formats } from './format';
import type { PeekEdit } from './SchedulePeek';
import { useZonePlaces } from './zoneNames';

let zoneList: string[] | null = null;
function zones(): string[] {
  zoneList ??= (() => { try { return Intl.supportedValuesOf('timeZone'); } catch { return []; } })();
  return zoneList;
}

/** Offset east of UTC in minutes now, for the picker's order. */
function offsetMinutes(zone: string, at: number): number {
  const name = new Intl.DateTimeFormat('en-US', { timeZone: zone, timeZoneName: 'longOffset' }).formatToParts(at).find((p) => p.type === 'timeZoneName')?.value ?? '';
  const m = /GMT([+-])(\d{2}):(\d{2})/.exec(name);
  return m ? (m[1] === '-' ? -1 : 1) * (Number(m[2]) * 60 + Number(m[3])) : 0;
}

/** The time zone picker's options: west to east, then by place (as the app's zone sheet), named `뉴욕 (UTC−5)`. */
export function zoneOptionsOf(current: string, f: Formats): { id: string; label: string; place: string }[] {
  const at = Date.now();
  const ids = zones().includes(current) ? zones() : [current, ...zones()];
  return ids.map((id) => ({ id, offset: offsetMinutes(id, at), label: f.zoneLabel(id, at), place: f.zoneName(id) }))
    .sort((a, b) => a.offset - b.offset || a.place.localeCompare(b.place, f.locale))
    .map(({ id, label, place }) => ({ id, label, place }));
}

/**
 * One alarm's editor (web v4 plan 3.1, the old peek's and the v4 editor's): the working copy's state (who may edit it,
 * unsaved changes, valid to save), the time zone choices, and what the server says about it — its next rings
 * (`/alarms/{id}/plan`, the same view as the list) and its devices' apply state (`/alarms/{id}/devices`) with “resend” for a
 * device that could not schedule it.
 */
export function useAlarmEditor({ api, alarm, edit, f, view, onDraft }: {
  api: ApiClient; alarm: Alarm | null; edit: PeekEdit; f: Formats; view: ViewQuery; onDraft(draft: Content): void;
}) {
  const t = useT();
  const d = edit.draft;
  const canEdit = alarm ? alarm.canEdit : true;
  const dirty = !sameContent(d, edit.start);
  const valid = validContent({ ...d, title: d.title.trim() || t('alarm.default') });
  const places = useZonePlaces(f.lang);
  const zoneOptions = useMemo(() => zoneOptionsOf(d.zoneId, f), [d.zoneId, f, places]);
  const set = (patch: Partial<Content>) => onDraft({ ...d, ...patch });

  const plan = useLoad<z.infer<typeof schemas.AlarmPlanProjection> | null>(async () => (alarm ? api.alarmPlan(alarm.definition.alarmId, view) : { ok: true as const, status: 200, replayed: false, value: null }),
    [alarm?.definition.alarmId, alarm?.definition.revision, view.displayZoneId, view.formatLocale, view.hourCycle, view.uiLanguage]);
  const devices = useLoad<AlarmDeviceList | null>(async () => (alarm ? api.alarmDevices(alarm.definition.alarmId) : { ok: true as const, status: 200, replayed: false, value: null }),
    // My participation too: joining, leaving, a new sound or snooze length change what the devices are sent.
    [alarm?.definition.alarmId, alarm?.definition.revision, alarm?.participation?.revision]);
  const { resync, busy: resyncing } = useResync(api);
  /** A device could not schedule it (its “resend” must not hide). */
  const failed = devices.status === 'ok' && !!devices.value?.devices.some((x) => x.applyState === 'FAILED');
  return { d, canEdit, dirty, valid, zoneOptions, set, plan, devices, resync, resyncing, failed };
}
