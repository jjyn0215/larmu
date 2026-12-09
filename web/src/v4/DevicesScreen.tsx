import { useRef, useState } from 'react';
import type { Device } from '../api';
import type { RouteDef } from '../app/routes';
import { deviceName } from '../devices/deviceName';
import { applyOf, useDevices, useRename, type DeviceWrite } from '../devices/useDevices';
import { loadProblemKey } from '../components/LoadProblem';
import {
  AlertDialog, Banner, Button, Dialog, Icon, IconButton, LimitRing, Field, Skeleton, StateBlock, Status, Switch, type IconName, type StatusTone,
} from '../ds';
import { useI18n } from '../i18n/I18nProvider';
import { siteBase } from '../i18n/languages';
import { useToast } from '../layout/Toaster';
import { useRingPanel } from '../ringing/useRingPanel';
import type { ApplyKind } from '../schedules/data';
import { RingSetupV4 } from './Ringing';
import './devices.css';

const TONE: Record<ApplyKind, StatusTone> = { saved: 'info', delivered: 'info', applied: 'ok', failed: 'danger', off: 'off', unknown: 'off' };
const ICON: Record<Device['platform'], IconName> = { ANDROID: 'phone', IOS: 'phone', DESKTOP: 'desktop', WEB: 'browser' };

/**
 * The devices in web v4 (docs/web-v4-plan.md V6, design/web-v4/b2 devices): the plan's numbers as rings (alarm devices, web
 * sign-ins), then this browser — its name and “이 브라우저에서 울리기” with a test ring and the switch (the three-step setup;
 * phone and tablet browsers get no ringing setting at all, plan 5.2), what ringing here rests on once it is on — then the
 * other devices: what each has applied and “다시 보내기” for a phone behind, receiving alarms, ringing in another browser and
 * stopping it, renaming, and signing it out (asked first). The logic is the old page's (devices/useDevices,
 * ringing/useRingPanel); every number comes from the server's list.
 */
