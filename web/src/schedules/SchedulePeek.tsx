import { useEffect, useId, useMemo, useState } from 'react';
import type { z } from 'zod';
import type { Alarm, ApiClient, Group, schemas, ViewQuery } from '../api';
import { Button } from '../components/Button';
import { Icon } from '../components/Icon';
import { LoadProblem } from '../components/LoadProblem';
import { PeekProp, SidePeek } from '../components/SidePeek';
import { Switch } from '../components/Switch';
import { Table } from '../components/Table';
import { useT } from '../i18n/I18nProvider';
import type { StringKey } from '../i18n/strings';
import { useToast } from '../layout/Toaster';
import { dayBit, hasDay, sameContent, validContent, type Content } from './content';
import { shownOn } from './once';
import { APPLY_KIND, useLoad, type AlarmDeviceList } from './data';
import type { Formats } from './format';
import { deviceName } from '../devices/deviceName';
import { useResync } from '../devices/useResync';
import { participationOf } from '../participation/participation';
import { BUNDLED_SOUNDS, playPreview, SOUND_DEFAULT, stopPreview, SYSTEM_DEFAULT } from '../ringing/sound';
import { useRingHere } from './ringPrefs';
import { armed, isPersonal } from './ScheduleTable';
import { StatusLine } from './StatusLine';
import { TimeFields } from './TimeFields';
import { useZonePlaces } from './zoneNames';

/**
 * The peek's working copy: [base] is what it was opened (or last saved/rebased) from, compared on 409 — the server's own
 * values. [start] is what the editor opened with: [base], but off for a one-time alarm whose time went by (shown off, DI-05);
 * unsaved changes are measured from it and 취소 goes back to it.
 */
export interface PeekEdit {
  alarmId: string | null;
  base: Content;
  baseRevision: string | null;
  draft: Content;
  start: Content;
}

export interface SchedulePeekProps {
  api: ApiClient;
  userId: string;
  alarm: Alarm | null;
  group: Group | undefined;
  edit: PeekEdit;
  f: Formats;
  /** Same display zone, format locale and hour cycle as the table and calendar. */
  view: ViewQuery;
  online: boolean;
  saving: boolean;
  /** Ringing in this browser is on (W7) and this is not a phone browser. */
  ringHere: 'on' | 'off' | 'hidden';
  onDraft(draft: Content): void;
  onReset(): void;
  onSave(): void;
  onToggleEnabled(on: boolean): void;
  /** W4: join or leave a group alarm; turn a remote consent off. */
  onJoin(on: boolean): void;
  onRevoke(type: 'DISMISS' | 'SNOOZE'): void;
  /** sound-plan 7: the sound I ring it with (a participation write, on all my devices). */
  onSound(sound: string): void;
  /** A participation write for this alarm is in flight. */
  partBusy: boolean;
  /** Delete this alarm (shown where it may be edited: mine, or a group's for its owners and admins). */
  onDelete?(): void;
  onRingSetup(): void;
  onClose(): void;
  /** The page's minute clock (a one-time alarm whose time went by shows off from then). */
  now: number;
  /** Where focus goes on close when the row that opened the peek is gone (SidePeek returnFallback). */
  returnFallback?: () => HTMLElement | null;
}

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
function zoneOptionsOf(current: string, f: Formats): { id: string; label: string }[] {
  const at = Date.now();
  const ids = zones().includes(current) ? zones() : [current, ...zones()];
  return ids.map((id) => ({ id, offset: offsetMinutes(id, at), label: f.zoneLabel(id, at), place: f.zoneName(id) }))
    .sort((a, b) => a.offset - b.offset || a.place.localeCompare(b.place, f.locale))
    .map(({ id, label }) => ({ id, label }));
}

/** Days that have a name (매일, 평일, 주말, or none: 한 번) say it under the buttons; any other set is the buttons themselves. */
const NAMED_DAYS = new Set([0, 31, 96, 127]);

