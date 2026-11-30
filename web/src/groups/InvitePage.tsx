import { useEffect, useRef, useState } from 'react';
import { newIdempotencyKey, type ApiClient } from '../api';
import type { RouteDef } from '../app/routes';
import { Button } from '../components/Button';
import { LoadProblem } from '../components/LoadProblem';
import { useT } from '../i18n/I18nProvider';
import type { StringKey } from '../i18n/strings';
import { useToast } from '../layout/Toaster';
import { isOnline } from '../platform/online';
import { navigate } from '../router/router';
import { useLoad } from '../schedules/data';
import { SignInForm, SignupPanel } from '../session/LoginPage';
import { useSession } from '../session/SessionProvider';
import { forgetInviteToken, heldInviteToken, holdInviteToken } from './inviteToken';
import { Orb } from './Orb';

/** The token of `https://larmu.app/invite#<token>`: only in the fragment (never sent in a URL or logged, m4-api-gap 2.3). */
const TOKEN = /^[A-Za-z0-9_-]{16,64}$/;

/** Why a preview failed, without the next step (the problem screen says that on its own line). */
const PREVIEW_ERRORS: Record<number, StringKey> = { 404: 'web.inv.notFoundWhy', 410: 'web.inv.goneWhy', 429: 'web.inv.tooMany' };

/**
 * The invite token, in this page's memory only (review H1, `inviteToken.ts`): Firebase's sign-in popup sends `location.href`
 * to its auth domain as `redirectUrl`, so a token left in the fragment would leave the browser when someone signs in here. The
 * first render moves it out of the address bar (`/invite`, replace); a reload therefore loses it — the page asks to open the
 * link again. 'none': no token (reload, plain /invite); 'bad': not an invite token; else the token.
 */
