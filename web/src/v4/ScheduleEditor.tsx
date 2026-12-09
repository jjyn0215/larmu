import { useId, type ReactNode, type RefObject } from 'react';
import type { Alarm } from '../api';
import { loadProblemKey } from '../components/LoadProblem';
import { deviceName } from '../devices/deviceName';
import { Button, DayPicker, Icon, IconButton, Orb, Segmented, Select, SoundPicker, Status, Switch, TextField, TimeField, ZoneCombobox, type StatusTone } from '../ds';
import { useI18n } from '../i18n/I18nProvider';
import { participationOf, SNOOZE_MINUTES } from '../participation/participation';
import { BUNDLED_SOUNDS, SOUND_DEFAULT, SYSTEM_DEFAULT } from '../ringing/sound';
import { navigate } from '../router/router';
import { dayBit, hasDay } from '../schedules/content';
import { APPLY_KIND, type ApplyKind } from '../schedules/data';
import { scheduledFor, shownOn } from '../schedules/once';
import { useRingHere } from '../schedules/ringPrefs';
import { soundKey } from '../schedules/soundKey';
import { useAlarmEditor } from '../schedules/useAlarmEditor';
import type { SchedulesState } from '../schedules/useSchedules';
import { useToast } from '../layout/Toaster';
import { Clock, isArmed, isPersonal } from './scheduleParts';

/** An apply state as a status: icon and words, never colour alone (PRD 4 기기 행, web v4 plan 5.2). */
const TONE: Record<ApplyKind, StatusTone> = { saved: 'info', delivered: 'info', applied: 'ok', failed: 'danger', off: 'off', unknown: 'off' };

const bitsOf = (days: readonly number[]) => days.reduce((bits, d) => bits | dayBit(d), 0);

/**
 * The schedule editor (web v4 V3, design/web-v4/b2 editor): the time, the name, the days, then rows — a one-time alarm's day,
 * the group, the time zone, on or taking part, my sound and snooze length, ringing in this browser, the remote consents
 * (read, turned off here), then the next rings and each device's apply state. Saving sends the rule (the old peek's
 * useSchedules: CAS, online only, 409 compares); the participation rows are saved as they change (online only, as the old
 * peek). A one-time alarm rings at its time today, or tomorrow once that passed — the app's rule (shared EditorModel): its
 * day is shown, not chosen.
 */