/** Side peek of one schedule (design web.js peek): edit, on/off, ring here, next rings and devices — all from the server. */
export function SchedulePeek(props: SchedulePeekProps) {
  const { api, userId, alarm, group, edit, f, view, online, saving, ringHere, onDraft, onReset, onSave, onToggleEnabled, onJoin, onRevoke, onSound, partBusy, onRingSetup, onClose, returnFallback, now, onDelete } = props;
  const t = useT();
  const toast = useToast();
  const d = edit.draft;
  const canEdit = alarm ? alarm.canEdit : true;
  const dirty = !sameContent(d, edit.start);
  const valid = validContent({ ...d, title: d.title.trim() || t('alarm.default') });
  const nameId = useId();
  const places = useZonePlaces(f.lang);
  const zoneOptions = useMemo(() => zoneOptionsOf(d.zoneId, f), [d.zoneId, f, places]);
  const set = (patch: Partial<Content>) => onDraft({ ...d, ...patch });

  const plan = useLoad<z.infer<typeof schemas.AlarmPlanProjection> | null>(async () => (alarm ? api.alarmPlan(alarm.definition.alarmId, view) : { ok: true as const, status: 200, replayed: false, value: null }),
    [alarm?.definition.alarmId, alarm?.definition.revision, view.displayZoneId, view.formatLocale, view.hourCycle, view.uiLanguage]);
  const devices = useLoad<AlarmDeviceList | null>(async () => (alarm ? api.alarmDevices(alarm.definition.alarmId) : { ok: true as const, status: 200, replayed: false, value: null }),
    [alarm?.definition.alarmId, alarm?.definition.revision]);
  const { resync, busy: resyncing } = useResync(api);
  /*
   * “Next rings and devices” is folded, but opens by itself when a device could not schedule the alarm (its resend must not
   * hide). Once open it stays until the person folds it — also after a resend succeeds, so focus never ends in a folded box.
   */
  const alarmKey = alarm?.definition.alarmId ?? null;
  const failed = devices.status === 'ok' && !!devices.value?.devices.some((x) => x.applyState === 'FAILED');
  const [more, setMore] = useState({ key: alarmKey, open: false, chosen: false });
  if (more.key !== alarmKey) setMore({ key: alarmKey, open: false, chosen: false });
  else if (failed && !more.open && !more.chosen) setMore({ ...more, open: true });

  // The group by its name alone; the revision stays in the conflict details (copy-diet §3).
  const meta = alarm ? (isPersonal(alarm) ? t('badge.personal') : group?.name ?? t('alarm.groupDefault')) : t('web.newPersonal');

  return (
    <SidePeek label={t('web.peekA11y')} title={d.title.trim() || t('alarm.default')} meta={meta} onClose={onClose} focusKey={edit.alarmId ?? 'new'} returnFallback={returnFallback}
      // A new alarm can be saved as it opens (07:00 on weekdays, web-check bug 7); 취소 then closes the peek.
      footer={dirty || !alarm ? (
        <>
          {online ? <span className="grow" /> : <span className="small grow" role="status">{t('web.offlineShort')}</span>}
          <Button size="sm" onClick={alarm ? onReset : onClose} disabled={saving}>{t('common.cancel')}</Button>
          <Button size="sm" variant="primary" onClick={onSave} disabled={!online || !valid || saving} aria-busy={saving || undefined}>{t('common.save')}</Button>
        </>
      ) : undefined}>
      <PeekProp icon="clock" label={t('web.p.time')}>
        {canEdit ? <TimeFields value={d.localTime} f={f} onChange={(localTime) => set({ localTime })} />
          : <span className="tm thin">{f.wallTime(d.localTime)}</span>}
      </PeekProp>
      <PeekProp icon="calendar" label={t('web.p.repeat')} stack>
        <div className="days sm" role="group" aria-label={t('edit.repeatDays')}>
          {f.week.map((day) => {
            const on = hasDay(d.weekdays, day);
            return (
              <button key={day} type="button" className="day" aria-pressed={on} aria-label={f.weekdayLong(day)} disabled={!canEdit}
                onClick={() => set({ weekdays: d.weekdays ^ dayBit(day), endDate: (d.weekdays ^ dayBit(day)) === 0 ? null : d.endDate })}>
                {f.weekdayShort(day)}
              </button>
            );
          })}
        </div>
        {NAMED_DAYS.has(d.weekdays) ? <span className="sub">{f.days(d.weekdays)}</span> : null}
      </PeekProp>
      <PeekProp icon="edit" label={<label htmlFor={nameId}>{t('edit.name')}</label>}>
        {canEdit
          ? <input id={nameId} className="field sm" maxLength={80} value={d.title} placeholder={t('edit.namePh')} autoComplete="off" onChange={(e) => set({ title: e.target.value })} />
          : <span>{d.title}</span>}
      </PeekProp>
      <PeekProp icon="tz" label={t('edit.tz')}>
        {canEdit ? (
          <select className="field sm" aria-label={t('edit.tz')} value={d.zoneId} onChange={(e) => set({ zoneId: e.target.value })}>
            {zoneOptions.map((z) => <option key={z.id} value={z.id}>{z.label}</option>)}
          </select>
        ) : <span>{f.zoneLabel(d.zoneId)}</span>}
      </PeekProp>
      {!canEdit ? <p className="muted small lock-line"><Icon name="lock" size={16} />{t('web.onlyAdmin')}</p> : null}

      {alarm ? (
        <PeekProp icon={isPersonal(alarm) ? 'power' : 'users'} label={t(isPersonal(alarm) ? 'sw.on' : 'sw.join')}>
          {isPersonal(alarm)
            ? <Switch checked={shownOn(alarm, now)} disabled={!canEdit || !online} label={`${alarm.definition.title} ${t('sw.on')}`} onChange={onToggleEnabled} />
            : <Switch checked={participationOf(alarm).optedIn} disabled={!online || partBusy} aria-busy={partBusy || undefined}
                label={`${alarm.definition.title} ${t('sw.join')}`} onChange={onJoin} />}
        </PeekProp>
      ) : null}
      {alarm && (isPersonal(alarm) || participationOf(alarm).optedIn)
        ? <SoundRow sound={participationOf(alarm).sound ?? SOUND_DEFAULT} disabled={!online || partBusy} onSound={onSound} /> : null}
      {alarm && ringHere !== 'hidden' ? <RingHereRow userId={userId} alarm={alarm} on={ringHere === 'on'} now={now} onSetup={onRingSetup}
        onChanged={(v) => toast.show(t(v ? 'wrp.alarmOn' : 'web.wrp.alarmOff'))} /> : null}
      {/* Scopes and remote consent behind “advanced” (design/web-v2 일정 피크): read and turned off here, turned on in the app. */}
      {alarm && !isPersonal(alarm) ? (
        <details key={alarmKey} className="peek-more">
          <summary><span>{t('web.p.advanced')}</span><Icon name="chevDown" size={20} /></summary>
          <ConsentRows alarm={alarm} online={online} busy={partBusy} onRevoke={onRevoke} />
        </details>
      ) : null}

      {alarm ? (
        <details className="peek-more" open={more.key === alarmKey && more.open}
          onToggle={(e) => { const open = e.currentTarget.open; setMore((m) => (m.open === open ? m : { key: alarmKey, open, chosen: true })); }}>
          <summary><span>{t('web.p.applyMore')}</span><Icon name="chevDown" size={20} /></summary>
          <h3>{t('web.p.next')}</h3>
          {plan.status === 'ok' && plan.value ? (
            plan.value.occurrences.length ? (
              <ul className="occ-mini">
                {plan.value.occurrences.slice(0, 3).map((o) => (
                  <li key={o.occurrenceId} className="occ-row"><span className="num">{f.whenLabel(o.plannedAt, o.displayLocalDate)}</span><span className="r muted">{f.remain(o.plannedAt)}</span></li>
                ))}
              </ul>
            ) : <p className="muted small">{t('web.noNextWeek')}</p>
          ) : plan.status === 'error' ? <LoadProblem failure={plan.failure} onRetry={plan.reload} />
            : <p className="muted small">{t('web.loading')}</p>}

          <h3>{t('web.p.devices')}</h3>
          {devices.status === 'ok' && devices.value ? (
            devices.value.devices.length ? (
              <Table caption={t('web.p.devices')} className="mini" noStack rowKey={(x) => x.deviceId} rows={devices.value.devices} columns={[
                { key: 'device', header: t('web.col.device'), rowHeader: true, cell: (x) => deviceName(x, t) },
                { key: 'apply', header: t('web.col.apply'), cell: (x) => {
                  return <StatusLine kind={APPLY_KIND[x.applyState]} />;
                } },
                // Design web.js peek: a device that could not schedule it gets “다시 보내기” (G12 resync).
                { key: 'resend', header: t('st.resend'), hideHeader: true, align: 'end', cell: (x) => (x.applyState === 'FAILED' && x.alarmEnabled ? (
                  <Button size="sm" aria-label={t('web.dev.resyncA11y', { name: deviceName(x, t) })} disabled={!online || resyncing.has(x.deviceId)}
                    aria-busy={resyncing.has(x.deviceId) || undefined}
                    onClick={async () => { if (await resync(x.deviceId, deviceName(x, t))) devices.reload(); }}>{t('st.resend')}</Button>
                ) : null) },
              ]} />
            ) : <p className="muted small">{t('web.noAlarmDevices')}</p>
          ) : devices.status === 'error' ? <LoadProblem failure={devices.failure} onRetry={devices.reload} />
            : <p className="muted small">{t('web.loading')}</p>}
        </details>
      ) : null}
      {alarm && canEdit && onDelete ? (
        <div className="peek-delete">
          <Button size="sm" variant="danger" icon="trash" disabled={!online || saving} onClick={onDelete}>{t('da.confirm')}</Button>
        </div>
      ) : null}
    </SidePeek>
  );
}

