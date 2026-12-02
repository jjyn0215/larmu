import { useMemo, useRef, useState, type FormEvent } from 'react';
import { newIdempotencyKey, type Device, type DeviceListAnswer } from '../api';
import type { RouteDef } from '../app/routes';
import { Button, IconButton } from '../components/Button';
import { Dialog } from '../components/Dialog';
import { Icon } from '../components/Icon';
import { LoadProblem } from '../components/LoadProblem';
import { Switch } from '../components/Switch';
import { Table } from '../components/Table';
import { useI18n } from '../i18n/I18nProvider';
import { useToast } from '../layout/Toaster';
import { isOnline } from '../platform/online';
import { useLoad, type ApplyKind } from '../schedules/data';
import { makeFormats } from '../schedules/format';
import { StatusLine } from '../schedules/StatusLine';
import { useRingingEnv } from '../ringing/env';
import { RingPanel } from '../ringing/RingPanel';
import { useProfile, useSession } from '../session/SessionProvider';
import { deviceName, validDeviceName } from './deviceName';
import { useResync } from './useResync';
import { siteBase } from '../i18n/languages';

/**
 * W5 devices (design web.js devicesPage): my devices with receiving, apply state (G1 summary) and last seen. Browser rows are
 * helpers that never count toward the plan's alarm devices (W-D7, S1-d: free 3); this session's row says “이 브라우저” and
 * whether it rings here, another browser's row whether the server has it ringing (“울림 끄기” stops it). A phone's receiving
 * is turned on or off here as in the design (decision 2026-10-23: D9 is about per-alarm consent, not device receiving); one
 * past the limit gets the limit dialog (422 DEVICE_LIMIT_EXCEEDED, nothing is taken out automatically). Names (G3) can be
 * changed; a phone with alarms not applied gets “다시 보내기” (G12). Another device can be removed (signed out there, confirmed
 * first); names on the list more than once say since when (2026-12-02 devices cleanup). Writes are online-only. Every number comes from the
 * server's list: until it has answered, the lines with a number wait (no empty `{n}`, no “0대”).
 */
