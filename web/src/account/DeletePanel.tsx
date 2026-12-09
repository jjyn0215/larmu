import { useEffect, useRef, useState } from 'react';
import type { z } from 'zod';
import { newIdempotencyKey, RECENT_SIGN_IN_CODES, type ApiClient, type ApiResult, type Group, type schemas } from '../api';
import { Button } from '../components/Button';
import { Orb } from '../groups/Orb';
import { useT } from '../i18n/I18nProvider';
import type { StringKey } from '../i18n/strings';
import { useToast } from '../layout/Toaster';
import { isOnline } from '../platform/online';
import type { ApplyKind } from '../schedules/data';
import { StatusIcon } from '../schedules/StatusLine';
import { useSession } from '../session/SessionProvider';
import type { useRecentSignIn } from './recentSignIn';

type Member = z.infer<typeof schemas.GroupMemberDto>;
type JobStatus = z.infer<typeof schemas.JobStatus>;
/** What the server showed once for this flow (`succession-preview`); `unknown` when it could not say or no longer holds. */
type Preview = { outcome: 'TRANSFER'; userId: string } | { outcome: 'ARCHIVE' } | { outcome: 'unknown' };
export type Owned = { group: Group; members: Member[]; preview: Preview };

export type Phase =
  | { at: 'idle' }
  | { at: 'loading' }
  | { at: 'choosing' }
  | { at: 'sending' }
  /** The request got an answer that refused it; the choices stay, pressing the button again sends again. */
  | { at: 'refused'; why: StringKey }
  /** Starting the flow failed (groups or members could not be read). */
  | { at: 'unloaded' }
  /** No answer: it may have been accepted. “다시 시도” repeats the same body with the same key. */
  | { at: 'unanswered' }
  /** The repeat got 401: the sessions are gone, so it was most likely accepted (W5 review M1). */
  | { at: 'maybe' };
type Sent = { body: { confirm: true; successors: { groupId: string; userId: string }[] }; key: string };

const STATUS_POLL_MS = 15_000;
const STATUS_POLL_LIMIT = 40;
export const roleKey = (r: string) => `role.${r.toLowerCase() as 'owner' | 'admin' | 'member'}` as const;
/** What a preview depends on: who is in the group with which role (the server recomputes only when that changes). */
const membersKey = (members: readonly Member[]) => members.map((m) => `${m.userId}:${m.role}`).sort().join(',');
/** No answer, or an answer that does not say whether the write happened (timeout, a proxy's 5xx). */
const unanswered = (r: { ok: false; status: number | null }) => r.status === null || r.status === 408 || r.status >= 500;

/**
 * “계정 삭제” on the web (design web.js accountPage/ownedHandover/delStatus, PRD FR-006·FR-019, D1): pressing it starts the
 * flow and never sends by itself — for each group I own, who takes it over: the server's automatic choice
 * (`succession-preview`, Owner-only and rate limited: kept on this page and asked again only when the group's members
 * change) or a member I pick; what deletion does and that it is final (shown with no group, too). Its own button, then a recent
 * Google sign-in, a fresh check that the shown/chosen people are still members (if not, choose again), and
 * `POST /account/deletion` with the shown successors named, so what happens is what was shown. A request without an answer
 * may have been accepted (the server ends every session at once): its repeat uses the same body and key, and a 401 then
 * means “probably accepted”, never a new sign-in. Accepted: the four steps (status token only) and “확인 · 로그아웃”.
 */