export function ScheduleEditor({ s, heading, titleId, onClose }: { s: SchedulesState; heading: RefObject<HTMLHeadingElement | null>; titleId: string; onClose(): void }) {
  const { t } = useI18n();
  const edit = s.edit!;
  const alarm = s.peekAlarm;
  const { f } = s;
  const e = useAlarmEditor({ api: s.api, alarm, edit, f, view: s.view, onDraft: s.setDraft });
  const { d, canEdit, dirty, valid, set } = e;
  const ids = { group: useId(), zone: useId(), sound: useId(), date: useId(), next: useId(), devices: useId() };
  const zoneOptions = e.zoneOptions.map((z) => ({ value: z.id, label: z.label, keywords: `${z.id} ${z.place}` }));
  const canSave = s.online && valid && !s.saving && (dirty || !alarm);
  const personal = alarm ? isPersonal(alarm) : s.newGroup === null;
  const joined = alarm ? personal || participationOf(alarm).optedIn : false;
  const busy = alarm ? s.part.busy.has(alarm.definition.alarmId) : false;
  // A one-time alarm's day as a save would make it (the shared rule), said as today or tomorrow where it is.
  const onceDay = d.weekdays === 0 ? scheduledFor(d, alarm ? edit.base : null, s.now).startDate : null;

  return (
    <>
      <header className="ed-h">
        <h2 ref={heading} id={titleId} tabIndex={-1}>{t(alarm ? 'edit.title' : 'edit.titleNew')}</h2>
        <IconButton icon="close" label={t('common.close')} onClick={onClose} />
      </header>
      <div className="insp-b">
        {canEdit
          ? <TimeField id={`${titleId}-time`} label={t('web.p.time')} value={d.localTime} h12={f.h12} onChange={(localTime) => set({ localTime })} />
          : <p className="ed-time"><Clock text={f.wallTime(d.localTime)} f={f} /></p>}
        <TextField label={t('edit.name')} value={d.title} placeholder={t('edit.namePh')} maxLength={80} autoComplete="off" size="lg" readOnly={!canEdit}
          onChange={(ev) => set({ title: ev.target.value })} />
        <div className="fl">
          {/* seen here; the days' own group carries the name */}
          <span className="field-l" aria-hidden="true">{t('edit.repeatDays')}</span>
          <DayPicker label={t('edit.repeatDays')} value={f.week.filter((day) => hasDay(d.weekdays, day))} order={f.week} lang={f.locale} disabled={!canEdit}
            onChange={(days) => { const weekdays = bitsOf(days); set({ weekdays, endDate: weekdays === 0 ? null : d.endDate }); }} />
          <p className="rep">{f.days(d.weekdays)}</p>
        </div>
        {!canEdit ? <p className="ed-note"><Icon name="lock" size={16} />{t('web.onlyAdmin')}</p> : null}

        <div className="frs">
          {onceDay ? (
            <Row icon="week" label={t('web.p.date')}><span className="fr-v">{f.relativeDay(onceDay, s.today) ?? f.dayLabel(onceDay)}</span></Row>
          ) : null}
          <Row icon="users" label={t('filter.group')} id={ids.group}>
            {alarm || s.manageable.length === 0 ? (
              <span className="fr-v"><Orb personal={personal} groupId={alarm?.definition.groupId ?? undefined} color={alarm?.definition.groupId ? s.groups.get(alarm.definition.groupId)?.color : undefined} />
                {personal ? t('badge.personal') : (alarm?.definition.groupId && s.groups.get(alarm.definition.groupId)?.name) || t('alarm.groupDefault')}</span>
            ) : (
              <Select<string> label={t('filter.group')} labelledBy={ids.group} value={s.newGroup ?? ''} onChange={(v) => s.setNewGroup(v || null)}
                options={[{ value: '', label: t('badge.personal') }, ...s.manageable.map((g) => ({ value: g.groupId, label: g.name }))]} />
            )}
          </Row>
          {!alarm && s.newGroup ? <p className="ed-note">{t('edit.groupHint')}</p> : null}
          <Row icon="globe" label={t('edit.tz')} id={ids.zone}>
            {canEdit ? (
              <ZoneCombobox<string> label={t('edit.tz')} labelledBy={ids.zone} value={d.zoneId} options={zoneOptions} onChange={(zoneId) => set({ zoneId })}
                searchLabel={t('app.tz.search')} emptyText={t('app.tz.none')} />
            ) : <span className="fr-v">{f.zoneLabel(d.zoneId)}</span>}
          </Row>
          {alarm ? <OnRow s={s} alarm={alarm} busy={busy} /> : null}
          {alarm && joined ? <SoundRow s={s} alarm={alarm} busy={busy} id={ids.sound} /> : null}
          {alarm && joined ? (
            <Row icon="sync" label={t('edit.snoozeGap')}>
              <Segmented<string> label={t('edit.snoozeGap')} value={String(participationOf(alarm).snoozeMinutes)}
                onChange={(v) => { if (!busy) void s.setSnooze(alarm, Number(v)); }}
                options={SNOOZE_MINUTES.map((n) => ({ value: String(n), label: t('common.min', { n }) }))} />
            </Row>
          ) : null}
          {alarm && s.ringHere !== 'hidden' ? <RingHereRow s={s} alarm={alarm} /> : null}
          {alarm && !personal ? <ConsentRows s={s} alarm={alarm} busy={busy} /> : null}
        </div>

        {alarm ? (
          <section className="ed-sec" aria-labelledby={ids.next}>
            <h3 id={ids.next} className="ih">{t('web.p.next')}</h3>
            {e.plan.status === 'ok' && e.plan.value ? (
              e.plan.value.occurrences.length ? (
                <ul className="ed-list">
                  {e.plan.value.occurrences.slice(0, 3).map((o) => (
                    <li key={o.occurrenceId}><span className="num">{f.whenLabel(o.plannedAt, o.displayLocalDate)}</span><small>{f.remain(o.plannedAt)}</small></li>
                  ))}
                </ul>
              ) : <p className="ed-muted">{t('web.noNextWeek')}</p>
            ) : e.plan.status === 'error' ? <Problem failure={e.plan.failure} onRetry={e.plan.reload} />
              : <p className="ed-muted">{t('web.loading')}</p>}
          </section>
        ) : null}
        {alarm ? (
          <section className="ed-sec" aria-labelledby={ids.devices}>
            <h3 id={ids.devices} className="ih">{t('web.p.devices')}</h3>
            {e.devices.status === 'ok' && e.devices.value ? (
              e.devices.value.devices.length ? (
                <ul className="ed-list">
                  {e.devices.value.devices.map((x) => {
                    const kind = APPLY_KIND[x.applyState];
                    const name = deviceName(x, t);
                    return (
                      <li key={x.deviceId}>
                        <span className="ed-dev">{name}</span>
                        <Status tone={TONE[kind]}>{t(`st.${kind}`)}</Status>
                        {x.applyState === 'FAILED' && x.alarmEnabled ? (
                          <Button size="sm" aria-label={t('web.dev.resyncA11y', { name })} disabled={!s.online || e.resyncing.has(x.deviceId)} loading={e.resyncing.has(x.deviceId)}
                            onClick={async () => { if (await e.resync(x.deviceId, name)) e.devices.reload(); }}>{t('st.resend')}</Button>
                        ) : null}
                      </li>
                    );
                  })}
                </ul>
              ) : <p className="ed-muted">{t('web.noAlarmDevices')}</p>
            ) : e.devices.status === 'error' ? <Problem failure={e.devices.failure} onRetry={e.devices.reload} />
              : <p className="ed-muted">{t('web.loading')}</p>}
          </section>
        ) : null}
      </div>
      <footer className="ed-f">
        {alarm && canEdit ? (
          <Button variant="danger-text" icon="trash" disabled={!s.online || s.saving} onClick={() => s.remove(alarm)}>{t('da.confirm')}</Button>
        ) : <span />}
        <span className="ed-fe">
          {!s.online ? <span className="ed-off" role="status">{t('web.offlineShort')}</span> : null}
          <Button onClick={onClose}>{t('common.cancel')}</Button>
          <Button variant="primary" aria-keyshortcuts="Control+Enter" disabled={!canSave} loading={s.saving} onClick={s.savePeek}>{t('common.save')}</Button>
        </span>
      </footer>
    </>
  );
}