/**
 * Scopes and remote consent, read-only with “turn off” only (D9, design web.js peek): turning on is the app's two-step risk
 * explanation, so the web says where to do it. Revocation is fail-safe and online-only.
 */
function ConsentRows({ alarm, online, busy, onRevoke }: { alarm: Alarm; online: boolean; busy: boolean; onRevoke(type: 'DISMISS' | 'SNOOZE'): void }) {
  const t = useT();
  const p = participationOf(alarm);
  const scope = (s: string) => t(s === 'CONSENTED_GROUP' ? 'scope.group' : 'scope.self');
  return (
    <>
      <PeekProp icon="shield" label={t('scope.dismiss')}><span>{scope(p.dismissScope)}</span></PeekProp>
      <PeekProp icon="shield" label={t('scope.snooze')}><span>{scope(p.snoozeScope)}</span></PeekProp>
      {(['DISMISS', 'SNOOZE'] as const).map((type) => {
        const what = t(type === 'DISMISS' ? 'act.dismiss' : 'act.snooze');
        const allowed = type === 'DISMISS' ? p.allowRemoteDismiss : p.allowRemoteSnooze;
        return (
          <PeekProp key={type} icon="users" label={t('web.p.remoteOf', { what })}>
            {allowed ? (
              <span className="pv-row">
                <span>{t('web.p.allowed')}</span>
                <Button size="sm" disabled={!online || busy} aria-label={t('web.revokeA11y', { what })} onClick={() => onRevoke(type)}>{t('web.revoke')}</Button>
              </span>
            ) : <span className="pv-stack"><span>{t('web.p.remoteNone')}</span><span className="sub">{t('web.onInApp')}</span></span>}
          </PeekProp>
        );
      })}
    </>
  );
}