export default function DevicesScreen({ route }: { route: RouteDef }) {
  const { t, lang } = useI18n();
  const d = useDevices();
  const r = useRingPanel(d.api, d.profile.userId, d.list.reload);
  const current = d.browsers.find((x) => x.current) ?? null;
  // Phones first (they receive alarms), then the other browsers.
  const others = [...d.phones, ...d.browsers.filter((x) => !x.current)];
  const signingOut = d.removing;

  return (
    <>
      <header className="mh">
        <h1 id="devices-title" tabIndex={-1}>{t(route.title)}</h1>
        {d.counted ? (
          <div className="mh-end meters">
            <LimitRing used={d.receiving} max={d.counted.alarmDeviceLimit} label={t('web.dev.alarmDevices')} />
            {d.counted.webSessionLimit != null ? <LimitRing used={d.browsers.length} max={d.counted.webSessionLimit} label={t('web.dev.webLogins')} /> : null}
          </div>
        ) : null}
      </header>

      <section className="sec" aria-labelledby="dv-here">
        <h2 className="sh" id="dv-here">{t('web.dev.thisBrowser')}</h2>
        <div className="here">
          <span className="li-ic big"><Icon name="browser" size={24} /></span>
          <span className="li-t">
            {current ? <strong>{deviceName(current, t)}</strong> : d.list.status === 'loading' ? <Skeleton width={160} height={16} /> : <strong>{t('dev.webName')}</strong>}
          </span>
          {current ? <IconButton icon="edit" label={t('web.dev.renameA11y', { name: deviceName(current, t) })} disabled={d.busy.has(current.deviceId)} onClick={() => d.setRenaming(current)} /> : null}
          {r.none === 'mobile' ? null : <HereRing r={r} />}
        </div>
        {r.unsent ? (
          <Banner tone="req" icon="wifiOff" role="alert" action={<Button size="sm" onClick={() => { void r.turnOff(); }}>{t('exp.retry')}</Button>}>{t('web.ring.offFailed')}</Banner>
        ) : null}
        {r.denied && !r.none ? (
          <Banner tone="req" icon="alert" role="status" action={<Button size="sm" onClick={() => r.setSetup('denied')}>{t('wr.howFix')}</Button>}>{t('wrs.deniedB').trim()}</Banner>
        ) : r.on && !r.none ? (
          <ul className="dv-state" aria-label={t('wrp.title')}>
            <li><Status tone="ok">{t('wrp.permOk')}</Status></li>
            <li>{r.sound === 'ok' ? <Status tone="ok">{t('wrp.soundOk')}</Status> : <Status tone="warn" icon="volume">{t('web.wrp.soundLocked')}</Status>}</li>
            <li><Status tone="info" icon="bell">{r.count === null ? t('web.loading') : t('wrp.count', { n: r.count })}</Status></li>
            {d.counted?.activeWebRingers != null && d.counted.webRingerLimit != null
              ? <li><Status tone="info" icon="browser">{t('wrl.count', { n: d.counted.activeWebRingers, max: d.counted.webRingerLimit })}</Status></li> : null}
          </ul>
        ) : null}
      </section>

      <section className="sec" aria-labelledby="dv-others">
        <h2 className="sh" id="dv-others">{t('web.dev.others')}{d.list.status === 'ok' ? <span className="count">{others.length}</span> : null}</h2>
        {d.list.status === 'loading' ? <RowsSkeleton />
          : d.list.status === 'error' ? <StateBlock kind="error" title={t(loadProblemKey(d.list.failure))} onRetry={d.list.reload} />
          : (
            <>
              {others.length ? (
                <ul className="li-list dv-list" aria-label={t('web.dev.others')}>
                  {others.map((x) => <DeviceRow key={x.deviceId} d={d} device={x} />)}
                </ul>
              ) : null}
              {d.phones.length === 0 ? (
                <div className="dv-none">
                  <span>{t('web.dev.noPhonesShort')}</span>
                  <a className="dv-link" href={`${siteBase(lang)}/support/`}>{t('web.site.android.link')}</a>
                </div>
              ) : null}
            </>
          )}
      </section>

      <Dialog open={d.limit !== null} role="alertdialog" onClose={() => d.setLimit(null)} title={d.limit !== null ? t('lim.devTitle', { n: d.limit }) : ''}
        description={t('lim.devRemoveBody')} actions={<Button variant="primary" onClick={() => d.setLimit(null)}>{t('common.ok')}</Button>} />
      <AlertDialog open={signingOut !== null} danger title={signingOut ? t('web.dev.signOutTitle', { name: deviceName(signingOut, t) }) : ''}
        description={t('web.dev.signOutBody')} cancelLabel={t('common.cancel')} confirmLabel={t('set.logout')}
        onCancel={() => d.setRemoving(null)} onConfirm={() => { if (signingOut) void d.remove(signingOut); }} />
      {d.renaming ? <RenameDialog device={d.renaming} onClose={() => d.setRenaming(null)} save={(name) => d.write(d.renaming!, { displayName: name })} /> : null}
      {r.setup ? <RingSetupV4 env={r.env} registration={r.registration} start={r.setup} onClose={() => r.setSetup(null)} checkStorage={r.checkStorage} onDone={r.done} /> : null}
    </>
  );
}

/** “이 브라우저에서 울리기”: a test ring (once it is on) and the switch; a browser that cannot ring says why instead. */
function HereRing({ r }: { r: ReturnType<typeof useRingPanel> }) {
  const { t } = useI18n();
  const toast = useToast();
  const [testing, setTesting] = useState(false);
  const test = async () => {
    setTesting(true);
    try {
      if (!(await r.env.audio.playTest())) toast.show(t('web.ring.soundFailed'));
    } finally {
      setTesting(false);
    }
  };
  return (
    <div className="here-ring">
      <span className="li-t">
        <strong id="dv-ring">{t('wrp.title')}</strong>
        <small>{r.none ? t(r.none === 'insecure' ? 'web.ring.insecureShort' : 'web.ring.unsupportedShort') : t('web.ring.subShort')}</small>
      </span>
      {r.none ? null : (
        <>
          <Button size="sm" icon="volume" disabled={!r.on || r.denied || testing} loading={testing} onClick={() => { void test(); }}>{t('web.dev.testRing')}</Button>
          <Switch checked={r.on && !r.denied} labelledBy="dv-ring" onChange={r.toggle} />
        </>
      )}
    </div>
  );
}

/**
 * Another device: its name and what it is (since when, for a name on the list twice), when it was last seen; a phone's apply
 * state with “다시 보내기” when it is behind and its receiving; a browser that rings with “울림 끄기”; rename and sign out.
 */