/** One row: an icon and a name on the start side, its value or control at the end. */
function Row({ icon, label, id, children }: { icon: Parameters<typeof Icon>[0]['name']; label: string; id?: string; children: ReactNode }) {
  return (
    <div className="fr">
      <span className="fr-l" id={id}><Icon name={icon} size={18} /><span>{label}</span></span>
      {children}
    </div>
  );
}

/** A personal alarm on or off (a CAS write); a group alarm, whether I take part (W4). */
function OnRow({ s, alarm, busy }: { s: SchedulesState; alarm: Alarm; busy: boolean }) {
  const { t } = useI18n();
  const personal = isPersonal(alarm);
  const label = t(personal ? 'sw.on' : 'sw.join');
  return (
    <Row icon={personal ? 'bell' : 'users'} label={label}>
      {personal
        ? <Switch checked={shownOn(alarm, s.now)} disabled={!alarm.canEdit || !s.online} label={`${alarm.definition.title} ${t('sw.on')}`} onChange={(on) => s.toggle(alarm, on)} />
        : <Switch checked={participationOf(alarm).optedIn} disabled={!s.online || busy} label={`${alarm.definition.title} ${t('sw.join')}`} onChange={(on) => { void s.join(alarm, on); }} />}
    </Row>
  );
}

/**
 * 알람음 (sound-plan 7): the phone's alarm sound and the bundled ones, previewed in the list; the phone's plays Larmu's default
 * here and on PC. Saved as chosen (a participation write, on all my devices).
 */
