import { useEffect, useRef, useState } from 'react';
import type { z } from 'zod';
import { newIdempotencyKey, type ApiClient, type Group, type schemas } from '../api';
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
type Owned = { group: Group; members: Member[]; preview: Preview };

type Phase =
  | { at: 'idle' }
  | { at: 'loading' }
  | { at: 'choosing' }
  | { at: 'sending' }
  | { at: 'failed'; why: StringKey };

const STATUS_POLL_MS = 15_000;
const STATUS_POLL_LIMIT = 40;
const roleKey = (r: string) => `role.${r.toLowerCase() as 'owner' | 'admin' | 'member'}` as const;

/**
 * “계정 삭제” on the web (design web.js accountPage/ownedHandover/delStatus, PRD FR-006·FR-019, D1): pressing it starts the
 * flow — for each group I own, who takes it over: the server's automatic choice (shown once per flow from the Owner-only,
 * rate-limited `succession-preview`) or a member I pick. Then a recent Google sign-in, a fresh check that the shown/chosen
 * people are still members (if not, choose again), and `POST /account/deletion` with the shown successors named, so what
 * happens is what was shown. Accepted: the four steps (status token only, the sessions are gone) and “확인 · 로그아웃”.
 */
export function DeletePanel({ api, me, recent }: { api: ApiClient; me: string; recent: ReturnType<typeof useRecentSignIn> }) {
  const t = useT();
  const toast = useToast();
  const { deletion, accountDeletionAccepted } = useSession();
  const [phase, setPhase] = useState<Phase>({ at: 'idle' });
  const [owned, setOwned] = useState<Owned[]>([]);
  const [picked, setPicked] = useState<ReadonlyMap<string, string>>(new Map());
  const [problems, setProblems] = useState<string[]>([]);
  const attempt = useRef<{ sig: string; key: string } | null>(null);

  /** Groups I own now, with members; the preview only for groups not previewed in this flow yet. */
  const loadOwned = async (known: readonly Owned[]): Promise<Owned[] | null> => {
    const groups = await api.groups();
    if (!groups.ok) return null;
    const result: Owned[] = [];
    for (const group of groups.value.groups.filter((g) => g.role === 'OWNER' && !g.archived)) {
      const detail = await api.group(group.groupId);
      if (!detail.ok) return null;
      let preview = known.find((o) => o.group.groupId === group.groupId)?.preview;
      if (!preview) {
        const p = await api.successionPreview(group.groupId);
        preview = !p.ok ? { outcome: 'unknown' } : p.value.outcome === 'TRANSFER' && p.value.successorUserId
          ? { outcome: 'TRANSFER', userId: p.value.successorUserId } : p.value.outcome === 'ARCHIVE' ? { outcome: 'ARCHIVE' } : { outcome: 'unknown' };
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
    const list = await loadOwned([]);
    if (!list) { setPhase({ at: 'failed', why: 'web.loadFailed' }); return; }
    setOwned(list);
    if (list.length === 0) { await send([], new Map()); return; }
    setPhase({ at: 'choosing' });
  };

  const shownSuccessor = (o: Owned, picks: ReadonlyMap<string, string>) => picks.get(o.group.groupId) ?? (o.preview.outcome === 'TRANSFER' ? o.preview.userId : null);

  /** After the sign-in, right before sending: the shown or chosen people must still be members; groups I own must be the same. */
  const recheck = async (known: Owned[], chosen: ReadonlyMap<string, string>): Promise<{ groupId: string; userId: string }[] | null> => {
    const fresh = await loadOwned(known);
    if (!fresh) { setPhase({ at: 'failed', why: 'del.failed' }); return null; }
    const changed = fresh.length !== known.length || fresh.some((o) => !known.some((x) => x.group.groupId === o.group.groupId));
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

  const send = async (current: Owned[], chosen: ReadonlyMap<string, string>) => {
    if (!isOnline()) { toast.show(t('web.offlineWrite')); setPhase(current.length ? { at: 'choosing' } : { at: 'idle' }); return; }
    setProblems([]);
    if (!(await recent.ensure('delete'))) { setPhase(current.length ? { at: 'choosing' } : { at: 'idle' }); return; }
    setPhase({ at: 'sending' });
    const successors = await recheck(current, chosen);
    if (successors === null) return;
    const body = { confirm: true, successors };
    const sig = JSON.stringify(body);
    if (attempt.current?.sig !== sig) attempt.current = { sig, key: newIdempotencyKey() };
    const key = attempt.current.key;
    const r = await recent.withRecentSignIn('delete', () => api.requestDeletion(body, key));
    if (r === null) { setPhase(current.length ? { at: 'choosing' } : { at: 'idle' }); return; }
    if (r.ok || r.kind !== 'BACKOFF') attempt.current = null;
    if (r.ok) { accountDeletionAccepted({ jobId: r.value.jobId, statusToken: r.value.statusToken ?? null }); return; }
    setPhase({ at: 'failed', why: r.code === 'DELETION_IN_PROGRESS' ? 'web.delInProgress' : 'del.failed' });
  };

  if (deletion) return <DeletionStatus api={api} job={deletion} />;

  const choosing = phase.at === 'choosing' || phase.at === 'sending';
  return (
    <section className="panel glass" aria-labelledby="del-h">
      <h2 id="del-h">{t('data.deleteAccount')}</h2>
      <p className="muted small">{t('web.delPath')}</p>
      {phase.at === 'failed' ? (
        <div className="notice-line problem" role="alert"><b>{t(phase.why)}</b>{phase.why === 'del.failed' ? <> · {t('del.failedBody')}</> : null}</div>
      ) : null}
      {problems.length ? <div className="notice-line problem" role="alert">{problems.map((p) => <p key={p}>{p}</p>)}</div> : null}
      {choosing && owned.length ? (
        <div className="mt">
          <h3 className="small">{t('del.ownedGroups')}</h3>
          {owned.map((o) => <Successor key={o.group.groupId} owned={o} picked={picked.get(o.group.groupId) ?? ''} disabled={phase.at === 'sending'}
            onPick={(userId) => setPicked((m) => { const next = new Map(m); if (userId) next.set(o.group.groupId, userId); else next.delete(o.group.groupId); return next; })} />)}
          <p className="muted small">{t('del.noBlock')}</p>
        </div>
      ) : null}
      <div className="head-acts mt">
        {choosing ? (
          <>
            <Button onClick={() => { setPhase({ at: 'idle' }); setProblems([]); }} disabled={phase.at === 'sending'}>{t('common.cancel')}</Button>
            <Button variant="danger-solid" icon="trash" disabled={phase.at === 'sending'} aria-busy={phase.at === 'sending' || undefined}
              onClick={() => { void send(owned, picked); }}>{t('del.reauthGo')}</Button>
          </>
        ) : (
          <Button variant="danger" icon="trash" disabled={phase.at === 'loading'} aria-busy={phase.at === 'loading' || undefined}
            onClick={() => { void begin(); }}>{t(phase.at === 'failed' ? 'exp.retry' : 'data.deleteAccount')}</Button>
        )}
      </div>
    </section>
  );
}

/** Accepted: the four steps, followed with the status token (the account's sessions are already gone). */
function DeletionStatus({ api, job }: { api: ApiClient; job: { jobId: string; statusToken: string | null } }) {
  const t = useT();
  const { signOutAfterDeletion } = useSession();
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
    ['applied', 'del.s2', 'del.s2Sub'],
    serverDone ? ['applied', 'del.s3', 'web.delStepDone'] : ['saved', 'del.s3', 'del.s3Sub'],
    ['off', 'del.s4', 'del.s4Sub'],
  ];
  return (
    <section className="panel glass" aria-labelledby="del-h">
      <h2 id="del-h">{t('del.statusTitle')}</h2>
      <ol className="web-del-steps" role="list">
        {rows.map(([kind, title, sub]) => (
          <li key={title} className="lg-row"><StatusIcon kind={kind} /><b>{t(title)}</b><span className="muted small">{t(sub)}</span></li>
        ))}
      </ol>
      <p className="muted small mt"><b>{t('del.splitB')}</b>{t('del.split')}</p>
      <p className="muted small">{t('web.delSession')}</p>
      {/* An account being deleted cannot sign in (ACCOUNT_DELETION_PENDING): not the app's `del.webToo`. */}
      <p className="small">{t('web.delStatusHere')}</p>
      <Button variant="primary" className="mt" onClick={signOutAfterDeletion}>{t('web.delSignOut')}</Button>
    </section>
  );
}

/** One owned group: automatic (as shown once by the server) or a member I choose (design ownedHandover). */
function Successor({ owned, picked, disabled, onPick }: { owned: Owned; picked: string; disabled: boolean; onPick(userId: string): void }) {
  const t = useT();
  const { group, members, preview } = owned;
  const id = `del-succ-${group.groupId}`;
  const autoName = preview.outcome === 'TRANSFER' ? members.find((m) => m.userId === preview.userId)?.displayName : undefined;
  const auto = preview.outcome === 'ARCHIVE' ? t('web.delAutoNone') : autoName ? t('web.delAuto', { name: autoName }) : t('web.delAutoUnknown');
  return (
    <div className="prop">
      <label className="pk" htmlFor={members.length ? id : undefined}><Orb color={group.color} groupId={group.groupId} size={22} />{group.name}</label>
      <div className="pv">
        {members.length ? (
          <select id={id} className="field sm" value={picked} disabled={disabled} onChange={(e) => onPick(e.target.value)}>
            <option value="">{auto}</option>
            {members.map((m) => <option key={m.userId} value={m.userId}>{`${m.displayName} · ${t(roleKey(m.role))}`}</option>)}
          </select>
        ) : <span>{t('del.archive')}</span>}
      </div>
    </div>
  );
}