/** Browser-local “ring in this browser” for one alarm (design webring.js peekRingRow). */
function RingHereRow({ userId, alarm, on, now, onSetup, onChanged }: { userId: string; alarm: Alarm; on: boolean; now: number; onSetup(): void; onChanged(v: boolean): void }) {
  const t = useT();
  const [here, setHere] = useRingHere(userId, alarm.definition.alarmId);
  let value;
  if (!on) {
    // “꺼짐 [켜기]”: the row's name already says it is this browser (web polish 2026-12-03).
    value = <span className="pv-row"><span>{t('badge.off')}</span><Button size="sm" onClick={onSetup}>{t('web.ringTurnOn')}</Button></span>;
  } else if (!armed(alarm, now)) {
    value = <span>{t('wrp.peekNotArmed')}</span>;
  } else {
    value = <Switch checked={here} label={`${alarm.definition.title} ${t('wrp.peekLabel')}`} onChange={(v) => { setHere(v); onChanged(v); }} />;
  }
  return <PeekProp icon="bell" label={t('wrp.peekLabel')}>{value}</PeekProp>;
}



/** The strings key of a sound id (ui-contract `tone.*`): `larmu_wind_chimes` → `tone.wind-chimes`; an id this page does not know: `tone.newer`. */
export function soundKey(id: string): StringKey {
  if (id === SYSTEM_DEFAULT) return 'tone.system';
  return BUNDLED_SOUNDS.includes(id) ? `tone.${id.replace(/^larmu_/, '').replace(/_/g, '-')}` as StringKey : 'tone.newer';
}

/**
 * 알람음 (sound-plan 7): the phone's alarm sound and the bundled ones; the phone's plays Larmu's default here and on PC. A choice is
 * saved at once (online only, like the other participation writes); 미리 듣기 plays a few seconds from the click, until it closes.
 */
export function SoundRow({ sound, disabled, onSound }: { sound: string; disabled: boolean; onSound(sound: string): void }) {
  const t = useT();
  const id = useId();
  const options = [SYSTEM_DEFAULT, ...BUNDLED_SOUNDS];
  const value = options.includes(sound) ? sound : '';
  useEffect(() => stopPreview, []); // closing the peek (or another alarm's) stops a preview, one still loading too
  return (
    <PeekProp icon="volume" label={<label htmlFor={id}>{t('tone.title')}</label>}>
      <div className="sound-row">
        <select id={id} className="field sm" value={value} disabled={disabled} onChange={(e) => { stopPreview(); onSound(e.target.value); }}>
          {value === '' ? <option value="" disabled>{t('tone.newer')}</option> : null}
          {options.map((o) => <option key={o} value={o}>{t(soundKey(o))}</option>)}
        </select>
        <Button size="sm" onClick={() => { void playPreview(value || SOUND_DEFAULT); }}>{t('tone.preview')}</Button>
      </div>
      {sound === SYSTEM_DEFAULT ? <p className="muted small">{t('tone.systemElsewhere')}</p> : null}
    </PeekProp>
  );
}
