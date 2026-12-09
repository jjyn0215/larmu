import { useRef } from 'react';
import type { Device } from '../api';
import type { RouteDef } from '../app/routes';
import { Button, IconButton } from '../components/Button';
import { Dialog } from '../components/Dialog';
import { Icon } from '../components/Icon';
import { LoadProblem } from '../components/LoadProblem';
import { Switch } from '../components/Switch';
import { Table } from '../components/Table';
import { useI18n } from '../i18n/I18nProvider';
import { StatusLine } from '../schedules/StatusLine';
import { RingPanel } from '../ringing/RingPanel';
import { deviceName } from './deviceName';
import { applyOf, useDevices, useRename, type DeviceWrite } from './useDevices';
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
  const {
    api, profile, f, list, phones, browsers, counted, receiving, busy, resyncing, limit, setLimit, renaming, setRenaming, removing, setRemoving,
    write, remove, setReceive, stopRinger, resend, behind, sameNames, addedOn,
  } = useDevices();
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
              return (
                <span className="pv-row">
                  <StatusLine kind={kind} label={label} />
                  {behind(d) ? (
                    <Button size="sm" aria-label={t('web.dev.resyncA11y', { name: deviceName(d, t) })} disabled={resyncing.has(d.deviceId)}
                      aria-busy={resyncing.has(d.deviceId) || undefined}
                      onClick={() => { void resend(d); }}>{t('st.resend')}</Button>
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

function RenameDialog({ device, onClose, save }: { device: Device; onClose(): void; save(name: string): Promise<DeviceWrite> }) {
  const { t } = useI18n();
  const input = useRef<HTMLInputElement>(null);
  const { value, change, invalid, saving, submit } = useRename(device, save, onClose, input);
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
          onChange={(e) => change(e.target.value)} />
        {invalid ? <p id="dev-name-help" className="notice-line problem" role="alert">{t('web.dev.nameInvalid')}</p> : null}
      </form>
    </Dialog>
  );
}
