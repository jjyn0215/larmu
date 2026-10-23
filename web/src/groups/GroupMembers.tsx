import { useRef, useState } from 'react';
import type { z } from 'zod';
import { newIdempotencyKey, type Alarm, type ApiClient, type Group, type schemas } from '../api';
import { Button } from '../components/Button';
import { Dialog } from '../components/Dialog';
import { Icon } from '../components/Icon';
import { RoleMenu, type GroupRole } from '../components/RadioMenu';
import { Table } from '../components/Table';
import { useT } from '../i18n/I18nProvider';
import { useToast } from '../layout/Toaster';
import { joined } from '../participation/participation';
import { isOnline } from '../platform/online';
import { useLoad } from '../schedules/data';
import type { Formats } from '../schedules/format';
import { Orb } from './Orb';

type Detail = z.infer<typeof schemas.GroupDetail>;
type Member = Detail['members'][number];
type Invite = z.infer<typeof schemas.InviteDto>;

/** Invite links open the app (App Links on `/invite`, the token stays in the fragment: never sent or logged, m4-api-gap 2.3). */
export const INVITE_ORIGIN = 'https://larmu.app';
export const inviteLink = (token: string) => `${INVITE_ORIGIN}/invite#${token}`;
/** “7일 뒤 만료” (design il.r2) is the server's longest; one link for the seats left (20 members per group). */
export const INVITE_TTL_HOURS = 168;
export const MEMBERS_PER_GROUP = 20;

const lower = (r: string) => r.toLowerCase() as GroupRole;
const upper = (r: GroupRole) => r.toUpperCase() as 'OWNER' | 'ADMIN' | 'MEMBER';

/**
 * Members & roles (design web.js membersTab): roles are schedule rights, not remote-control consent. The owner changes
 * others' roles from a menu; choosing “owner” asks in an alertdialog and then hands it over at once (D1, no request/accept).
 * Other members' participation is not shown (D6). Owners and admins make and revoke invite links.
 */
export function GroupMembers({ api, group, detail, alarms, me, f, onDetail }: {
  api: ApiClient; group: Group; detail: Detail; alarms: readonly Alarm[]; me: string; f: Formats; onDetail(d: Detail): void;
}) {
  const t = useT();
  const toast = useToast();
  const owner = group.role === 'OWNER';
  const [transfer, setTransfer] = useState<Member | null>(null);
  const [busy, setBusy] = useState(false);
  const keys = useRef(new Map<string, string>());
  const keyFor = (s: string) => { let k = keys.current.get(s); if (!k) { k = newIdempotencyKey(); keys.current.set(s, k); } return k; };

  const setRole = async (m: Member, role: GroupRole) => {
    if (!isOnline()) { toast.show(t('web.offlineWrite')); return; }
    setBusy(true);
    try {
      const result = await api.updateMemberRole(group.groupId, m.userId, upper(role), keyFor(JSON.stringify([group.groupId, m.userId, role, detail.group.revision])));
      if (result.ok) {
        onDetail(result.value);
        toast.show(role === 'owner' ? t('own.transferred', { name: m.displayName }) : t('role.changed', { name: m.displayName, role: t(`role.${role}`) }));
      } else if (result.kind !== 'REAUTH') toast.show(t('web.saveFailed', { code: result.code }));
    } finally {
      setBusy(false);
    }
  };

  const joinedCount = alarms.filter(joined).length;
  return (
    <div>
      <div className="note callout"><Icon name="shield" size={20} /><span><b>{t('mem.calloutB')}</b>{t('mem.callout')}</span></div>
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
      <p className="muted small mt">{t(owner ? 'mem.ownerNote' : 'mem.memberNote')}</p>
      <p className="muted small">{t('web.joinPrivate')}</p>
      {group.role !== 'MEMBER' && !group.archived ? <Invites api={api} group={group} memberCount={detail.members.length} f={f} /> : null}

      <Dialog open={transfer !== null} role="alertdialog" onClose={() => setTransfer(null)}
        title={transfer ? t('own.transferTo', { name: transfer.displayName }) : ''} description={transfer ? t('own.transferToBody', { name: transfer.displayName }) : ''}
        actions={<>
          <Button onClick={() => setTransfer(null)}>{t('common.cancel')}</Button>
          <Button variant="primary" disabled={busy} onClick={() => { const m = transfer; setTransfer(null); if (m) void setRole(m, 'owner'); }}>{t('own.give')}</Button>
        </>} />
    </div>
  );
}

