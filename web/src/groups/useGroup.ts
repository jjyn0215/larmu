import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import type { z } from 'zod';
import { newIdempotencyKey, type Alarm, type ApiClient, type Group, type schemas, type ViewQuery } from '../api';
import { useT } from '../i18n/I18nProvider';
import { useToast } from '../layout/Toaster';
import { useParticipationActions } from '../participation/participation';
import { isOnline } from '../platform/online';
import { readPref, writePref } from '../platform/prefs';
import { navigate, useSearchParam } from '../router/router';
import { loadAlarms, useLoad } from '../schedules/data';
import { forgetInviteToken, heldInviteToken, holdInviteToken, INVITE_TOKEN } from './inviteToken';

/*
 * The groups' logic (web v4 plan 3.1 useGroup: the old page and the v4 screens alike): what a group page reads and keeps
 * (useGroups), roles and handing over (useMemberRoles), invite links (useInvites), leaving, closing and deleting
 * (useLeaveGroup), sharing my responses (useSharing), the new owner's notice (useOwnerNotice) and the invite page's token and
 * joining (useInviteToken, useInviteJoin).
 */

export type Detail = z.infer<typeof schemas.GroupDetail>;
export type Member = Detail['members'][number];
export type Invite = z.infer<typeof schemas.InviteDto>;
export type GroupRole = 'owner' | 'admin' | 'member';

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

const upper = (r: GroupRole) => r.toUpperCase() as 'OWNER' | 'ADMIN' | 'MEMBER';

/** One Idempotency-Key per logical write: the same write repeated after no answer reuses it. */
function useKeys() {
  const keys = useRef(new Map<string, string>());
  return (s: string) => { let k = keys.current.get(s); if (!k) { k = newIdempotencyKey(); keys.current.set(s, k); } return k; };
}

/**
 * A groups page's reads: my groups (with this page's answers on top), the group chosen by `?g=` (or the first one when
 * [pickFirst], as the old page shows), its tab by `?tab=` among [tabs] (replace: Back leaves the page), its detail (members),
 * its occurrences for the status tab, and its alarms. A change the server answered shows at once; a refusal reads again.
 */