function DeviceRow({ d, device }: { d: ReturnType<typeof useDevices>; device: Device }) {
  const { t } = useI18n();
  const name = deviceName(device, t);
  const phone = device.platform !== 'WEB';
  const busy = d.busy.has(device.deviceId);
  const apply = phone ? applyOf(device, t) : null;
  return (
    <li className={phone && !device.alarmEnabled ? 'li is-off' : 'li'}>
      <span className="li-lead"><span className="li-ic"><Icon name={ICON[device.platform] ?? 'phone'} size={20} /></span></span>
      <span className="li-t">
        <strong>{name}</strong>
        <small>
          {phone && device.osVersion ? <span>{device.osVersion}</span> : null}
          {device.lastSeenAt ? <span>{t('web.wrl.seen', { when: d.f.ago(device.lastSeenAt) })}</span> : null}
          {d.sameNames.has(name) && device.createdAt ? <span>{t('dev.added', { date: d.addedOn(device.createdAt) })}</span> : null}
        </small>
      </span>
      <span className="li-r dv-r">
        {apply ? <Status tone={TONE[apply.kind]}>{apply.label ?? t(`st.${apply.kind}`)}</Status> : null}
        {phone && d.behind(device) ? (
          <Button size="sm" aria-label={t('web.dev.resyncA11y', { name })} disabled={d.resyncing.has(device.deviceId)} loading={d.resyncing.has(device.deviceId)}
            onClick={() => { void d.resend(device); }}>{t('st.resend')}</Button>
        ) : null}
        {!phone && device.ringerEnabled ? (
          <>
            <Status tone="info" icon="bell">{t('dev.ringerOn')}</Status>
            <Button size="sm" aria-label={t('dev.ringerOffA11y', { name })} disabled={busy} onClick={() => { void d.stopRinger(device); }}>{t('dev.ringerOff')}</Button>
          </>
        ) : null}
        {phone ? (
          <span className="dv-recv">
            <span aria-hidden="true">{t('web.col.receive')}</span>
            <Switch checked={device.alarmEnabled} label={t('dev.receiveA11y', { name })} disabled={busy} onChange={(v) => { void d.setReceive(device, v); }} />
          </span>
        ) : null}
        <IconButton icon="edit" label={t('web.dev.renameA11y', { name })} disabled={busy} onClick={() => d.setRenaming(device)} />
        <Button size="sm" aria-label={t('web.dev.signOutA11y', { name })} disabled={busy} onClick={() => d.setRemoving(device)}>{t('set.logout')}</Button>
      </span>
    </li>
  );
}

function RowsSkeleton() {
  const { t } = useI18n();
  return (
    <div className="sk" role="status">
      <span className="vh">{t('web.loading')}</span>
      {Array.from({ length: 2 }, (_, i) => (
        <div key={i} className="sk-row dv-sk" aria-hidden="true"><Skeleton width={44} height={44} radius="r" /><span className="sk-col"><Skeleton width="40%" height={16} /><Skeleton width="25%" height={12} /></span></div>
      ))}
    </div>
  );
}

/** A device's name (G3): the server's rule first; a name it refuses keeps the dialog with the rule. */
function RenameDialog({ device, onClose, save }: { device: Device; onClose(): void; save(name: string): Promise<DeviceWrite> }) {
  const { t } = useI18n();
  const input = useRef<HTMLInputElement>(null);
  const { value, change, invalid, saving, submit } = useRename(device, save, onClose, input);
  return (
    <Dialog open onClose={onClose} title={t('web.dev.nameTitle')} initialFocus={input}
      actions={<>
        <Button onClick={onClose}>{t('common.cancel')}</Button>
        <Button variant="primary" onClick={() => { void submit(); }} loading={saving} disabled={saving}>{t('common.save')}</Button>
      </>}>
      <form className="dv-name" onSubmit={(e) => { void submit(e); }} noValidate>
        <Field label={t('web.dev.nameLabel')} error={invalid ? t('web.dev.nameInvalid') : undefined}>
          {(ids) => (
            <input ref={input} id={ids.id} className="input" value={value} maxLength={80} autoComplete="off" placeholder={deviceName(device, t)}
              aria-describedby={ids.describedBy} aria-invalid={ids.invalid || undefined} onChange={(e) => change(e.target.value)} />
          )}
        </Field>
      </form>
    </Dialog>
  );
}