export function DeletePanel({ api, me, recent }: { api: ApiClient; me: string; recent: ReturnType<typeof useRecentSignIn> }) {
  const t = useT();
  const { deletion, phase, owned, picked, problems, begin, cancel, pick, send, resend } = useAccountDeletion(api, me, recent);
  if (deletion) return <DeletionStatus api={api} job={deletion} />;

  const choosing = phase.at === 'choosing' || phase.at === 'sending' || phase.at === 'refused';
  const notice = phase.at === 'refused' ? <><b>{t(phase.why)}</b>{phase.why === 'del.failed' ? <><br />{t('del.failedBody')}</> : null}</>
    : phase.at === 'unloaded' ? t('web.loadFailed')
    : phase.at === 'unanswered' ? t('web.delNoAnswer')
    : phase.at === 'maybe' ? t('web.delMaybe') : null;
  return (
    // Its own danger area below everything else (design/web-v2 계정 삭제); once started, numbered steps: who gets my groups, what
    // deletion does and that it cannot be undone, then the Google check (the button).
    <section className="panel glass danger-zone" aria-labelledby="del-h">
      <h2 id="del-h">{t('data.deleteAccount')}</h2>
      {/* What it is in one line; what it does, that it is final and the Google check come as its steps (design/web-v2). */}
      {notice ? <div className="notice-line problem" role="alert">{notice}</div> : null}
      {problems.length ? <div className="notice-line problem" role="alert">{problems.map((p) => <p key={p}>{p}</p>)}</div> : null}
      {choosing ? (
        <ol className="del-steps">
          {owned.length ? (
            <li>
              <h3>{t('del.ownedGroups')}</h3>
              <div>
                {owned.map((o) => <Successor key={o.group.groupId} owned={o} picked={picked.get(o.group.groupId) ?? ''} disabled={phase.at === 'sending'}
                  onPick={(userId) => pick(o.group.groupId, userId)} />)}
              </div>
            </li>
          ) : null}
          <li>
            <h3>{t('web.del.impact')}</h3>
            <p className="small"><b>{t('web.del.permanent')}</b></p>
          </li>
        </ol>
      ) : null}
      <div className="head-acts mt">
        {phase.at === 'unanswered' ? (
          <Button variant="danger-solid" onClick={() => { void resend(); }}>{t('exp.retry')}</Button>
        ) : phase.at === 'maybe' ? null /* the session's dialog offers the sign-out (any page, review R1) */ : choosing ? (
          <>
            <Button onClick={cancel} disabled={phase.at === 'sending'}>{t('common.cancel')}</Button>
            <Button variant="danger-solid" icon="trash" disabled={phase.at === 'sending'} aria-busy={phase.at === 'sending' || undefined}
              onClick={() => { void send(); }}>{t('del.reauthGo')}</Button>
          </>
        ) : (
          <Button variant="danger" icon="trash" disabled={phase.at === 'loading'} aria-busy={phase.at === 'loading' || undefined}
            onClick={() => { void begin(); }}>{t(phase.at === 'unloaded' ? 'exp.retry' : 'data.deleteAccount')}</Button>
        )}
      </div>
    </section>
  );
}

/**
 * The deletion's steps without their look (web v4 V2: the old panel and the v4 account screen share them; the rules are the
 * panel's comment above): [deletion] set once it was accepted, [phase] where the flow is, [owned] the groups to hand over with
 * [picked] choices, [problems] what to choose again; [begin], [cancel], [pick], [send], [resend].
 */
