import { useId, useRef } from 'react';
import type { Alarm, ApiClient, Group } from '../api';
import { Button } from '../components/Button';
import { Dialog } from '../components/Dialog';
import { LoadProblem } from '../components/LoadProblem';
import { RoleMenu, type GroupRole } from '../components/RadioMenu';
import { Table } from '../components/Table';
import { useT } from '../i18n/I18nProvider';
import { useToast } from '../layout/Toaster';
import { joined } from '../participation/participation';
import type { Formats } from '../schedules/format';
import { Orb } from './Orb';
import { useInvites, useLeaveGroup, useMemberRoles, type Detail, type Member } from './useGroup';

export { INVITE_DEFAULT_USES, INVITE_ORIGIN, INVITE_TTL_HOURS, MEMBERS_PER_GROUP, inviteLink } from './useGroup';

const lower = (r: string) => r.toLowerCase() as GroupRole;

/**
 * Members & roles (design web.js membersTab): roles are schedule rights, not remote-control consent. The owner changes
 * others' roles from a menu; choosing “owner” asks in an alertdialog and then hands it over at once (D1, no request/accept).
 * Other members' participation is not shown (D6). Owners and admins make and revoke invite links. Last, leaving the group —
 * or, for an owner alone in it, deleting it (PRD rev 13); [onGone]: it is no longer mine to show.
 */
export function GroupMembers({ api, group, detail, alarms, me, f, onDetail, onReload, onGone }: {
  api: ApiClient; group: Group; detail: Detail; alarms: readonly Alarm[]; me: string; f: Formats; onDetail(d: Detail): void; onReload(): void;
  onGone(): void;
}) {
  const t = useT();
  const owner = group.role === 'OWNER';
  const { setRole, busy, transfer, setTransfer, confirmTransfer } = useMemberRoles(api, group, detail, onDetail, onReload);

  const joinedCount = alarms.filter(joined).length;
  return (
    <div>
      {/* Inviting first (design/web-v2 문제 7: it sat under the members and the rules), then the members, then the notes. */}
      {group.role !== 'MEMBER' && !group.archived ? <Invites api={api} group={group} memberCount={detail.members.length} f={f} /> : null}
      <Table caption={t('web.gt.members')} rows={detail.members} rowKey={(m) => m.userId} columns={[
        { key: 'member', header: t('web.mc.member'), rowHeader: true, cell: (m) => (
          <span className="mcell"><Orb color={group.color} groupId={group.groupId} size={30} text={Array.from(m.displayName)[0] ?? ''} />
            <span>{m.displayName}{m.userId === me ? ` ${t('common.meTag')}` : ''}</span></span>
        ) },
        { key: 'role', header: t('web.mc.role'), cell: (m) => (owner && m.userId !== me
          ? <RoleMenu memberName={m.displayName} role={lower(m.role)} disabled={busy}
              onSelect={(r) => { if (r === lower(m.role)) return; if (r === 'owner') setTransfer(m); else void setRole(m, r); }} />
          : <span>{t(`role.${lower(m.role)}`)}</span>) },
        // D6: whether others take part is theirs to tell; only my own count is shown.
        { key: 'joined', header: t('web.mc.joined'), cell: (m) => (m.userId === me ? <span className="num">{joinedCount}/{alarms.length}</span> : <span aria-hidden="true">—</span>) },
      ]} />
      {/* web-simple: no notes under the table. An ownership change says what it does in its own dialog before it happens. */}
      <LeaveGroup key={group.groupId} api={api} group={group} members={detail.members} me={me} onDetail={onDetail} onReload={onReload} onGone={onGone} />

      <Dialog open={transfer !== null} role="alertdialog" onClose={() => setTransfer(null)}
        title={transfer ? t('own.transferTo', { name: transfer.displayName }) : ''} description={transfer ? t('web.own.transferShort') : ''}
        actions={<>
          <Button onClick={() => setTransfer(null)}>{t('common.cancel')}</Button>
          <Button variant="primary" disabled={busy} onClick={confirmTransfer}>{t('own.give')}</Button>
        </>} />
    </div>
  );
}

