import { useCallback, useRef, useState } from 'react';
import { newIdempotencyKey, type ApiClient } from '../api';
import { useT } from '../i18n/I18nProvider';
import { useToast } from '../layout/Toaster';
import { isOnline } from '../platform/online';

/**
 * “다시 보내기” (G12 `POST /devices/{id}/resync`): asks one own alarm device to re-read its alarms and report what it applied.
 * Online only. A press after no answer repeats the same write (same key); an answered one is done. Resolves true when the
 * caller should read the device states again (sent, or the device turned out not to be receiving).
 */
export function useResync(api: ApiClient) {
  const t = useT();
  const toast = useToast();
  const [busy, setBusy] = useState<ReadonlySet<string>>(new Set());
  const unanswered = useRef(new Map<string, string>());

  const resync = useCallback(async (deviceId: string, name: string): Promise<boolean> => {
    if (!isOnline()) { toast.show(t('web.offlineWrite')); return false; }
    const key = unanswered.current.get(deviceId) ?? newIdempotencyKey();
    setBusy((s) => new Set(s).add(deviceId));
    try {
      const r = await api.resyncDevice(deviceId, key);
      if (!r.ok && r.kind === 'BACKOFF' && r.status !== 429) unanswered.current.set(deviceId, key);
      else unanswered.current.delete(deviceId);
      if (r.ok) { toast.show(t('web.dev.resyncDone', { name })); return true; }
      if (r.status === 429) toast.show(t('web.dev.resyncLimit'));
      else if (r.status === 422) { toast.show(t('web.dev.resyncOff')); return true; }
      else if (r.status === 404) { toast.show(t('web.dev.gone')); return true; }
      else if (r.kind !== 'REAUTH') toast.show(t('web.saveFailed', { code: r.code }));
      return false;
    } finally {
      setBusy((s) => { const next = new Set(s); next.delete(deviceId); return next; });
    }
  }, [api, t, toast]);

  return { resync, busy };
}