export default function DevicesPage({ route }: { route: RouteDef }) {
  const { t, lang } = useI18n();
  const { api } = useSession();
  const profile = useProfile();
  const toast = useToast();
  const f = useMemo(() => makeFormats(t, lang, profile), [t, lang, profile]);
  const list = useLoad(() => api.devices(), [api]);
  const [local, setLocal] = useState<Map<string, Device>>(new Map());
  const rows = useMemo(() => (list.status === 'ok' ? list.value.devices.map((d) => local.get(d.deviceId) ?? d) : []), [list, local]);
  /** The alarm-device limit the dialog is about: from GET /devices (S1-d: the plan's, 3 for free). */
  const [limit, setLimit] = useState<number | null>(null);
  const [renaming, setRenaming] = useState<Device | null>(null);
  const [removing, setRemoving] = useState<Device | null>(null);
  const [busy, setBusy] = useState<ReadonlySet<string>>(new Set());
  const { resync, busy: resyncing } = useResync(api);
  const env = useRingingEnv();
  const registration = useMemo(() => env.registration(api), [env, api]);
  /** S1-d: stop another browser's ringing from here (its row says “보조 울림 켜짐”). */
  const stopRinger = async (d: Device) => {
    if (!isOnline()) { toast.show(t('web.offlineWrite')); return; }
    setBusy((b) => new Set(b).add(d.deviceId));
    try {
      const r = await registration.turnOff(d.deviceId);
      if (r.ok) toast.show(t('dev.ringerOffToast', { name: deviceName(d, t) }));
      else toast.show(t('web.saveFailed', { code: r.code }));
      list.reload();
    } finally {
      setBusy((b) => { const next = new Set(b); next.delete(d.deviceId); return next; });
    }
  };
  /** One key per write until it gets an answer (a press after no answer repeats the same write). */
  const keys = useRef(new Map<string, string>());

  const reload = () => { setLocal(new Map()); list.reload(); };
  const write = async (d: Device, body: { alarmEnabled?: boolean; displayName?: string }): Promise<Device | 'invalid' | 'limit' | null> => {
    if (!isOnline()) { toast.show(t('web.offlineWrite')); return null; }
    const sig = JSON.stringify([d.deviceId, body]);
    const key = keys.current.get(sig) ?? newIdempotencyKey();
    keys.current.set(sig, key);
    setBusy((s) => new Set(s).add(d.deviceId));
    try {
      const r = await api.updateDevice(d.deviceId, body, key);
      if (r.ok || r.kind !== 'BACKOFF') keys.current.delete(sig);
      if (r.ok) {
        // The PATCH answer has no G1 counts (only GET /devices does): keep the ones the list showed.
        const next = { ...r.value, pendingAlarms: r.value.pendingAlarms ?? d.pendingAlarms, failedAlarms: r.value.failedAlarms ?? d.failedAlarms };
        setLocal((m) => new Map(m).set(d.deviceId, next));
        return next;
      }
      if (r.code === 'INVALID_DEVICE_NAME') return 'invalid';
      if (r.code === 'DEVICE_LIMIT_EXCEEDED') return 'limit';
      if (r.status === 404) { toast.show(t('web.dev.gone')); reload(); }
      else if (r.kind !== 'REAUTH') toast.show(t('web.saveFailed', { code: r.code }));
      return null;
    } finally {
      setBusy((s) => { const next = new Set(s); next.delete(d.deviceId); return next; });
    }
  };

  /**
   * Another device off the list (DELETE /devices/{id}, confirmed first): signed out there, no longer counted. Never this
   * browser (it signs out from the account menu). Already gone (404) reloads the list.
   */
  const remove = async (d: Device) => {
    setRemoving(null);
    if (!isOnline()) { toast.show(t('web.offlineWrite')); return; }
    const sig = JSON.stringify([d.deviceId, 'remove']);
    const key = keys.current.get(sig) ?? newIdempotencyKey();
    keys.current.set(sig, key);
    setBusy((s) => new Set(s).add(d.deviceId));
    try {
      const r = await api.deleteDevice(d.deviceId, key);
      if (r.ok || r.kind !== 'BACKOFF') keys.current.delete(sig);
      if (r.ok) toast.show(t('dev.removedToast', { name: deviceName(d, t) }));
      else if (r.status === 404) toast.show(t('web.dev.gone'));
      else if (r.kind !== 'REAUTH') toast.show(t('web.saveFailed', { code: r.code }));
      reload();
    } finally {
      setBusy((s) => { const next = new Set(s); next.delete(d.deviceId); return next; });
    }
  };

  /** The last list the server gave (kept while a reload fails), for its limits. */
  const lastList = useRef<DeviceListAnswer | null>(null);
  if (list.status === 'ok') lastList.current = list.value;
  const counted = lastList.current;
  const receiving = rows.filter((d) => d.platform !== 'WEB' && d.alarmEnabled).length;
  /** The limit dialog with the plan's number; without a list yet (nothing to say a number from) its body alone. */
  const showLimit = () => {
    if (counted) setLimit(counted.alarmDeviceLimit);
    else toast.show(t('lim.devRemoveBody'));
    list.reload();
  };
  const setReceive = async (d: Device, on: boolean) => {
    if (!isOnline()) { toast.show(t('web.offlineWrite')); return; }
    // The list already holds the limit: say so without asking (the server would answer 422 the same way).
    if (on && counted && receiving >= counted.alarmDeviceLimit) { showLimit(); return; } // the list may be out of date
    const done = await write(d, { alarmEnabled: on });
    if (done === 'limit') { showLimit(); return; }
    if (!done || done === 'invalid') return;
    toast.show(t(on ? 'web.dev.onToast' : 'dev.offToast', { name: deviceName(done, t) }));
    list.reload();
  };
  const phones = rows.filter((d) => d.platform !== 'WEB');
  const browsers = rows.filter((d) => d.platform === 'WEB');
  /** Names on the list more than once (one phone's earlier installation, a second build): those rows say since when. */
  const sameNames = useMemo(() => {
    const counts = new Map<string, number>();
    rows.forEach((d) => { const n = deviceName(d, t); counts.set(n, (counts.get(n) ?? 0) + 1); });
    return new Set([...counts].filter(([, n]) => n > 1).map(([name]) => name));
  }, [rows, t]);
  const addedOn = (iso: string) => { const day = f.today(Date.parse(iso)); return f.relativeDay(day, f.today()) ?? f.dayLabel(day); };
  /** Name, what it is (and since when, for a shared name), its rename button and, for another device, its remove button. */
  const deviceCell = (d: Device) => {
    const name = deviceName(d, t);
    return (
      <div className="mcell dev-cell">
        <Icon name={d.platform === 'WEB' ? 'globe' : 'phone'} size={22} />
        <div className="grow">
          <div className="nm">{name}{d.platform === 'WEB' && d.current ? <span className="here">{t('web.thisBrowser')}</span> : null}</div>
          {/* A phone's system (its app version waits for a detail view); a browser's limit is said once, by the ringing panel above. */}
          {d.platform !== 'WEB' && d.osVersion ? <div className="sub">{d.osVersion}</div> : null}
          {sameNames.has(name) && d.createdAt ? <div className="sub">{t('dev.added', { date: addedOn(d.createdAt) })}</div> : null}
        </div>
        <IconButton icon="edit" label={t('web.dev.renameA11y', { name })} disabled={busy.has(d.deviceId)} onClick={() => setRenaming(d)} />
        {!d.current ? <IconButton icon="trash" label={t('dev.removeA11y', { name })} disabled={busy.has(d.deviceId)} onClick={() => setRemoving(d)} /> : null}
      </div>
    );
  };
  const seen = { key: 'seen', header: t('web.col.seen'), className: 'nw', cell: (d: Device) => (d.lastSeenAt ? f.ago(d.lastSeenAt) : <span aria-hidden="true">—</span>) };
  const failedList = list.status === 'loading' ? <p className="muted" role="status">{t('web.loading')}</p>
    : list.status === 'error' ? <LoadProblem failure={list.failure} onRetry={list.reload} />
    : null;

  return (
    <>
      <div className="web-head">
        <div>
          <h1 tabIndex={-1}>{t(route.title)}</h1>
        </div>
      </div>
      {/* Two groups (design/web-v2 기기·울림 설정): the phones that receive alarms, with the plan's limit; then the browsers, with
          this browser's backup ringing first. */}
      <section className="panel glass dev-group" aria-labelledby="dev-phones">
        <div className="sec-head">
          <h2 id="dev-phones">{t('web.dev.alarmDevices')}</h2>
          {counted ? <span className="muted small num">{receiving}/{counted.alarmDeviceLimit}</span> : null}
        </div>
        {failedList ?? (phones.length === 0 ? (
          <div className="empty-state">
            <p>{t('web.dev.noPhonesShort')}</p>
            <a className="btn btn-glass" href={`${siteBase(lang)}/support/`}>{t('web.site.android.link')}</a>
          </div>
        ) : (
          <Table caption={t('web.dev.alarmDevices')} rows={phones} rowKey={(d) => d.deviceId} className="dev-tbl" columns={[
            { key: 'device', header: t('web.col.device'), rowHeader: true, cell: deviceCell },
            { key: 'receive', header: t('web.col.receive'), className: 'nw', cell: (d) => (
              <Switch checked={d.alarmEnabled} label={t('dev.receiveA11y', { name: deviceName(d, t) })} disabled={busy.has(d.deviceId)}
                aria-busy={busy.has(d.deviceId) || undefined} onChange={(v) => { void setReceive(d, v); }} />) },
            { key: 'apply', header: t('web.col.apply'), cell: (d) => {
              const { kind, label } = applyOf(d, t);
              const behind = d.alarmEnabled && ((d.failedAlarms ?? 0) > 0 || (d.pendingAlarms ?? 0) > 0);
              return (
                <span className="pv-row">
                  <StatusLine kind={kind} label={label} />
                  {behind ? (
                    <Button size="sm" aria-label={t('web.dev.resyncA11y', { name: deviceName(d, t) })} disabled={resyncing.has(d.deviceId)}
                      aria-busy={resyncing.has(d.deviceId) || undefined}
                      onClick={async () => { if (await resync(d.deviceId, deviceName(d, t))) list.reload(); }}>{t('st.resend')}</Button>
                  ) : null}
                </span>
              );
            } },
            seen,
          ]} />
        ))}
      </section>

      <section className="panel glass dev-group mt" aria-labelledby="dev-browsers">
        <div className="sec-head">
          <h2 id="dev-browsers">{t('web.dev.browsers')}</h2>
        </div>
        <RingPanel api={api} userId={profile.userId} onRegistrationChanged={list.reload}
          ringers={counted?.activeWebRingers != null && counted.webRingerLimit != null ? { n: counted.activeWebRingers, max: counted.webRingerLimit } : undefined} />
        {/* Loading or failed: said once, in the first group. */}
        {list.status !== 'ok' ? null : (
          <Table caption={t('web.dev.browsers')} rows={browsers} rowKey={(d) => d.deviceId} className="dev-tbl" columns={[
            { key: 'device', header: t('web.col.device'), rowHeader: true, cell: deviceCell },
            { key: 'ringer', header: t('web.col.ringer'), cell: (d) => (!d.ringerEnabled ? <span className="muted small">{t('badge.off')}</span> : (
              <span className="pv-row">
                <span className="small">{t('dev.ringerOn')}</span>
                {!d.current ? (
                  <Button size="sm" aria-label={t('dev.ringerOffA11y', { name: deviceName(d, t) })} disabled={busy.has(d.deviceId)}
                    onClick={() => { void stopRinger(d); }}>{t('dev.ringerOff')}</Button>
                ) : null}
              </span>
            )) },
            seen,
          ]} />
        )}
      </section>

      <Dialog open={limit !== null} role="alertdialog" onClose={() => setLimit(null)} title={limit !== null ? t('lim.devTitle', { n: limit }) : ''}
        description={t('lim.devRemoveBody')}
        actions={<Button variant="primary" onClick={() => setLimit(null)}>{t('common.ok')}</Button>} />
      <Dialog open={removing !== null} role="alertdialog" onClose={() => setRemoving(null)} title={t('dev.removeTitle')}
        description={removing ? t('dev.removeBody', { name: deviceName(removing, t) }) : ''}
        actions={<>
          <Button onClick={() => setRemoving(null)}>{t('common.cancel')}</Button>
          <Button variant="danger" onClick={() => { if (removing) void remove(removing); }}>{t('dev.remove')}</Button>
        </>} />
      {renaming ? <RenameDialog device={renaming} onClose={() => setRenaming(null)} save={(name) => write(renaming, { displayName: name })} /> : null}
    </>
  );
}