export function useGroups<T extends string>(api: ApiClient, view: ViewQuery, tabs: readonly T[], { pickFirst, allowed }: {
  pickFirst: boolean;
  /** Whether [tab] is one this group shows (the v4 invite links: owners and admins of an open group); every tab by default. */
  allowed?: (tab: T, group: Group) => boolean;
}) {
  const part = useParticipationActions(api);
  const groups = useLoad(async () => {
    const r = await api.groups();
    return r.ok ? { ...r, value: r.value.groups } : r;
  }, [api]);
  const [localGroups, setLocalGroups] = useState<Map<string, Group>>(new Map());
  const list = useMemo(() => (groups.status === 'ok' ? groups.value.map((g) => localGroups.get(g.groupId) ?? g) : []), [groups, localGroups]);
  const [gParam, setG] = useSearchParam('g');
  const [tabParam, setTab] = useSearchParam('tab');
  const group: Group | undefined = list.find((g) => g.groupId === gParam) ?? (pickFirst ? list[0] : undefined);
  const gid = group?.groupId ?? '';
  /** The tabs this group shows, and the one shown: the address's if it is one of them, else the first — one value for all. */
  const shownTabs = useMemo(() => (group && allowed ? tabs.filter((x) => allowed(x, group)) : tabs), [group, allowed, tabs]);
  const tab: T = (shownTabs as readonly string[]).includes(tabParam ?? '') ? (tabParam as T) : shownTabs[0];
  useEffect(() => {
    // A tab this group does not show (?tab=invites kept from a group I manage): the address says the tab shown (replace).
    if (group && tabParam !== null && !(shownTabs as readonly string[]).includes(tabParam)) setTab(null, { replace: true });
  }, [group, tabParam, shownTabs, setTab]);

  const detail = useLoad(async () => (gid ? api.group(gid) : { ok: false as const, status: null, kind: 'BACKOFF' as const, code: 'NO_GROUP' }), [api, gid]);
  const [localDetail, setLocalDetail] = useState<Detail | null>(null);
  const shownDetail = localDetail && localDetail.group.groupId === gid ? localDetail : detail.status === 'ok' ? detail.value : null;
  const occ = useLoad(async () => (gid && tab === 'status' ? api.groupOccurrences(gid, view)
    : { ok: false as const, status: null, kind: 'BACKOFF' as const, code: 'NOT_SHOWN' }), [api, gid, tab, view]);
  const alarmsLoad = useLoad(() => loadAlarms(api), [api]);
  const [localAlarms, setLocalAlarms] = useState<Map<string, Alarm>>(new Map());
  const groupAlarms = useMemo(() => (alarmsLoad.status === 'ok' ? alarmsLoad.value : [])
    .filter((a) => a.definition.groupId === gid).map((a) => localAlarms.get(a.definition.alarmId) ?? a)
    .sort((a, b) => a.definition.schedule.localTime.localeCompare(b.definition.schedule.localTime)), [alarmsLoad, gid, localAlarms]);
  /** How many alarms each group has, as far as the list of alarms says (the v4 list's rows). */
  const alarmsOf = useCallback((groupId: string) => (alarmsLoad.status === 'ok' ? alarmsLoad.value : [])
    .filter((a) => a.definition.groupId === groupId).map((a) => localAlarms.get(a.definition.alarmId) ?? a), [alarmsLoad, localAlarms]);

  const onDetail = useCallback((d: Detail) => {
    setLocalDetail(d);
    // A role change or transfer also changes my role and the member list on the group card.
    setLocalGroups((m) => new Map(m).set(d.group.groupId, d.group));
  }, []);
  const onGroup = useCallback((g: Group) => setLocalGroups((m) => new Map(m).set(g.groupId, g)), []);
  /** The server said no (gone, not allowed, archived, changed elsewhere): show what it has now. */
  const reloadGroup = useCallback(() => {
    setLocalDetail(null);
    setLocalGroups(new Map());
    detail.reload();
    groups.reload();
  }, [detail, groups]);
  const onAlarm = useCallback((a: Alarm) => setLocalAlarms((m) => new Map(m).set(a.definition.alarmId, a)), []);
  /**
   * Left or deleted: the list without it (the first group shows, read for itself when it comes). Only the list is read again —
   * the group itself is no longer there to read (review L5: no 404 for it).
   */
  const onGone = useCallback(() => {
    setG(null, { replace: true });
    setLocalDetail(null);
    setLocalGroups(new Map());
    groups.reload();
  }, [setG, groups]);
  /** Show [groupId] (replace: the page keeps one history entry), its detail read for itself. */
  const pick = useCallback((groupId: string | null, opts: { replace?: boolean } = { replace: true }) => {
    setG(groupId, opts);
    setLocalDetail(null);
  }, [setG]);

  return { part, groups, list, group, gid, tab, tabs: shownTabs, setTab, detail, shownDetail, occ, groupAlarms, alarmsOf, onDetail, onGroup, reloadGroup, onAlarm, onGone, pick };
}

/**
 * Roles (design web.js membersTab): roles are schedule rights, not remote-control consent. The owner changes others' roles;
 * choosing “owner” asks first ([transfer]) and then hands it over at once (D1, no request/accept). A refusal (the member left,
 * I am no longer the owner, the group was archived) says which and reads the group again.
 */
export function useMemberRoles(api: ApiClient, group: Group, detail: Detail, onDetail: (d: Detail) => void, onReload: () => void) {
  const t = useT();
  const toast = useToast();
  const [transfer, setTransfer] = useState<Member | null>(null);
  const [busy, setBusy] = useState(false);
  const keyFor = useKeys();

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
  /** The hand-over asked about: done (the dialog's “넘기기”). */
  const confirmTransfer = () => { const m = transfer; setTransfer(null); if (m) void setRole(m, 'owner'); };
  return { setRole, busy, transfer, setTransfer, confirmTransfer };
}

