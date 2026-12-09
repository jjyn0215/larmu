import { useCallback, useEffect, useId, useMemo, useRef } from 'react';
import { focusElement } from '../a11y/focus';
import type { Alarm, ApiClient, Group } from '../api';
import type { RouteDef } from '../app/routes';
import { loadProblemKey } from '../components/LoadProblem';
import {
  AlertDialog, Avatar, Banner, Button, Dialog, Icon, Menu, Orb, Select, Skeleton, StateBlock, Status, Switch, Tabs, tabPanelProps, type StatusTone,
} from '../ds';
import { statusText } from '../groups/statusText';
import {
  useGroups, useInvites, useLeaveGroup, useMemberRoles, useOwnerNotice, useSharing, type Detail, type GroupRole, type Member,
} from '../groups/useGroup';
import { useI18n } from '../i18n/I18nProvider';
import { apiLanguage } from '../i18n/languages';
import type { StringKey } from '../i18n/strings';
import { useToast } from '../layout/Toaster';
import { joined, participationOf, type ParticipationActions } from '../participation/participation';
import { applySummary, useAlarmDevices, type ApplyKind } from '../schedules/data';
import { makeFormats, type Formats } from '../schedules/format';
import { useSearchParam } from '../router/router';
import { useProfile, useSession } from '../session/SessionProvider';
import './groups.css';

const TABS = ['status', 'members', 'invites', 'alarms'] as const;
type Tab = (typeof TABS)[number];
/** The invite links: for owners and admins of an open group (the other tabs for every member). */
const allowed = (tab: Tab, group: Group) => tab !== 'invites' || (group.role !== 'MEMBER' && !group.archived);
const TAB_LABEL: Record<Tab, StringKey> = { status: 'web.gt.status', members: 'web.gt.members', invites: 'grp.inviteLink', alarms: 'web.gt.alarms' };
const lower = (r: string) => r.toLowerCase() as GroupRole;
const TONE: Record<ApplyKind, StatusTone> = { saved: 'info', delivered: 'info', applied: 'ok', failed: 'danger', off: 'off', unknown: 'off' };

/**
 * The groups in web v4 (docs/web-v4-plan.md V5, design/web-v4/b2 groups): my groups as a list (a closed one with its lock and
 * words), then one group — its head (big orb, name, my role and how many, a menu with leaving), the new owner's notice, and
 * tabs: status (read-only), members (roles; the owner hands over from a member's menu), invite links (owners and admins),
 * alarms and my part (sharing my responses). Leaving goes three ways (hand on and leave, close and leave, delete when alone).
 * The logic is the old page's (groups/useGroup); `?g=` opens a group (pushed: Back goes to the list), `?tab=` its tab.
 */