/** Invite links (design sheets.js inviteLink, on the web as a panel): a new link is shown once (only its hash is kept). */
function Invites({ api, group, memberCount, f }: { api: ApiClient; group: Group; memberCount: number; f: Formats }) {
  const t = useT();
  const toast = useToast();
  const { list, fresh, freshId, busy, seats, uses, setUses, create, revoke, now } = useInvites(api, group, memberCount);
  const linkRef = useRef<HTMLInputElement>(null);
  const usesId = useId();
  const copy = async () => {
    if (!fresh) return;
    try {
      await navigator.clipboard.writeText(fresh);
      toast.show(t('il.copied'));
    } catch {
      linkRef.current?.select();
      toast.show(t('web.inv.copyFailed'));
    }
  };
  const when = (iso: string) => `${f.dayLabel(f.today(Date.parse(iso)))} ${f.instantTime(iso)}`;

  return (
    <section className="invites invites-top" aria-labelledby="inv-h">
      {/* The action on the heading's line; the new link with its copy button; the links so far; the rules last. */}
      <div className="sec-head">
        <h3 id="inv-h">{t('il.title')}</h3>
        {seats === 0 ? null : (
          <div className="inv-make">
            <label className="inv-uses" htmlFor={usesId}>
              <span className="small">{t('web.inv.uses')}</span>
              <select id={usesId} className="field sm" value={uses} onChange={(e) => setUses(Number(e.target.value))}>
                {Array.from({ length: seats }, (_, i) => i + 1).map((n) => <option key={n} value={n}>{t('web.inv.usesN', { n })}</option>)}
              </select>
            </label>
            <Button variant="primary" icon="link" onClick={() => { void create(); }} disabled={busy} aria-busy={busy || undefined}>{t('web.inv.create')}</Button>
          </div>
        )}
      </div>
      {seats === 0 ? <p className="notice-line" role="status">{t('web.inv.noSeats')}</p> : null}
      {fresh ? (
        <div className="link-box glass" role="status">
          <p className="small">{t('web.inv.freshShort')}</p>
          <div className="pv-row">
            <input ref={linkRef} className="field sm link-field" readOnly value={fresh} aria-label={t('web.inv.linkA11y')} onFocus={(e) => e.target.select()} />
            <Button size="sm" onClick={() => { void copy(); }}>{t('il.copy')}</Button>
          </div>
        </div>
      ) : null}
      {list.status === 'ok' ? (
        list.value.length === 0 ? <p className="muted small mt">{t('web.inv.none')}</p> : (
          <ul className="inv-list">
            {list.value.map((inv) => {
              const expired = Date.parse(inv.expiresAt) <= now;
              const created = when(inv.createdAt);
              return (
                <li key={inv.inviteId} className="inv-row">
                  {/* When it was made (the one just made says so), then its end and who made it; the state on its own (copy-diet §2:
                      a plain status column, no badge). Mine only by the id just made here: a name is not who (two members may share
                      one, Codex L4), so other links say the name the server gave, mine included. */}
                  <span className="grow small inv-info">
                    <span className={inv.inviteId === freshId ? 'inv-fresh' : undefined}>{inv.inviteId === freshId ? t('web.inv.fresh') : t('web.inv.made', { created })}</span>
                    <span className="muted">{t('web.inv.expires', { expires: when(inv.expiresAt) })}</span>
                    {inv.creatorDisplayName && inv.inviteId !== freshId ? <span className="muted">{t('web.inv.by', { name: inv.creatorDisplayName })}</span> : null}
                  </span>
                  <span className="small inv-state">
                    {inv.revoked ? t('web.inv.revokedTag') : expired ? t('web.inv.expiredTag') : t('web.inv.usedOf', { used: inv.usedCount, max: inv.maxUses })}
                  </span>
                  {!inv.revoked && !expired
                    ? <Button size="sm" variant="text" aria-label={t('web.inv.revokeA11y', { created })} onClick={() => { void revoke(inv); }}>{t('il.revoke')}</Button> : null}
                </li>
              );
            })}
          </ul>
        )
      ) : list.status === 'error' ? <LoadProblem className="mt" failure={list.failure} onRetry={list.reload} />
        : <p className="muted small mt">{t('web.loading')}</p>}
    </section>
  );
}