function SoundRow({ s, alarm, busy, id }: { s: SchedulesState; alarm: Alarm; busy: boolean; id: string }) {
  const { t } = useI18n();
  const sound = participationOf(alarm).sound ?? SOUND_DEFAULT;
  const known = [SYSTEM_DEFAULT, ...BUNDLED_SOUNDS];
  const options = [...(known.includes(sound) ? [] : [{ value: sound, label: t('tone.newer'), disabled: true }]), ...known.map((o) => ({ value: o, label: t(soundKey(o)) }))];
  return (
    <>
      <Row icon="volume" label={t('tone.title')} id={id}>
        <SoundPicker<string> label={t('tone.title')} labelledBy={id} value={sound} options={options} disabled={!s.online || busy} onChange={(v) => { void s.setSound(alarm, v); }} />
      </Row>
      {sound === SYSTEM_DEFAULT ? <p className="ed-note">{t('tone.systemElsewhere')}</p> : null}
    </>
  );
}

/** Ringing in this browser for this alarm (browser-local, W7): off here → its setup; not armed → why; else a switch. */
function RingHereRow({ s, alarm }: { s: SchedulesState; alarm: Alarm }) {
  const { t } = useI18n();
  const toast = useToast();
  const [here, setHere] = useRingHere(s.profile.userId, alarm.definition.alarmId);
  let value: ReactNode;
  if (s.ringHere !== 'on') value = <span className="fr-v">{t('badge.off')}<Button size="sm" onClick={() => navigate('/devices?ring=setup')}>{t('web.ringTurnOn')}</Button></span>;
  else if (!isArmed(alarm, s.now)) value = <span className="fr-v ed-muted">{t('wrp.peekNotArmed')}</span>;
  else value = <Switch checked={here} label={`${alarm.definition.title} ${t('wrp.peekLabel')}`} onChange={(v) => { setHere(v); toast.show(t(v ? 'wrp.alarmOn' : 'web.wrp.alarmOff')); }} />;
  return <Row icon="browser" label={t('wrp.peekLabel')}>{value}</Row>;
}

/**
 * Scopes and remote consent, read with “turn off” only (D9): turning on is the app's two-step risk explanation, so the web
 * says where to do it. Revocation is fail-safe and online-only.
 */
function ConsentRows({ s, alarm, busy }: { s: SchedulesState; alarm: Alarm; busy: boolean }) {
  const { t } = useI18n();
  const p = participationOf(alarm);
  const scope = (x: string) => t(x === 'CONSENTED_GROUP' ? 'scope.group' : 'scope.self');
  return (
    <>
      <Row icon="users" label={t('scope.dismiss')}><span className="fr-v">{scope(p.dismissScope)}</span></Row>
      <Row icon="users" label={t('scope.snooze')}><span className="fr-v">{scope(p.snoozeScope)}</span></Row>
      {(['DISMISS', 'SNOOZE'] as const).map((type) => {
        const what = t(type === 'DISMISS' ? 'act.dismiss' : 'act.snooze');
        const allowed = type === 'DISMISS' ? p.allowRemoteDismiss : p.allowRemoteSnooze;
        return (
          <Row key={type} icon="bell" label={t('web.p.remoteOf', { what })}>
            {allowed ? (
              <span className="fr-v">{t('web.p.allowed')}
                <Button size="sm" disabled={!s.online || busy} aria-label={t('web.revokeA11y', { what })} onClick={() => { void s.revokeConsent(alarm, type); }}>{t('web.revoke')}</Button>
              </span>
            ) : <span className="fr-v fr-stack"><span>{t('web.p.remoteNone')}</span><small>{t('web.onInApp')}</small></span>}
          </Row>
        );
      })}
    </>
  );
}

function Problem({ failure, onRetry }: { failure: Parameters<typeof loadProblemKey>[0]; onRetry(): void }) {
  const { t } = useI18n();
  return <p className="ed-muted" role="alert">{t(loadProblemKey(failure))} <Button size="sm" variant="text" onClick={onRetry}>{t('exp.retry')}</Button></p>;
}