/**
 * Invite links (design sheets.js inviteLink): a new link is shown once (only its hash is kept), with its invite so revoking
 * it takes it away too (web-check bug 4); the list of links so far; uses up to the seats left; a create that got no answer is
 * the same write when pressed again.
 */
export function useInvites(api: ApiClient, group: Group, memberCount: number) {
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
  return { list, fresh, freshId, busy, seats, uses: Math.min(uses, seats), setUses, create, revoke, now };
}

export type Successor = { at: 'asking' } | { at: 'to'; userId: string } | { at: 'none' } | { at: 'unknown' };

/**
 * 그룹 나가기 / 그룹 삭제 (PRD rev 13, the app's GroupScreen): a member leaves after one question. An owner hands the group on —
 * to the one the succession preview names (picked first) or another member — and closes it only when the preview names no one
 * (“넘기지 않음”); the server refuses closing while someone can take over (422 ARCHIVE_NOT_ALLOWED) or a pick who left
 * (SUCCESSOR_NOT_AVAILABLE) — then the group is read again first and the choice made again from who is in it now (review H3):
 * alone now, the dialog closes and 그룹 삭제 shows. An owner alone deletes it instead. What is sent is what the dialog shows.
 */
export function useLeaveGroup(api: ApiClient, group: Group, members: readonly Member[], me: string,
  onDetail: (d: Detail) => void, onReload: () => void, onGone: () => void) {
  const t = useT();
  const toast = useToast();
  const owner = group.role === 'OWNER' && !group.archived;
  /** Who is in the group: the page's detail, or what this dialog read again after a refusal (until the page has it too). */
  const [inGroup, setInGroup] = useState(members);
  useEffect(() => setInGroup(members), [members]);
  const others = inGroup.filter((m) => m.userId !== me);
  const alone = owner && others.length === 0;
  const [open, setOpen] = useState<'leave' | 'owner' | 'delete' | null>(null);
  const [successor, setSuccessor] = useState<Successor>({ at: 'asking' });
  const [pick, setPick] = useState('');
  const [busy, setBusy] = useState(false);
  /** The key of a write that got no answer: pressing again repeats the same write. */
  const attempt = useRef<{ sig: string; key: string } | null>(null);
  const keyOf = (sig: string) => { if (attempt.current?.sig !== sig) attempt.current = { sig, key: newIdempotencyKey() }; return attempt.current.key; };
  const nameOf = (userId: string) => inGroup.find((m) => m.userId === userId)?.displayName ?? '';

  /** Who would take over, judged against [candidates] — the members in the group as last read, never an older list. */
  const readSuccessor = async (candidates: readonly Member[]) => {
    setSuccessor({ at: 'asking' });
    const r = await api.successionPreview(group.groupId);
    const to = r.ok && r.value.outcome === 'TRANSFER' ? r.value.successorUserId : undefined;
    const next: Successor = !r.ok ? { at: 'unknown' } : to && candidates.some((m) => m.userId === to) ? { at: 'to', userId: to }
      : r.value.outcome === 'ARCHIVE' ? { at: 'none' } : { at: 'unknown' };
    setSuccessor(next);
    setPick(next.at === 'to' ? next.userId : next.at === 'none' ? '' : candidates[0]?.userId ?? '');
  };
  const start = () => {
    if (alone) setOpen('delete');
    else if (owner) { setOpen('owner'); void readSuccessor(others); }
    else setOpen('leave');
  };
  /**
   * After a refused hand-over or close: the group read again first (its members, who may have joined or left), then the choice
   * again from them. Gone: it is no longer mine. Alone now: the dialog closes and the page offers 그룹 삭제.
   */
  const chooseAgain = async (why: 'own.closeRefused' | 'own.notAvailable') => {
    const again = await api.group(group.groupId);
    if (!again.ok) {
      toast.show(t(why));
      setOpen(null);
      if (again.status === 404) onGone(); else onReload();
      return;
    }
    onDetail(again.value);
    setInGroup(again.value.members);
    const now = again.value.members.filter((m) => m.userId !== me);
    if (now.length === 0) { toast.show(t('own.noOne')); setOpen(null); return; }
    toast.show(t(why));
    await readSuccessor(now);
  };
  const close = () => setOpen(null);

  const send = async (write: () => ReturnType<ApiClient['deleteGroup']>, done: string) => {
    if (!isOnline()) { toast.show(t('web.offlineWrite')); return; }
    setBusy(true);
    try {
      const r = await write();
      if (r.ok || r.kind !== 'BACKOFF') attempt.current = null; // a definite answer: a new press is a new write
      if (r.ok) { setOpen(null); toast.show(done); onGone(); return; }
      if (r.code === 'SUCCESSOR_NOT_AVAILABLE' || r.code === 'ARCHIVE_NOT_ALLOWED') {
        // The one picked left, or someone can take over after all: read who is there and who would take over, then pick again.
        await chooseAgain(r.code === 'ARCHIVE_NOT_ALLOWED' ? 'own.closeRefused' : 'own.notAvailable');
        return;
      }
      if (r.code === 'GROUP_NOT_EMPTY') { setOpen(null); toast.show(t('gd.notEmpty')); onReload(); return; }
      if (r.kind !== 'REAUTH') toast.show(t('web.saveFailed', { code: r.code }));
      if (r.status === 403 || r.status === 404) { setOpen(null); onReload(); }
    } finally {
      setBusy(false);
    }
  };
  const leave = (choice: { successorUserId?: string; archive?: boolean }) => {
    const to = choice.successorUserId ? nameOf(choice.successorUserId) : '';
    const done = choice.archive ? t('leave.archivedToast', { name: group.name }) : to ? t('leave.toastHanded', { name: group.name, to }) : t('leave.toast', { name: group.name });
    return send(() => api.leaveGroup(group.groupId, keyOf(JSON.stringify(['leave', group.groupId, choice])), choice), done);
  };
  const remove = () => send(() => api.deleteGroup(group.groupId, keyOf(JSON.stringify(['delete', group.groupId]))), t('gd.toast', { name: group.name }));
  /** The owner's dialog's action: hand over to the one picked, or close the group when no one can take over. */
  const confirmOwner = () => leave(pick ? { successorUserId: pick } : { archive: true });

  const autoId = successor.at === 'to' ? successor.userId : null;
  return { owner, alone, others, open, start, close, successor, pick, setPick, busy, leave, remove, confirmOwner, autoId, nameOf };
}

