import { useId, useRef, useState } from 'react';
import type { z } from 'zod';
import { newIdempotencyKey, type Alarm, type ApiClient, type Group, type schemas } from '../api';
import { Button } from '../components/Button';
import { Dialog } from '../components/Dialog';
import { LoadProblem } from '../components/LoadProblem';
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
/**
 * “7일 뒤 만료” (design il.r2, the server's longest) and **one use by default** (orchestrator decision 2026-10-23: a leaked
 * many-use link is the bigger risk); the inviter may pick more uses, up to the seats left (20 members per group).
 */
export const INVITE_TTL_HOURS = 168;
export const INVITE_DEFAULT_USES = 1;
export const MEMBERS_PER_GROUP = 20;

const lower = (r: string) => r.toLowerCase() as GroupRole;
const upper = (r: GroupRole) => r.toUpperCase() as 'OWNER' | 'ADMIN' | 'MEMBER';

/**
 * Members & roles (design web.js membersTab): roles are schedule rights, not remote-control consent. The owner changes
 * others' roles from a menu; choosing “owner” asks in an alertdialog and then hands it over at once (D1, no request/accept).
 * Other members' participation is not shown (D6). Owners and admins make and revoke invite links.
 */
export function GroupMembers({ api, group, detail, alarms, me, f, onDetail, onReload }: {
  api: ApiClient; group: Group; detail: Detail; alarms: readonly Alarm[]; me: string; f: Formats; onDetail(d: Detail): void; onReload(): void;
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
        toast.show(role === 'owner' ? t('web.own.transferred', { name: m.displayName }) : t('role.changed', { name: m.displayName, role: t(`role.${role}`) }));
      } else if (result.status === 403 || result.status === 404 || result.status === 422) {
        // The member left, I am no longer the owner (handed over elsewhere) or the group was archived: say which, then show
        // what the server has now instead of keeping a menu that cannot work.
        toast.show(result.status === 404 ? t('web.mem.gone') : result.status === 403 ? t('web.mem.notOwner')
          : result.code === 'GROUP_ARCHIVED' ? t('web.grp.archivedNoChange') : t('web.saveFailed', { code: result.code }));
        onReload();
      } else if (result.kind !== 'REAUTH') toast.show(t('web.saveFailed', { code: result.code }));
    } finally {
      setBusy(false);
    }
  };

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

      <Dialog open={transfer !== null} role="alertdialog" onClose={() => setTransfer(null)}
        title={transfer ? t('own.transferTo', { name: transfer.displayName }) : ''} description={transfer ? t('web.own.transferShort') : ''}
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
  /** The link just made (shown once), with its invite so revoking it takes it away too (web-check bug 4). */
  const [made, setMade] = useState<{ inviteId: string; link: string } | null>(null);
  /** The link just made, so its row says so (rows made in the same minute looked alike, web polish 2026-12-03) — revoked or not. */
  const [freshId, setFreshId] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const seats = Math.max(0, MEMBERS_PER_GROUP - memberCount);
  const [uses, setUses] = useState(INVITE_DEFAULT_USES);
  const linkRef = useRef<HTMLInputElement>(null);
  const usesId = useId();
  /** The key of a create that got no answer: pressing again repeats the same write, so no second link appears. */
  const attempt = useRef<{ sig: string; key: string } | null>(null);

  const create = async () => {
    if (!isOnline()) { toast.show(t('web.offlineWrite')); return; }
    const body = { ttlHours: INVITE_TTL_HOURS, maxUses: Math.min(uses, seats) };
    const sig = JSON.stringify([group.groupId, body]);
    if (attempt.current?.sig !== sig) attempt.current = { sig, key: newIdempotencyKey() };
    setBusy(true);
    try {
      const r = await api.createInvite(group.groupId, body, attempt.current.key);
      if (r.ok) {
        attempt.current = null;
        setMade({ inviteId: r.value.inviteId, link: inviteLink(r.value.token) });
        setFreshId(r.value.inviteId);
        list.reload();
        return;
      }
      if (r.kind !== 'BACKOFF') attempt.current = null; // a definite answer: a new press is a new write
      if (r.kind !== 'REAUTH') toast.show(t('web.saveFailed', { code: r.code }));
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
    if (r.ok) {
      if (made?.inviteId === invite.inviteId) setMade(null);
      toast.show(t('web.il.revoked'));
      list.reload();
    }
    else if (r.kind !== 'REAUTH') toast.show(t('web.saveFailed', { code: r.code }));
  };
  const now = Date.now();
  // Revoked or expired meanwhile (here, in another tab, by another admin): the link no longer works, so it is not offered.
  const madeRow = made && list.status === 'ok' ? list.value.find((i) => i.inviteId === made.inviteId) : undefined;
  const fresh = made && !(madeRow && (madeRow.revoked || Date.parse(madeRow.expiresAt) <= now)) ? made.link : null;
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
              <select id={usesId} className="field sm" value={Math.min(uses, seats)} onChange={(e) => setUses(Number(e.target.value))}>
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