export default function GroupsScreen({ route }: { route: RouteDef }) {
  const { t, lang } = useI18n();
  const { api } = useSession();
  const profile = useProfile();
  const f = useMemo(() => makeFormats(t, lang, profile), [t, lang, profile]);
  const view = useMemo(() => ({ displayZoneId: profile.displayZoneId, formatLocale: profile.formatLocale, hourCycle: profile.hourCycle, uiLanguage: apiLanguage(lang) }),
    [profile.displayZoneId, profile.formatLocale, profile.hourCycle, lang]);
  const groups = useGroups(api, view, TABS, { pickFirst: false, allowed });
  /** The group I left or deleted (or that is gone), and the list's order then: its row is going, focus goes to a neighbour. */
  const gone = useRef<{ id: string; order: string[] } | null>(null);
  const { gid, list, onGone: goneNow } = groups;
  const onGone = useCallback(() => {
    if (gid) gone.current = { id: gid, order: list.map((x) => x.groupId) };
    goneNow();
  }, [gid, list, goneNow]);
  const g = { ...groups, onGone };
  /*
   * Focus where the person goes (the button pressed is gone with the view): a group opened — its heading; back to the list —
   * that group's row; after leaving or deleting it (its row is still listed until the list is read again, then goes) the next
   * row, the one before when it was last, the list's heading when it was the only one. Not on the first render: the page's
   * arrival puts focus on its heading (App.tsx).
   */
  const [asked] = useSearchParam('g');
  const shown = useRef<string | null | undefined>(undefined);
  useEffect(() => {
    const was = shown.current;
    shown.current = asked;
    const left = gone.current;
    gone.current = null;
    if (was === undefined || was === asked) return; // the first render, or no change of group
    if (asked) { focusElement(document.getElementById('groups-title')); return; }
    const rows = [...document.querySelectorAll<HTMLElement>('[data-group-row]')];
    const rowOf = (id: string) => rows.find((b) => b.dataset.groupRow === id);
    if (left?.id === was) {
      const at = left.order.indexOf(was);
      const near = [...left.order.slice(at + 1), ...left.order.slice(0, Math.max(at, 0)).reverse()];
      focusElement(near.map(rowOf).find(Boolean) ?? document.getElementById('groups-title'));
      return;
    }
    focusElement(rowOf(was ?? '') ?? document.getElementById('groups-title'));
  }, [asked]);

  if (g.group) return <GroupDetail g={g} group={g.group} api={api} me={profile.userId} f={f} />;
  return (
    <>
      <header className="mh"><h1 id="groups-title" tabIndex={-1}>{t(route.title)}</h1></header>
      {g.groups.status === 'loading' ? <ListSkeleton />
        : g.groups.status === 'error' ? <StateBlock kind="error" title={t(loadProblemKey(g.groups.failure))} onRetry={g.groups.reload} />
        : g.list.length === 0 ? <StateBlock kind="empty" icon="users" title={t('web.noGroups.title')} body={t('web.noGroups.next')} />
        : (
          <ul className="li-list g-list" aria-label={t('web.groups')}>
            {g.list.map((x) => (
              <li key={x.groupId} className="li g-row">
                <button type="button" className="li-link" data-group-row={x.groupId} onClick={() => g.pick(x.groupId, { replace: false })}>
                  <span className={x.archived ? 'g-orb closed' : 'g-orb'}><Orb color={x.color} groupId={x.groupId} size="big" /></span>
                  <span className="li-t">
                    <strong>{x.name}</strong>
                    <small><span>{t(`role.${lower(x.role)}`)}</span><span>{t('web.grp.members', { n: x.memberCount })}</span></small>
                  </span>
                  {x.archived ? <Status tone="off" icon="lock">{t('grp.archived')}</Status> : null}
                  <Icon name="chev" size={16} />
                </button>
              </li>
            ))}
          </ul>
        )}
    </>
  );
}

function ListSkeleton() {
  const { t } = useI18n();
  return (
    <div className="sk" role="status">
      <span className="vh">{t('web.loading')}</span>
      {Array.from({ length: 3 }, (_, i) => (
        <div key={i} className="sk-row g-sk" aria-hidden="true"><Skeleton width={48} height={48} radius="r-round" /><span className="sk-col"><Skeleton width="50%" height={16} /><Skeleton width="30%" height={12} /></span></div>
      ))}
    </div>
  );
}

type GroupsState = ReturnType<typeof useGroups<Tab>>;