/** G1 summary of one device (`pendingAlarms`/`failedAlarms`); never more than the server knows. */
function applyOf(d: Device, t: (k: 'dev.failedN' | 'web.dev.pendingN', p: { n: number }) => string): { kind: ApplyKind; label?: string } {
  if (!d.alarmEnabled) return { kind: 'off' };
  if (d.failedAlarms == null || d.pendingAlarms == null) return { kind: 'unknown' };
  if (d.failedAlarms > 0) return { kind: 'failed', label: t('dev.failedN', { n: d.failedAlarms }) };
  if (d.pendingAlarms > 0) return { kind: 'saved', label: t('web.dev.pendingN', { n: d.pendingAlarms }) };
  return { kind: 'applied' };
}

function RenameDialog({ device, onClose, save }: { device: Device; onClose(): void; save(name: string): Promise<Device | 'invalid' | 'limit' | null> }) {
  const { t } = useI18n();
  const toast = useToast();
  const [value, setValue] = useState(device.displayName ?? '');
  const [invalid, setInvalid] = useState(false);
  const [saving, setSaving] = useState(false);
  const input = useRef<HTMLInputElement>(null);
  const submit = async (e?: FormEvent) => {
    e?.preventDefault();
    const name = validDeviceName(value);
    if (!name) { setInvalid(true); input.current?.focus(); return; }
    if (name === device.displayName) { onClose(); return; }
    setSaving(true);
    try {
      const done = await save(name);
      if (done === 'invalid') { setInvalid(true); input.current?.focus(); return; }
      if (done && done !== 'limit') { toast.show(t('web.dev.renamed', { name })); onClose(); }
    } finally {
      setSaving(false);
    }
  };
  return (
    <Dialog open onClose={onClose} title={t('web.dev.nameTitle')} initialFocus={input}
      actions={<>
        <Button onClick={onClose}>{t('common.cancel')}</Button>
        <Button variant="primary" onClick={() => { void submit(); }} disabled={saving} aria-busy={saving || undefined}>{t('common.save')}</Button>
      </>}>
      <form className="dev-name" onSubmit={(e) => { void submit(e); }} noValidate>
        <label className="small" htmlFor="dev-name-input">{t('web.dev.nameLabel')}</label>
        <input ref={input} id="dev-name-input" className="field" value={value} maxLength={80} autoComplete="off" placeholder={deviceName(device, t)}
          aria-invalid={invalid || undefined} aria-describedby={invalid ? 'dev-name-help' : undefined}
          onChange={(e) => { setValue(e.target.value); setInvalid(false); }} />
        {invalid ? <p id="dev-name-help" className="notice-line problem" role="alert">{t('web.dev.nameInvalid')}</p> : null}
      </form>
    </Dialog>
  );
}