/**
 * Sharing my responses with the group: on goes through the same explanation as the app ([asking]); off is immediate and
 * hides past records from the group too. A 409 (changed on another device first) reads the groups again.
 */
export function useSharing(api: ApiClient, group: Group, onGroup: (g: Group) => void, onReload: () => void) {
  const t = useT();
  const toast = useToast();
  const [asking, setAsking] = useState(false);
  const [sharing, setSharing] = useState(false);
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
  /** The switch: on asks first, off at once. */
  const toggle = (on: boolean) => { if (on) setAsking(true); else void setShare(false); };
  const confirm = () => { setAsking(false); void setShare(true); };
  return { sharing, asking, setAsking, toggle, confirm };
}

/**
 * G9b: “you're now the owner” — the server sends `ownerChange` to the current owner only; the web also checks the role. “OK”
 * hides it on this browser for that change.
 */
export function useOwnerNotice(group: Group, userId: string) {
  const change = group.ownerChange;
  const pref = `ownerSeen.${userId}.${group.groupId}`;
  const [seen, setSeen] = useState(() => readPref(pref));
  const shown = !!change && group.role === 'OWNER' && seen !== change.at;
  const dismiss = () => { if (!change) return; writePref(pref, change.at); setSeen(change.at); };
  return { shown, dismiss };
}

