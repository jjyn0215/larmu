import { useId, useState } from 'react';
import { newIdempotencyKey, type Alarm, type ApiClient, type Group } from '../api';
import { Button } from '../components/Button';
import { Dialog } from '../components/Dialog';
import { Switch } from '../components/Switch';
import { useT } from '../i18n/I18nProvider';
import { useToast } from '../layout/Toaster';
import { participationOf, type ParticipationActions } from '../participation/participation';
import { isOnline } from '../platform/online';
import { applySummary, useAlarmDevices } from '../schedules/data';
import type { Formats } from '../schedules/format';
import { StatusLine } from '../schedules/StatusLine';

/**
 * Group alarms and my part in them (design web.js alarmsTab): join/leave each alarm (W4; leaving ends my remote consents),
 * also while the alarm is paused (orchestrator decision 2026-10-23: leaving is the safe direction, joining needs no gate),
 * and whether my responses are shared with the group. Sharing on goes through the same explanation as the app; off is
 * immediate and hides past records from the group too.
 */
export function GroupAlarms({ api, group, alarms, f, part, onAlarm, onGroup, onReload }: {
  api: ApiClient; group: Group; alarms: readonly Alarm[]; f: Formats; part: ParticipationActions; onAlarm(a: Alarm): void; onGroup(g: Group): void;
  onReload(): void;
}) {
  const t = useT();
  const toast = useToast();
  const devices = useAlarmDevices(api, alarms.map((a) => a.definition.alarmId));
  const [asking, setAsking] = useState(false);
  const [sharing, setSharing] = useState(false);
  const shareId = useId();

  const setShare = async (on: boolean) => {
    if (!isOnline()) { toast.show(t('web.offlineWrite')); return; }
    setSharing(true);
    try {
      const r = await api.setSharing(group.groupId, { shareResponse: on, baseShareRevision: group.shareRevision }, newIdempotencyKey());
      if (r.ok) {
        onGroup({ ...group, shareResponse: r.value.shareResponse, shareRevision: r.value.shareRevision });
        toast.show(t(on ? 'share.onToast' : 'web.share.offToast'));
      } else if (r.status === 409) {
        // Changed on another device first: take the server's sharing and revision instead of failing again on every press.
        toast.show(t('web.shareConflict'));
        onReload();
      } else if (r.kind !== 'REAUTH') toast.show(t('web.saveFailed', { code: r.code }));
    } finally {
      setSharing(false);
    }
  };

  return (
    <div>
      {alarms.length === 0 ? <p className="muted">{t('grp.noAlarms')}</p> : (
        <ul className="resp-list">
          {alarms.map((a) => {
            const id = a.definition.alarmId;
            const list = devices.devices.get(id);
            const kind = applySummary(list);
            return (
              <li key={id} className="resp ga-row">
                <span className="tm thin tm-row">{f.wallTime(a.definition.schedule.localTime)}</span>
                {/* The name, its days, then its state under them (design/web-v3: time and switch on the two sides, the rest between);
                    an alarm turned off says so where the apply state would be (copy-diet §2). */}
                <div className="grow">
                  <div className="t1">{a.definition.title}</div>
                  <div className="t2">{f.days(a.definition.schedule.weekdays)}</div>
                  <div className="ga-state">
                    {!a.definition.schedule.enabled ? <StatusLine kind="off" />
                      : kind ? <StatusLine kind={kind} /> : <span className="muted small">{t(list ? 'web.noAlarmDevices' : 'web.loading')}</span>}
                  </div>
                </div>
                <Switch checked={participationOf(a).optedIn} disabled={part.busy.has(id)} aria-busy={part.busy.has(id) || undefined}
                  label={`${a.definition.title} ${t('sw.join')}`}
                  onChange={async (v) => { const u = await part.setJoined(a, v); if (u) { onAlarm(u); devices.refresh(id); } }} />
              </li>
            );
          })}
        </ul>
      )}
      <div className="opt mt">
        <div className="grow">
          <div className="t1" id={shareId}>{t('web.share.toggle')}</div>
        </div>
        <Switch checked={group.shareResponse} labelledBy={shareId} disabled={sharing}
          onChange={(v) => { if (v) setAsking(true); else void setShare(false); }} />
      </div>

      <Dialog open={asking} role="alertdialog" onClose={() => setAsking(false)} title={t('share.title', { name: group.name })}
        description={t('web.share.risk')}
        actions={<>
          <Button onClick={() => setAsking(false)}>{t('share.no')}</Button>
          <Button variant="primary" onClick={() => { setAsking(false); void setShare(true); }}>{t('share.yes')}</Button>
        </>} />
    </div>
  );
}