function GroupDetail({ g, group, api, me, f }: { g: GroupsState; group: Group; api: ApiClient; me: string; f: Formats }) {
  const { t } = useI18n();
  const { tab, tabs } = g;
  const notice = useOwnerNotice(group, me);
  const detail = g.shownDetail;
  return (
    <>
      <header className="mh">
        <Button variant="text" size="sm" icon="back" className="back" onClick={() => g.pick(null, { replace: false })}>{t('web.groups')}</Button>
      </header>
      <header className="gh">
        <span className={group.archived ? 'g-orb closed' : 'g-orb'}><Orb color={group.color} groupId={group.groupId} size="big" /></span>
        <div className="gh-t">
          <h1 id="groups-title" tabIndex={-1}>{group.name}</h1>
          <p>
            {group.archived ? <Status tone="off" icon="lock">{t('grp.archived')}</Status> : null}
            <span>{t(`role.${lower(group.role)}`)}</span>
            <span>{t('web.grp.members', { n: detail?.members.length ?? group.memberCount })}</span>
          </p>
        </div>
        {detail ? <LeaveMenu key={group.groupId} api={api} group={group} detail={detail} me={me} g={g} /> : null}
      </header>
      {group.archived ? <Banner tone="aux" icon="lock">{t('web.grp.closedNote')}</Banner> : null}
      {notice.shown ? (
        <Banner tone="aux" icon="users" role="status" action={
          <span className="g-acts">
            <Button size="sm" onClick={() => g.setTab('members', { replace: true })}>{t('own.handOn')}</Button>
            <Button size="sm" variant="text" onClick={notice.dismiss}>{t('common.ok')}</Button>
          </span>
        }><strong>{t('own.newB')}</strong></Banner>
      ) : null}
      <div className="gtabs">
        <Tabs id="gt" label={t('web.groupTabs')} underline value={tab} onChange={(v) => g.setTab(v === 'status' ? null : v, { replace: true })}
          tabs={tabs.map((x) => ({ value: x, label: t(TAB_LABEL[x]) }))} />
      </div>
      <div {...tabPanelProps('gt', tab)} className="gpanel">
        {tab === 'status' ? <StatusPanel g={g} group={group} me={me} f={f} />
          : tab === 'alarms' ? <AlarmsPanel api={api} group={group} alarms={g.groupAlarms} f={f} part={g.part} onAlarm={g.onAlarm} onGroup={g.onGroup} onReload={g.reloadGroup} />
          : !detail ? (g.detail.status === 'error' ? <StateBlock kind="error" title={t(loadProblemKey(g.detail.failure))} onRetry={g.detail.reload} /> : <StateBlock kind="loading" />)
          : tab === 'members' ? <MembersPanel api={api} group={group} detail={detail} alarms={g.groupAlarms} me={me} onDetail={g.onDetail} onReload={g.reloadGroup} />
          : <InvitesPanel api={api} group={group} memberCount={detail.members.length} f={f} />}
      </div>
    </>
  );
}

/** The group's menu: leave (a member; an owner hands on or closes) or, an owner alone, delete — each after its question. */
function LeaveMenu({ api, group, detail, me, g }: { api: ApiClient; group: Group; detail: Detail; me: string; g: GroupsState }) {
  const { t } = useI18n();
  const l = useLeaveGroup(api, group, detail.members, me, g.onDetail, g.reloadGroup, g.onGone);
  const pickId = useId();
  return (
    <>
      <Menu label={t('web.grp.moreA11y', { name: group.name })} items={[
        { label: t(l.alone ? 'grp.delete' : 'grp.leave'), icon: l.alone ? 'trash' : 'logout', danger: true, onSelect: l.start },
      ]} />
      <AlertDialog open={l.open === 'leave'} title={t('lg.title', { name: group.name })} description={t('lg.body')}
        cancelLabel={t('common.cancel')} confirmLabel={t('lg.confirm')} danger onCancel={l.close} onConfirm={() => { void l.leave({}); }} />
      <Dialog open={l.open === 'owner'} role="alertdialog" onClose={l.close} title={t('own.leaveTitle')}
        description={l.successor.at === 'asking' ? undefined : !l.pick ? (l.successor.at === 'none' ? t('own.leaveNoAuto') : undefined)
          : l.pick === l.autoId ? t('own.leaveAuto', { name: l.nameOf(l.pick) }) : t('lg.toOwner', { name: l.nameOf(l.pick) })}
        actions={<>
          <Button onClick={l.close}>{t('common.cancel')}</Button>
          <Button variant="danger" loading={l.busy} disabled={l.successor.at === 'asking' || (!l.pick && l.successor.at !== 'none')} onClick={() => { void l.confirmOwner(); }}>
            {l.pick ? t('own.leaveAutoRow', { name: l.nameOf(l.pick) }) : t('own.archiveLeave')}
          </Button>
        </>}>
        {l.successor.at === 'asking' ? <StateBlock kind="loading" /> : (
          <div className="g-pick">
            <span className="field-l" id={pickId}>{t('own.pickLabel')}</span>
            <Select<string> label={t('own.pickLabel')} labelledBy={pickId} value={l.pick} onChange={l.setPick}
              options={[...(l.successor.at === 'none' ? [{ value: '', label: t('web.own.keepNone') }] : []),
                ...l.others.map((m) => ({ value: m.userId, label: m.displayName, sub: m.userId === l.autoId ? t('own.autoTag') : undefined }))]} />
          </div>
        )}
      </Dialog>
      <AlertDialog open={l.open === 'delete'} title={t('gd.title', { name: group.name })} description={t('gd.body')}
        cancelLabel={t('common.cancel')} confirmLabel={t('gd.confirm')} danger onCancel={l.close} onConfirm={() => { void l.remove(); }} />
    </>
  );
}