/**
 * 그룹 나가기 / 그룹 삭제 (PRD rev 13, the app's GroupScreen): a member leaves after one question. An owner hands the group on —
 * to the one the succession preview names (picked first) or another member — and closes it only when the preview names no one
 * (“넘기지 않음”); the server refuses closing while someone can take over (422 ARCHIVE_NOT_ALLOWED) or a pick who left
 * (SUCCESSOR_NOT_AVAILABLE) — then the group is read again first and the choice made again from who is in it now (review H3):
 * alone now, the dialog closes and 그룹 삭제 shows. An owner alone deletes it instead. What is sent is what the dialog shows.
 */
function LeaveGroup({ api, group, members, me, onDetail, onReload, onGone }: {
  api: ApiClient; group: Group; members: readonly Member[]; me: string; onDetail(d: Detail): void; onReload(): void; onGone(): void;
}) {
  const t = useT();
  const { alone, others, open, start, close, successor, pick, setPick, busy, leave, remove, confirmOwner, autoId, nameOf } =
    useLeaveGroup(api, group, members, me, onDetail, onReload, onGone);
  const pickId = useId();

  return (
    <div className="leave-row">
      {alone ? <Button variant="danger" icon="trash" onClick={start}>{t('grp.delete')}</Button>
        : <Button variant="danger" icon="logout" onClick={start}>{t('grp.leave')}</Button>}

      <Dialog open={open === 'leave'} role="alertdialog" onClose={close} title={t('lg.title', { name: group.name })} description={t('lg.body')}
        actions={<>
          <Button onClick={close}>{t('common.cancel')}</Button>
          <Button variant="danger-solid" disabled={busy} aria-busy={busy || undefined} onClick={() => { void leave({}); }}>{t('lg.confirm')}</Button>
        </>} />

      <Dialog open={open === 'owner'} role="alertdialog" onClose={close} title={t('own.leaveTitle')}
        description={successor.at === 'asking' ? undefined : !pick ? (successor.at === 'none' ? t('own.leaveNoAuto') : undefined)
          : pick === autoId ? t('own.leaveAuto', { name: nameOf(pick) }) : t('lg.toOwner', { name: nameOf(pick) })}
        actions={<>
          <Button onClick={close}>{t('common.cancel')}</Button>
          <Button variant="danger-solid" disabled={busy || successor.at === 'asking' || (!pick && successor.at !== 'none')} aria-busy={busy || undefined}
            onClick={() => { void confirmOwner(); }}>
            {pick ? t('own.leaveAutoRow', { name: nameOf(pick) }) : t('own.archiveLeave')}
          </Button>
        </>}>
        {successor.at === 'asking' ? <p className="muted" role="status">{t('web.loading')}</p> : (
          <div className="leave-pick">
            <label className="small" htmlFor={pickId}>{t('own.pickLabel')}</label>
            <select id={pickId} className="field" value={pick} onChange={(e) => setPick(e.target.value)}>
              {successor.at === 'none' ? <option value="">{t('web.own.keepNone')}</option> : null}
              {others.map((m) => <option key={m.userId} value={m.userId}>{m.userId === autoId ? `${m.displayName} (${t('own.autoTag')})` : m.displayName}</option>)}
            </select>
          </div>
        )}
      </Dialog>

      <Dialog open={open === 'delete'} role="alertdialog" onClose={close} title={t('gd.title', { name: group.name })} description={t('gd.body')}
        actions={<>
          <Button onClick={close}>{t('common.cancel')}</Button>
          <Button variant="danger-solid" icon="trash" disabled={busy} aria-busy={busy || undefined} onClick={() => { void remove(); }}>{t('gd.confirm')}</Button>
        </>} />
    </div>
  );
}