/**
 * The invite token, in this page's memory only (review H1, `inviteToken.ts`): Firebase's sign-in sends `location.href` to its
 * auth domain as `redirectUrl` (leaving for Google and the popup alike), so a token left in the fragment would leave the
 * browser when someone signs in here. The first render moves it out of the address bar (`/invite`, replace); a reload
 * therefore loses it — the page asks to open the link again. Signing in here by leaving for Google takes it along in this
 * tab's sessionStorage and back into memory (`signInReturn.ts`). 'none': no token (reload, plain /invite); 'bad': not an
 * invite token; else the token.
 */
function takeInviteToken(): string | 'none' | 'bad' {
  const fromHash = window.location.hash.replace(/^#/, '');
  if (fromHash) {
    window.history.replaceState(window.history.state, '', '/invite'); // before anything (Google sign-in) can read the address
    holdInviteToken(INVITE_TOKEN.test(fromHash) ? fromHash : null);
    return heldInviteToken() ?? 'bad';
  }
  return heldInviteToken() ?? 'none';
}

/**
 * The invite page's token (`/invite#<token>`): taken from the address on the first render, and again when another invite link
 * opens in the same tab (only the fragment changes, no page load — the last link's group must never stay, web-check bug 3).
 */
export function useInviteToken(): string | 'none' | 'bad' {
  const [token, setToken] = useState(takeInviteToken);
  useEffect(() => {
    navigate('/invite', { replace: true }); // tell the router the address changed (no fragment any more)
    const onHash = () => {
      if (!window.location.hash.replace(/^#/, '')) return;
      setToken(takeInviteToken());
      navigate('/invite', { replace: true });
    };
    window.addEventListener('hashchange', onHash);
    return () => window.removeEventListener('hashchange', onHash);
  }, []);
  return token;
}

/**
 * Joining by an invite (signed in): the server's preview (`POST /invites/preview`, the token in the body only), then joining
 * (`POST /invites/accept`; for a member it opens the group and uses nothing) or declining (nothing sent). Joining starts with
 * every alarm off (FR-005); the group opens and the token is forgotten.
 */
export function useInviteJoin(api: ApiClient, token: string) {
  const t = useT();
  const toast = useToast();
  const preview = useLoad(() => api.previewInvite(token), [api, token]);
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState<string | null>(null);
  /** One key per join until it is answered (a press after no answer repeats the same write). */
  const attempt = useRef<string | null>(null);

  /** Join (or, for a member, read the group: the server answers a member's accept with the group and uses nothing). */
  const accept = async (member: boolean) => {
    if (!isOnline()) { toast.show(t('web.offlineWrite')); return; }
    attempt.current ??= newIdempotencyKey();
    setBusy(true);
    setProblem(null);
    try {
      const r = await api.acceptInvite(token, attempt.current);
      if (r.ok || r.kind !== 'BACKOFF') attempt.current = null;
      if (r.ok) {
        forgetInviteToken();
        if (!member) toast.show(t('inv.joined', { name: r.value.name }));
        navigate(`/groups?g=${encodeURIComponent(r.value.groupId)}`, { replace: true });
        return;
      }
      if (r.kind === 'REAUTH') return;
      setProblem(r.code === 'GROUP_FULL' ? t('web.inv.full') : r.code === 'GROUP_LIMIT_EXCEEDED' ? t('web.inv.groupLimit')
        : r.status === 410 ? `${t('web.inv.goneWhy')} ${t('web.inv.askNew')}` : r.status === 404 ? `${t('web.inv.notFoundWhy')} ${t('web.inv.askNew')}`
        : r.status === 429 ? t('web.inv.tooMany')
        : t('web.inv.joinFailed', { code: r.code }));
    } finally {
      setBusy(false);
    }
  };
  const decline = () => { forgetInviteToken(); toast.show(t('inv.declined')); navigate('/schedules', { replace: true }); };
  return { preview, busy, problem, accept, decline };
}