/**
 * Status (read-only): today's occurrences of the group, the rows the server sends — mine and members who share (D4: private
 * members never arrive, only how many) — and “updated” from the newest public response (FR-012).
 */
function StatusPanel({ g, group, me, f }: { g: GroupsState; group: Group; me: string; f: Formats }) {
  const { t } = useI18n();
  const page = g.occ;
  if (page.status === 'loading') return <StateBlock kind="loading" />;
  if (page.status === 'error') return <StateBlock kind="error" title={t(loadProblemKey(page.failure))} onRetry={page.reload} />;
  const roles = new Map((g.shownDetail?.members ?? []).map((m) => [m.userId, m.role]));
  if (page.value.items.length === 0) return <p className="g-empty">{t('web.noOcc')}</p>;
  return (
    <div className="occs">
      {page.value.items.map((occ) => {
        const day = f.relativeDay(occ.displayLocalDate, f.today()) ?? f.dayLabel(occ.displayLocalDate);
        const when = t('grp.occOf', { day, time: f.instantTime(occ.plannedAt) });
        const rows = occ.members.filter((m) => m.visible || m.userId === me);
        return (
          <section key={occ.occurrenceId} className="occ" aria-label={`${occ.title}, ${when}`}>
            <h2 className="ih">{occ.title}<small>{when}</small></h2>
            <p className="g-updated">{occ.publicUpdatedAt ? t('grp.updated', { time: f.instantTime(occ.publicUpdatedAt) }) : t('grp.noPublic')}</p>
            <ul className="li-list">
              {rows.map((m) => {
                const [what, at] = statusText(t, f, m);
                const role = roles.get(m.userId);
                const mine = m.userId === me;
                return (
                  <li key={m.userId} className="li">
                    <Avatar name={m.displayName} color={group.color} groupId={group.groupId} me={mine} />
                    <span className="li-t">
                      <strong>{m.displayName}{mine ? <span className="tag-me">{t('common.meTag')}</span> : null}</strong>
                      <small>{role ? t(`role.${lower(role)}`) : ''}{mine && !m.visible ? <span>{t('web.grp.onlyMe')}</span> : null}</small>
                    </span>
                    <span className="li-r resp">{what}{at ? <small>{at}</small> : null}</span>
                  </li>
                );
              })}
              {occ.hiddenCount > 0 ? (
                <li className="li">
                  <span className="li-ic"><Icon name="lock" size={18} /></span>
                  <span className="li-t"><strong>{t('grp.hidden', { n: occ.hiddenCount })}</strong></span>
                </li>
              ) : null}
            </ul>
          </section>
        );
      })}
    </div>
  );
}

/**
 * Members and roles: roles are schedule rights, not remote-control consent. The owner changes another member's role (admin or
 * member) and hands the group over from their menu, after a question (at once, D1). Others' participation is theirs to tell
 * (D6): only mine is counted.
 */