export function useAccountDeletion(api: ApiClient, me: string, recent: ReturnType<typeof useRecentSignIn>) {
  const t = useT();
  const toast = useToast();
  const { deletion, accountDeletionAccepted, deletionUnanswered } = useSession();
  const [phase, setPhase] = useState<Phase>({ at: 'idle' });
  const [owned, setOwned] = useState<Owned[]>([]);
  const [picked, setPicked] = useState<ReadonlyMap<string, string>>(new Map());
  const [problems, setProblems] = useState<string[]>([]);
  const attempt = useRef<{ sig: string; key: string } | null>(null);
  const previews = useRef(new Map<string, { members: string; preview: Preview }>());
  const pending = useRef<Sent | null>(null);

  /** Groups I own now, with members; a preview only for a group not previewed on this page or whose members changed. */
  const loadOwned = async (): Promise<Owned[] | null> => {
    const groups = await api.groups();
    if (!groups.ok) return null;
    const result: Owned[] = [];
    for (const group of groups.value.groups.filter((g) => g.role === 'OWNER' && !g.archived)) {
      const detail = await api.group(group.groupId);
      if (!detail.ok) return null;
      const members = membersKey(detail.value.members);
      let preview = previews.current.get(group.groupId)?.members === members ? previews.current.get(group.groupId)!.preview : undefined;
      if (!preview) {
        const p = await api.successionPreview(group.groupId);
        preview = !p.ok ? { outcome: 'unknown' } : p.value.outcome === 'TRANSFER' && p.value.successorUserId
          ? { outcome: 'TRANSFER', userId: p.value.successorUserId } : p.value.outcome === 'ARCHIVE' ? { outcome: 'ARCHIVE' } : { outcome: 'unknown' };
        // An unanswered or limited preview is not kept: the next flow may ask again.
        if (p.ok) previews.current.set(group.groupId, { members, preview });
      }
      result.push({ group: detail.value.group, members: detail.value.members.filter((m) => m.userId !== me), preview });
    }
    return result;
  };

  const begin = async () => {
    if (!isOnline()) { toast.show(t('web.offlineWrite')); return; }
    setPhase({ at: 'loading' });
    setProblems([]);
    setPicked(new Map());
    const list = await loadOwned();
    if (!list) { setPhase({ at: 'unloaded' }); return; }
    setOwned(list);
    // Even with no group to hand over, the steps (what deletion does, that it cannot be undone) and their button come first:
    // a sign-in still recent from an export must not turn “계정 삭제” into the request itself (step 4 review).
    setPhase({ at: 'choosing' });
  };

  const shownSuccessor = (o: Owned, picks: ReadonlyMap<string, string>) => picks.get(o.group.groupId) ?? (o.preview.outcome === 'TRANSFER' ? o.preview.userId : null);

  /** After the sign-in, right before sending: the shown or chosen people must still be members; the owned groups and their previews the same. */
  const recheck = async (known: Owned[], chosen: ReadonlyMap<string, string>): Promise<{ groupId: string; userId: string }[] | null> => {
    const fresh = await loadOwned();
    if (!fresh) { setPhase({ at: 'refused', why: 'web.loadFailed' }); return null; }
    const changed = fresh.length !== known.length || fresh.some((o) => {
      const before = known.find((x) => x.group.groupId === o.group.groupId);
      return !before || JSON.stringify(before.preview) !== JSON.stringify(o.preview);
    });
    const picks = new Map(chosen);
    const again: string[] = [];
    const checked = fresh.map((o) => {
      const who = shownSuccessor(o, picks);
      if (!who || o.members.some((m) => m.userId === who)) return o;
      again.push(t('web.delPickAgain', { group: o.group.name }));
      if (picks.has(o.group.groupId)) { picks.delete(o.group.groupId); return o; }
      return { ...o, preview: { outcome: 'unknown' as const } };
    });
    setOwned(checked);
    setPicked(picks);
    if (changed) again.unshift(t('web.delOwnedChanged'));
    if (again.length) { setProblems(again); setPhase({ at: 'choosing' }); return null; }
    return checked.flatMap((o) => { const who = shownSuccessor(o, picks); return who ? [{ groupId: o.group.groupId, userId: who }] : []; });
  };

  /** What an answer means for the flow; [sent] is the request it answered. */
  const settle = (r: ApiResult<z.infer<typeof schemas.JobAccepted>> | null, sent: Sent, back: Phase) => {
    if (r === null) { setPhase(back); return; } // the sign-in was cancelled
    if (r.ok) {
      pending.current = null;
      deletionUnanswered(false);
      accountDeletionAccepted({ jobId: r.value.jobId, statusToken: r.value.statusToken ?? null });
      return;
    }
    if (unanswered(r)) { pending.current = sent; deletionUnanswered(true); setPhase({ at: 'unanswered' }); return; }
    if (pending.current && r.status === 401 && !RECENT_SIGN_IN_CODES.has(r.code)) { setPhase({ at: 'maybe' }); return; }
    // An answer from a live session: nothing was deleted. The choices stay; pressing the button again sends again.
    pending.current = null;
    deletionUnanswered(false);
    if (r.kind === 'REAUTH' && !RECENT_SIGN_IN_CODES.has(r.code)) { setPhase(back); return; } // the session ended and re-login was declined
    setPhase({ at: 'refused', why: r.code === 'DELETION_IN_PROGRESS' ? 'web.delInProgress' : RECENT_SIGN_IN_CODES.has(r.code) ? 'web.exp.reauthAgain' : 'del.failed' });
  };

  const send = async (current: Owned[], chosen: ReadonlyMap<string, string>) => {
    const back: Phase = { at: 'choosing' };
    if (!isOnline()) { toast.show(t('web.offlineWrite')); setPhase(back); return; }
    setProblems([]);
    if (!(await recent.ensure())) { setPhase(back); return; }
    setPhase({ at: 'sending' });
    const successors = await recheck(current, chosen);
    if (successors === null) return;
    const body = { confirm: true as const, successors };
    const sig = JSON.stringify(body);
    if (attempt.current?.sig !== sig) attempt.current = { sig, key: newIdempotencyKey() };
    const sent = { body, key: attempt.current.key };
    const r = await recent.withRecentSignIn(() => api.requestDeletion(sent.body, sent.key));
    if (r && (r.ok || !unanswered(r))) attempt.current = null;
    settle(r, sent, back);
  };

  /** “다시 시도” after no answer: the same body and key (no new preview, the choices kept). */
  const resend = async () => {
    const sent = pending.current;
    if (!sent) return;
    if (!isOnline()) { toast.show(t('web.offlineWrite')); return; }
    setPhase({ at: 'sending' });
    const first = await api.requestDeletion(sent.body, sent.key);
    // Asked for a recent sign-in: the session is alive, so the first one was not accepted; sign in and repeat.
    const r = !first.ok && first.status === 401 && RECENT_SIGN_IN_CODES.has(first.code)
      ? await recent.withRecentSignIn(() => api.requestDeletion(sent.body, sent.key)) : first;
    settle(r, sent, { at: 'unanswered' });
  };

  const pick = (groupId: string, userId: string) => setPicked((m) => { const next = new Map(m); if (userId) next.set(groupId, userId); else next.delete(groupId); return next; });
  const cancel = () => { setPhase({ at: 'idle' }); setProblems([]); };
  return { deletion, phase, owned, picked, problems, begin, cancel, pick, send: () => send(owned, picked), resend };
}