/** Invite links (design sheets.js inviteLink, on the web as a panel): a new link is shown once (only its hash is kept). */
function Invites({ api, group, memberCount, f }: { api: ApiClient; group: Group; memberCount: number; f: Formats }) {
  const t = useT();
  const toast = useToast();
  const list = useLoad(async () => {
    const r = await api.invites(group.groupId);
    return r.ok ? { ...r, value: r.value.invites } : r;
  }, [api, group.groupId]);
  const [fresh, setFresh] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const linkRef = useRef<HTMLInputElement>(null);

  const create = async () => {
    if (!isOnline()) { toast.show(t('web.offlineWrite')); return; }
    setBusy(true);
    try {
      const r = await api.createInvite(group.groupId, { ttlHours: INVITE_TTL_HOURS, maxUses: Math.max(1, MEMBERS_PER_GROUP - memberCount) }, newIdempotencyKey());
      if (r.ok) { setFresh(inviteLink(r.value.token)); list.reload(); }
      else if (r.kind !== 'REAUTH') toast.show(t('web.saveFailed', { code: r.code }));
    } finally {
      setBusy(false);
    }
  };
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
  const revoke = async (invite: Invite) => {
    if (!isOnline()) { toast.show(t('web.offlineWrite')); return; }
    const r = await api.revokeInvite(invite.inviteId, newIdempotencyKey());
    if (r.ok) { toast.show(t('il.revoked')); list.reload(); }
    else if (r.kind !== 'REAUTH') toast.show(t('web.saveFailed', { code: r.code }));
  };
  const now = Date.now();
  const when = (iso: string) => `${f.dayLabel(f.today(Date.parse(iso)))} ${f.instantTime(iso)}`;

  return (
    <section className="invites" aria-labelledby="inv-h">
      <h3 id="inv-h">{t('il.title')}</h3>
      <p className="muted small">{t('il.body')}</p>
      <ul className="rules">{(['il.r1', 'il.r2', 'il.r3'] as const).map((k) => <li key={k}>{t(k)}</li>)}</ul>
      <div className="head-acts mt">
        <Button variant="primary" icon="link" onClick={() => { void create(); }} disabled={busy} aria-busy={busy || undefined}>{t('web.inv.create')}</Button>
      </div>
      {fresh ? (
        <div className="link-box glass" role="status">
          <p className="small">{t('web.inv.fresh')}</p>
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
                  <span className="grow small">
                    {t('web.inv.meta', { created, expires: when(inv.expiresAt), used: inv.usedCount, max: inv.maxUses })}
                    {inv.revoked ? <span className="badge b-off"><span className="dot" aria-hidden="true" />{t('web.inv.revokedTag')}</span>
                      : expired ? <span className="badge b-off"><span className="dot" aria-hidden="true" />{t('web.inv.expiredTag')}</span> : null}
                  </span>
                  {!inv.revoked && !expired
                    ? <Button size="sm" variant="text" aria-label={t('web.inv.revokeA11y', { created })} onClick={() => { void revoke(inv); }}>{t('il.revoke')}</Button> : null}
                </li>
              );
            })}
          </ul>
        )
      ) : <p className="muted small mt">{t(list.status === 'error' ? 'web.loadFailed' : 'web.loading')}</p>}
    </section>
  );
}