function MembersPanel({ api, group, detail, alarms, me, onDetail, onReload }: {
  api: ApiClient; group: Group; detail: Detail; alarms: readonly Alarm[]; me: string; onDetail(d: Detail): void; onReload(): void;
}) {
  const { t } = useI18n();
  const owner = group.role === 'OWNER' && !group.archived;
  const r = useMemberRoles(api, group, detail, onDetail, onReload);
  return (
    <>
      <ul className="li-list" aria-label={t('web.gt.members')}>
        {detail.members.map((m: Member) => {
          const mine = m.userId === me;
          return (
            <li key={m.userId} className="li">
              <Avatar name={m.displayName} color={group.color} groupId={group.groupId} me={mine} />
              <span className="li-t">
                <strong>{m.displayName}{mine ? <span className="tag-me">{t('common.meTag')}</span> : null}</strong>
                {mine ? <small>{t('web.mc.joined')} {alarms.filter(joined).length}/{alarms.length}</small> : null}
              </span>
              {owner && !mine ? (
                <span className="li-r m-role">
                  <Select<GroupRole> label={`${m.displayName} ${t('web.mc.role')}`} value={lower(m.role)} disabled={r.busy}
                    options={[{ value: 'admin', label: t('role.admin') }, { value: 'member', label: t('role.member') }]}
                    onChange={(role) => { if (role !== lower(m.role)) void r.setRole(m, role); }} />
                  <Menu label={t('web.grp.moreA11y', { name: m.displayName })} items={[{ label: t('web.mem.transfer'), icon: 'arrow', onSelect: () => r.setTransfer(m) }]} />
                </span>
              ) : <span className="li-r">{t(`role.${lower(m.role)}`)}</span>}
            </li>
          );
        })}
      </ul>
      <AlertDialog open={r.transfer !== null} title={r.transfer ? t('own.transferTo', { name: r.transfer.displayName }) : ''} description={t('web.own.transferShort')}
        cancelLabel={t('common.cancel')} confirmLabel={t('own.give')} onCancel={() => r.setTransfer(null)} onConfirm={r.confirmTransfer} />
    </>
  );
}

/** Invite links (owners and admins): a new one shown once, to copy; the links so far, each revocable while it is open. */
function InvitesPanel({ api, group, memberCount, f }: { api: ApiClient; group: Group; memberCount: number; f: Formats }) {
  const { t } = useI18n();
  const toast = useToast();
  const v = useInvites(api, group, memberCount);
  const usesId = useId();
  const code = useRef<HTMLElement>(null);
  const when = (iso: string) => `${f.dayLabel(f.today(Date.parse(iso)))} ${f.instantTime(iso)}`;
  const copy = async () => {
    if (!v.fresh) return;
    try {
      await navigator.clipboard.writeText(v.fresh);
      toast.show(t('il.copied'));
    } catch {
      const range = document.createRange();
      if (code.current) { range.selectNodeContents(code.current); window.getSelection()?.removeAllRanges(); window.getSelection()?.addRange(range); }
      toast.show(t('web.inv.copyFailed'));
    }
  };
  return (
    <section className="invites" aria-labelledby="inv-h">
      <h2 id="inv-h" className="vh">{t('il.title')}</h2>
      {v.seats === 0 ? <Banner tone="aux" icon="users" role="status">{t('web.inv.noSeats')}</Banner> : (
        <div className="inv-make">
          <span className="field-l" id={usesId}>{t('web.inv.uses')}</span>
          <Select<string> label={t('web.inv.uses')} labelledBy={usesId} value={String(v.uses)} onChange={(n) => v.setUses(Number(n))}
            options={Array.from({ length: v.seats }, (_, i) => ({ value: String(i + 1), label: t('web.inv.usesN', { n: i + 1 }) }))} />
          <Button variant="primary" icon="link" loading={v.busy} onClick={() => { void v.create(); }}>{t('web.inv.create')}</Button>
        </div>
      )}
      {v.fresh ? (
        <div className="fresh" role="status">
          <code ref={code} aria-label={t('web.inv.linkA11y')}>{v.fresh}</code>
          <div className="fresh-a">
            <Button variant="primary" size="sm" icon="copy" onClick={() => { void copy(); }}>{t('il.copy')}</Button>
            <small><Icon name="lock" size={14} />{t('web.inv.freshShort')}</small>
          </div>
        </div>
      ) : null}
      {v.list.status === 'ok' ? (
        v.list.value.length === 0 ? <p className="g-empty">{t('web.inv.none')}</p> : (
          <ul className="li-list" aria-label={t('il.title')}>
            {v.list.value.map((inv) => {
              const expired = Date.parse(inv.expiresAt) <= v.now;
              const created = when(inv.createdAt);
              const open = !inv.revoked && !expired;
              return (
                <li key={inv.inviteId} className={open ? 'li' : 'li is-off'}>
                  <span className="li-ic"><Icon name="link" size={18} /></span>
                  <span className="li-t">
                    <strong className={inv.inviteId === v.freshId ? 'inv-fresh' : undefined}>{inv.inviteId === v.freshId ? t('web.inv.fresh') : t('web.inv.made', { created })}</strong>
                    <small>
                      <span>{t('web.inv.expires', { expires: when(inv.expiresAt) })}</span>
                      {inv.creatorDisplayName && inv.inviteId !== v.freshId ? <span>{t('web.inv.by', { name: inv.creatorDisplayName })}</span> : null}
                    </small>
                  </span>
                  <span className="li-r">{inv.revoked ? t('web.inv.revokedTag') : expired ? t('web.inv.expiredTag') : t('web.inv.usedOf', { used: inv.usedCount, max: inv.maxUses })}</span>
                  {open ? <Button size="sm" aria-label={t('web.inv.revokeA11y', { created })} onClick={() => { void v.revoke(inv); }}>{t('il.revoke')}</Button> : null}
                </li>
              );
            })}
          </ul>
        )
      ) : v.list.status === 'error' ? <StateBlock kind="error" title={t(loadProblemKey(v.list.failure))} onRetry={v.list.reload} />
        : <StateBlock kind="loading" />}
    </section>
  );
}

