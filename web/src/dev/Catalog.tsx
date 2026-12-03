/**
 * Development-only component catalogue at /_catalog (not in production builds: the route is behind import.meta.env.DEV).
 * Shows every shared component on the web's light page for screenshots and manual keyboard/zoom checks. Demo rows below are
 * sample data, not product copy. `?peek=a2` opens the peek, `?dialog` the confirm dialog; the button switches language.
 */
import { useState } from 'react';
import type { RouteDef } from '../app/routes';
import { Button } from '../components/Button';
import { Dialog } from '../components/Dialog';
import { PeekProp, SidePeek } from '../components/SidePeek';
import { RoleMenu, type GroupRole } from '../components/RadioMenu';
import { Switch } from '../components/Switch';
import { Table, type Column } from '../components/Table';
import { useI18n } from '../i18n/I18nProvider';
import { RingStatus } from '../layout/RingStatus';
import type { BannerState } from '../layout/shellStatus';
import { useSearchParam } from '../router/router';
import { StatusLine } from '../schedules/StatusLine';
import { language, OPENABLE } from '../i18n/languages';

interface Row {
  id: string;
  time: string;
  name: string;
  sub: string;
  next: string;
  on: boolean;
  group: boolean;
}

const ROWS: Row[] = [
  { id: 'a1', time: '07:00', name: 'Morning run', sub: 'Weekdays', next: '07:00', on: true, group: false },
  { id: 'a2', time: '07:30', name: 'Family breakfast', sub: 'Family', next: '07:30', on: true, group: true },
  { id: 'a3', time: '09:30', name: 'Weekend lie-in', sub: 'Weekends', next: '—', on: false, group: false },
];

const STATES: BannerState[] = ['on', 'off', 'denied', 'mobile', 'tablet'];

export default function Catalog({ route }: { route: RouteDef }) {
  const { t, lang, setLang } = useI18n();
  // The next language to look at (drafts too, in the dev server).
  const next = OPENABLE[(OPENABLE.indexOf(lang) + 1) % OPENABLE.length];
  const [rows, setRows] = useState(ROWS);
  const [peek, setPeek] = useSearchParam('peek');
  const [dialog, setDialog] = useState(() => new URLSearchParams(window.location.search).has('dialog'));
  const [role, setRole] = useState<GroupRole>('member');
  const open = rows.find((r) => r.id === peek) ?? null;

  const toggle = (id: string, on: boolean) => setRows((rs) => rs.map((r) => (r.id === id ? { ...r, on } : r)));
  const columns: Column<Row>[] = [
    { key: 'time', header: t('web.col.time'), cell: (r) => <span className="tm thin">{r.time}</span> },
    { key: 'name', header: t('web.col.name'), rowHeader: true, cell: (r) => <><div className="nm">{r.name}</div><div className="sub">{r.sub}</div></> },
    { key: 'next', header: t('web.col.next'), cell: (r) => (r.on ? <span className="num">{r.next}</span> : <span className="muted" aria-hidden="true">—</span>) },
    { key: 'apply', header: t('web.col.apply'), cell: (r) => <StatusLine kind={r.group ? 'saved' : 'applied'} /> },
    { key: 'on', header: t('web.col.toggle'), cell: (r) => <Switch checked={r.on} onChange={(v) => toggle(r.id, v)} label={`${r.name} ${t(r.group ? 'sw.join' : 'sw.on')}`} /> },
    { key: 'open', header: t('web.col.open'), hideHeader: true, align: 'end',
      cell: (r) => <Button size="sm" icon="peek" aria-label={t('web.openA11y', { name: r.name })} onClick={() => setPeek(r.id)}>{t('web.open')}</Button> },
  ];

  return (
    <>
      <div className="web-head">
        <div>
          <h1 tabIndex={-1}>{t(route.title)} (catalogue)</h1>
          <p>{lang}</p>
        </div>
        <div className="head-acts">
          <Button size="sm" onClick={() => setLang(next)}>{language(next).native}</Button>
        </div>
      </div>

      <section className="panel glass" aria-label="Table">
        <Table caption={t('web.sched')} columns={columns} rows={rows} rowKey={(r) => r.id} selectedKey={peek} isDim={(r) => !r.on} />
      </section>

      <div className="web-cols2">
        <section className="panel glass" aria-labelledby="cat-controls">
          <h2 id="cat-controls">Controls</h2>
          {/* States are an icon and plain words in their column, never a pill (copy-diet §2). */}
          <div className="pv-stack">
            <StatusLine kind="saved" />
            <StatusLine kind="applied" />
            <StatusLine kind="failed" label="2 failed" />
            <StatusLine kind="off" />
            <span className="muted small">{t('badge.notJoined')}</span>
          </div>
          <p className="muted small" style={{ margin: '12px 0' }}>{t('role.title', { name: 'Mina' })}</p>
          <RoleMenu memberName="Mina" role={role} onSelect={(r) => (r === 'owner' ? setDialog(true) : setRole(r))} />
          <div style={{ marginTop: 12 }}>
            <Button variant="primary" onClick={() => setDialog(true)}>{t('own.give')}</Button>
          </div>
        </section>
        <section className="panel glass" aria-label="Banner states">
          {STATES.map((s) => <div key={s} style={{ marginBottom: 8 }}><RingStatus state={s} onFix={() => {}} /></div>)}
        </section>
      </div>

      {open ? (
        <SidePeek label={t('web.peekA11y')} title={open.name} meta={open.group ? 'Family' : t('badge.personal')} focusKey={open.id}
          onClose={() => setPeek(null)} footer={<><span className="small">{t('web.saveHint', { rev: 43 })}</span><Button variant="primary">{t('common.save')}</Button></>}>
          <PeekProp icon="clock" label={t('web.p.time')}><span className="num">{open.time}</span></PeekProp>
          <PeekProp icon="users" label={t(open.group ? 'sw.join' : 'sw.on')}>
            <Switch checked={open.on} onChange={(v) => toggle(open.id, v)} label={`${open.name} ${t(open.group ? 'sw.join' : 'sw.on')}`} />
          </PeekProp>
          <PeekProp icon="shield" label={t('scope.dismiss')}><span>{t('web.readOnly')}</span></PeekProp>
        </SidePeek>
      ) : null}

      <Dialog open={dialog} onClose={() => setDialog(false)} role="alertdialog" title={t('own.transferTo', { name: 'Mina' })}
        description={t('own.transferToBody', { name: 'Mina' })}
        actions={<><Button onClick={() => setDialog(false)}>{t('common.cancel')}</Button><Button variant="primary" onClick={() => { setRole('owner'); setDialog(false); }}>{t('own.give')}</Button></>} />
    </>
  );
}
