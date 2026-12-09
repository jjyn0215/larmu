import { useMemo, useRef, useState, type FormEvent, type RefObject } from 'react';
import { newIdempotencyKey, type Device, type DeviceListAnswer } from '../api';
import { useI18n } from '../i18n/I18nProvider';
import { useToast } from '../layout/Toaster';
import { isOnline } from '../platform/online';
import { useRingingEnv } from '../ringing/env';
import { useLoad, type ApplyKind } from '../schedules/data';
import { makeFormats } from '../schedules/format';
import { useProfile, useSession } from '../session/SessionProvider';
import { deviceName, validDeviceName } from './deviceName';
import { useResync } from './useResync';

/** A device write's outcome: the device as saved, the name the server refused, one past the plan's limit, or nothing (said). */
export type DeviceWrite = Device | 'invalid' | 'limit' | null;

/**
 * The devices page's logic (W5, shared by the old page and v4): my devices from the server with this page's writes on top,
 * receiving on and off with the plan's limit (422 DEVICE_LIMIT_EXCEEDED, or before sending when the list is already full),
 * renaming (G3), removing another device (signed out there, confirmed first, never this browser), stopping another browser's
 * ringing (S1-d), resending to a phone behind (G12), and which names are on the list more than once. Writes are online-only
 * and keep one key until answered. Every number comes from the server's list (`counted`: the last list it gave).
 */
export function useDevices() {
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
  const write = async (d: Device, body: { alarmEnabled?: boolean; displayName?: string }): Promise<DeviceWrite> => {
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
   * browser (it signs out from the account menu). Already gone (404) reloads the list. Resolves when the list was read again.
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
  /** “다시 보내기” for one phone; the list is read again when the device states may have changed. */
  const resend = async (d: Device) => { if (await resync(d.deviceId, deviceName(d, t))) list.reload(); };
  const phones = rows.filter((d) => d.platform !== 'WEB');
  const browsers = rows.filter((d) => d.platform === 'WEB');
  /** Names on the list more than once (one phone's earlier installation, a second build): those rows say since when. */
  const sameNames = useMemo(() => {
    const counts = new Map<string, number>();
    rows.forEach((d) => { const n = deviceName(d, t); counts.set(n, (counts.get(n) ?? 0) + 1); });
    return new Set([...counts].filter(([, n]) => n > 1).map(([name]) => name));
  }, [rows, t]);
  const addedOn = (iso: string) => { const day = f.today(Date.parse(iso)); return f.relativeDay(day, f.today()) ?? f.dayLabel(day); };
  /** A phone behind on its alarms (failed or still on the way) while receiving: it gets “다시 보내기”. */
  const behind = (d: Device) => d.alarmEnabled && ((d.failedAlarms ?? 0) > 0 || (d.pendingAlarms ?? 0) > 0);

  return {
    api, profile, f, list, rows, phones, browsers, counted, receiving, busy, resyncing,
    limit, setLimit, renaming, setRenaming, removing, setRemoving,
    write, remove, setReceive, stopRinger, resend, behind, sameNames, addedOn,
  };
}

/** G1 summary of one device (`pendingAlarms`/`failedAlarms`); never more than the server knows. */
export function applyOf(d: Device, t: (k: 'dev.failedN' | 'web.dev.pendingN', p: { n: number }) => string): { kind: ApplyKind; label?: string } {
  if (!d.alarmEnabled) return { kind: 'off' };
  if (d.failedAlarms == null || d.pendingAlarms == null) return { kind: 'unknown' };
  if (d.failedAlarms > 0) return { kind: 'failed', label: t('dev.failedN', { n: d.failedAlarms }) };
  if (d.pendingAlarms > 0) return { kind: 'saved', label: t('web.dev.pendingN', { n: d.pendingAlarms }) };
  return { kind: 'applied' };
}

/**
 * The rename dialog's logic (G3): the server's rule checked first (trimmed, 1–40 code points, no control characters), the
 * same name closes without a write, a name the server refused keeps the dialog with the rule. [input] gets focus back.
 */
export function useRename(device: Device, save: (name: string) => Promise<DeviceWrite>, onClose: () => void, input: RefObject<HTMLInputElement | null>) {
  const { t } = useI18n();
  const toast = useToast();
  const [value, setValue] = useState(device.displayName ?? '');
  const [invalid, setInvalid] = useState(false);
  const [saving, setSaving] = useState(false);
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
  const change = (next: string) => { setValue(next); setInvalid(false); };
  return { value, change, invalid, saving, submit };
}