/**
 * Alarms and my part: join or leave each (W4; leaving ends my remote consents; also while paused), each alarm's apply state on
 * my devices, and whether my responses are shared with the group (on after the explanation, off at once).
 */
function AlarmsPanel({ api, group, alarms, f, part, onAlarm, onGroup, onReload }: {
  api: ApiClient; group: Group; alarms: readonly Alarm[]; f: Formats; part: ParticipationActions; onAlarm(a: Alarm): void; onGroup(g: Group): void; onReload(): void;
}) {
  const { t } = useI18n();
  const devices = useAlarmDevices(api, alarms.map((a) => a.definition.alarmId));
  const share = useSharing(api, group, onGroup, onReload);
  const shareId = useId();
  return (
    <>
      {alarms.length === 0 ? <p className="g-empty">{t('grp.noAlarms')}</p> : (
        <ul className="li-list" aria-label={t('web.gt.alarms')}>
          {alarms.map((a) => {
            const id = a.definition.alarmId;
            const list = devices.devices.get(id);
            const kind = applySummary(list);
            const on = participationOf(a).optedIn;
            return (
              <li key={id} className={on && a.definition.schedule.enabled ? 'li g-alarm' : 'li g-alarm is-off'}>
                <span className="num g-time">{f.wallTime(a.definition.schedule.localTime)}</span>
                <span className="li-t">
                  <strong>{a.definition.title}</strong>
                  <small><span>{f.days(a.definition.schedule.weekdays)}</span>
                    {!a.definition.schedule.enabled ? <Status tone="off">{t('st.off')}</Status>
                      : kind ? <Status tone={TONE[kind]}>{t(`st.${kind}`)}</Status> : <span>{t(list ? 'web.noAlarmDevices' : 'web.loading')}</span>}
                  </small>
                </span>
                <Switch checked={on} disabled={part.busy.has(id)} label={`${a.definition.title} ${t('sw.join')}`}
                  onChange={async (v) => { const u = await part.setJoined(a, v); if (u) { onAlarm(u); devices.refresh(id); } }} />
              </li>
            );
          })}
        </ul>
      )}
      <div className="li g-share">
        <span className="li-t"><strong id={shareId}>{t('web.share.toggle')}</strong></span>
        <Switch checked={group.shareResponse} labelledBy={shareId} disabled={share.sharing} onChange={share.toggle} />
      </div>
      <AlertDialog open={share.asking} title={t('share.title', { name: group.name })} description={t('web.share.risk')}
        cancelLabel={t('share.no')} confirmLabel={t('share.yes')} onCancel={() => share.setAsking(false)} onConfirm={share.confirm} />
    </>
  );
}