function takeInviteToken(): string | 'none' | 'bad' {
  const fromHash = window.location.hash.replace(/^#/, '');
  if (fromHash) {
    window.history.replaceState(window.history.state, '', '/invite'); // before anything (the Google popup) can read the address
    holdInviteToken(TOKEN.test(fromHash) ? fromHash : null);
    return heldInviteToken() ?? 'bad';
  }
  return heldInviteToken() ?? 'none';
}

/**
 * `/invite#<token>` (user decision 2026-10-23: invites are accepted on the web too). The token goes to memory and the address
 * becomes `/invite` on the first render (review H1). Open to signed-out visitors, who sign in —
 * or sign up — here first: the server's preview needs a session (its failure budget is per account). Then the preview
 * (`POST /invites/preview`, the token in the body only), what joining shares, and “가입하기” (`POST /invites/accept`) or
 * “거절” (nothing sent). Joining starts with every alarm off (FR-005); the group opens and the token leaves the address bar.
 */
export default function InvitePage({ route }: { route: RouteDef }) {
  const t = useT();
  const { state, signup, api } = useSession();
  const [token] = useState(takeInviteToken);
  useEffect(() => { navigate('/invite', { replace: true }); }, []); // tell the router the address changed (no fragment any more)
  return (
    <>
      <div className="web-head">
        <h1 tabIndex={-1}>{t(route.title)}</h1>
      </div>
      {token === 'bad' || token === 'none' ? (
        <InviteProblem why={token === 'bad' ? 'web.inv.badLink' : 'web.inv.reopen'} />
      )
        : state.status !== 'signedIn' ? (
          signup ? <SignupPanel level={2} /> : (
            <section className="panel glass invite-panel login-panel">
              <p>{t('web.inv.signedOut')}</p>
              <SignInForm />
            </section>
          )
        ) : <InviteCard api={api} token={token} />}
    </>
  );
}

function InviteCard({ api, token }: { api: ApiClient; token: string }) {
  const t = useT();
  const toast = useToast();
  const preview = useLoad(() => api.previewInvite(token), [api, token]);
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState<string | null>(null);
  /** One key per join until it is answered (a press after no answer repeats the same write). */
  const attempt = useRef<string | null>(null);

  if (preview.status === 'loading') return <p className="muted" role="status">{t('web.loading')}</p>;
  if (preview.status === 'error') {
    const why = PREVIEW_ERRORS[preview.failure.status ?? 0];
    // Gone, not found or too many tries: this link and what next; anything else is the connection's or the server's.
    if (why) {
      return <InviteProblem why={why} next={why === 'web.inv.tooMany' ? undefined : 'web.inv.askNew'}
        retry={why === 'web.inv.tooMany' ? preview.reload : undefined} />;
    }
    return <section className="panel glass invite-panel"><LoadProblem failure={preview.failure} onRetry={preview.reload} /></section>;
  }
  const p = preview.value;
  const days = Math.max(1, Math.ceil((Date.parse(p.expiresAt) - Date.now()) / 86_400_000));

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
      setProblem(r.code === 'GROUP_FULL' ? t('web.inv.full') : r.code === 'GROUP_LIMIT_EXCEEDED' ? `${t('lim.grpTitle')} · ${t('lim.grpBody')}`
        : r.status === 410 ? `${t('web.inv.goneWhy')} ${t('web.inv.askNew')}` : r.status === 404 ? `${t('web.inv.notFoundWhy')} ${t('web.inv.askNew')}`
        : r.status === 429 ? t('web.inv.tooMany')
        : t('web.inv.joinFailed', { code: r.code }));
    } finally {
      setBusy(false);
    }
  };

  return (
    <section className="panel glass invite-panel" aria-labelledby="inv-group">
      {/* The server works the colour out: someone not yet in the group has no group ID (S1-d8); an older server sends none. */}
      {p.orb != null ? <Orb color={p.orb} groupId="" size={48} /> : null}
      <h2 id="inv-group">{p.groupName}</h2>
      <p className="muted small">{p.inviterDisplayName ? t('inv.meta', { name: p.inviterDisplayName, n: p.memberCount, d: days }) : t('web.inv.metaAnon', { n: p.memberCount, d: days })}</p>
      {p.alreadyMember ? (
        <>
          <p>{t('web.inv.already')}</p>
          <div className="head-acts mt"><Button variant="primary" onClick={() => { void accept(true); }} disabled={busy}>{t('web.inv.openGroup')}</Button></div>
        </>
      ) : (
        <>
          <h3 className="small mt">{t('inv.shared')}</h3>
          <ul className="rules">{(['inv.shared1', 'inv.shared2', 'inv.shared3', 'inv.shared4'] as const).map((k) => <li key={k}>{t(k)}</li>)}</ul>
          {/* How many, never which: titles, times and days stay with the group's members (PRD 5.3, S1-d8). */}
          {p.alarmCount ? <h3 className="small mt">{t('inv.alarmsN', { n: p.alarmCount })}</h3> : null}
          <p className="small mt"><b>{t('inv.noRingYet')}</b> · {t('inv.joinedSub')}</p>
          <div className="head-acts mt">
            <Button onClick={() => { forgetInviteToken(); toast.show(t('inv.declined')); navigate('/schedules', { replace: true }); }} disabled={busy}>{t('inv.decline')}</Button>
            <Button variant="primary" onClick={() => { void accept(false); }} disabled={busy} aria-busy={busy || undefined}>{t('inv.join')}</Button>
          </div>
        </>
      )}
      {problem ? <p className="notice-line problem" role="alert">{problem}</p> : null}
    </section>
  );
}

/**
 * An invite that cannot be used (design/web-v2 오류·빈 상태): a heading, why (announced), what to do about it — ask the person who
 * invited for a new link — and the one action: try again when it was only too many tries, else back to the schedules.
 */
function InviteProblem({ why, next, retry }: { why: StringKey; next?: StringKey; retry?: () => void }) {
  const t = useT();
  return (
    <section className="panel glass invite-panel" aria-labelledby="inv-problem">
      <div className="empty-state">
        <h2 id="inv-problem">{t('web.inv.cantUse')}</h2>
        <p role="alert">{t(why)}</p>
        {next ? <p>{t(next)}</p> : null}
        {retry ? <Button onClick={retry}>{t('exp.retry')}</Button>
          : <Button onClick={() => navigate('/schedules')}>{t('web.err.toSchedules')}</Button>}
      </div>
    </section>
  );
}