/** Accepted: the four steps, followed with the status token (the account's sessions are already gone). */
function DeletionStatus({ api, job }: { api: ApiClient; job: { jobId: string; statusToken: string | null } }) {
  const t = useT();
  const { signOutAfterDeletion, ringingStopped } = useSession();
  const rows = useDeletionSteps(api, job);
  return (
    <section className="panel glass" aria-labelledby="del-h">
      <h2 id="del-h">{t('del.statusTitle')}</h2>
      <ol className="web-del-steps" role="list">
        {rows.map(([kind, title, sub]) => (
          <li key={title} className="lg-row"><StatusIcon kind={kind} /><b>{t(title)}</b><span className="muted small">{t(sub)}</span></li>
        ))}
      </ol>
      {/* An account being deleted cannot sign in (ACCOUNT_DELETION_PENDING): not the app's `del.webToo`. */}
      <p className="small mt">{t('web.del.continues')}</p>
      {/* W13: this browser was set to ring; with every session ended it does not any more. */}
      {ringingStopped ? <p className="small">{t('web.ring.signedOutNoRing')}</p> : null}
      <Button variant="primary" className="mt" onClick={() => signOutAfterDeletion()}>{t('web.del.signOut')}</Button>
    </section>
  );
}

/** The accepted deletion's four steps, as the status token says (both looks). */
export function useDeletionSteps(api: ApiClient, job: { jobId: string; statusToken: string | null }): [ApplyKind, StringKey, StringKey][] {
  const [status, setStatus] = useState<JobStatus | null>(null);
  const { jobId, statusToken } = job;
  useEffect(() => {
    if (!statusToken) return;
    let cancelled = false;
    let timer: ReturnType<typeof setTimeout> | undefined;
    const poll = async (n: number) => {
      const r = await api.deletionStatus(jobId, statusToken);
      if (cancelled) return;
      if (r.ok) setStatus(r.value);
      if ((r.ok && r.value.status === 'COMPLETED') || (!r.ok && r.kind !== 'BACKOFF') || n >= STATUS_POLL_LIMIT) return;
      timer = setTimeout(() => { void poll(n + 1); }, STATUS_POLL_MS);
    };
    void poll(0);
    return () => { cancelled = true; clearTimeout(timer); };
  }, [api, jobId, statusToken]);

  const steps = status?.steps ?? [];
  const serverDone = status?.status === 'COMPLETED' || steps.includes('SERVER_DATA_DELETED');
  const rows: [ApplyKind, StringKey, StringKey][] = [
    ['applied', 'del.s1', 'del.s1Sub'],
    ['applied', 'web.del.s2', 'del.s2Sub'],
    serverDone ? ['applied', 'del.s3', 'web.delStepDone'] : ['saved', 'del.s3', 'web.del.s3Sub'],
    ['off', 'del.s4', 'del.s4Sub'],
  ];
  return rows;
}

/** One owned group: automatic (as shown once by the server) or a member I choose (design ownedHandover). */
/** What “automatic” means for a group: the server's shown successor, closing it, or not known. */
export function autoSuccessor(owned: Owned, t: (key: StringKey, params?: Record<string, string>) => string): string {
  const { members, preview } = owned;
  const autoName = preview.outcome === 'TRANSFER' ? members.find((m) => m.userId === preview.userId)?.displayName : undefined;
  return preview.outcome === 'ARCHIVE' ? t('web.del.autoNone') : autoName ? t('web.del.auto', { name: autoName }) : t('web.del.autoUnknown');
}

function Successor({ owned, picked, disabled, onPick }: { owned: Owned; picked: string; disabled: boolean; onPick(userId: string): void }) {
  const t = useT();
  const { group, members } = owned;
  const id = `del-succ-${group.groupId}`;
  const auto = autoSuccessor(owned, t);
  return (
    <div className="prop">
      <label className="pk" htmlFor={members.length ? id : undefined}><Orb color={group.color} groupId={group.groupId} size={22} />{group.name}</label>
      <div className="pv">
        {members.length ? (
          <select id={id} className="field sm" value={picked} disabled={disabled} onChange={(e) => onPick(e.target.value)}>
            <option value="">{auto}</option>
            {members.map((m) => <option key={m.userId} value={m.userId}>{`${m.displayName} (${t(roleKey(m.role))})`}</option>)}
          </select>
        ) : <span>{t('web.del.archive')}</span>}
      </div>
    </div>
  );
}
