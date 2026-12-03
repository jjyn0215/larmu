import { useEffect, useRef, useState } from 'react';
import { newIdempotencyKey, type ApiClient } from '../api';
import type { RouteDef } from '../app/routes';
import { Button } from '../components/Button';
import { LoadProblem } from '../components/LoadProblem';
import { useT } from '../i18n/I18nProvider';
import type { StringKey } from '../i18n/strings';
import { useToast } from '../layout/Toaster';
import { inAppBrowser } from '../platform/inAppBrowser';
import { isOnline } from '../platform/online';
import { navigate } from '../router/router';
import { useLoad } from '../schedules/data';
import { SignInForm, SignupPanel } from '../session/LoginPage';
import { useSession } from '../session/SessionProvider';
import { forgetInviteToken, heldInviteToken, holdInviteToken, INVITE_TOKEN } from './inviteToken';
import { isAndroid, openInAppUrl } from './openInApp';
import { Orb } from './Orb';


/** Why a preview failed, without the next step (the problem screen says that on its own line). */
const PREVIEW_ERRORS: Record<number, StringKey> = { 404: 'web.inv.notFoundWhy', 410: 'web.inv.goneWhy', 429: 'web.inv.tooMany' };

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
 * `/invite#<token>` (user decision 2026-10-23: invites are accepted on the web too). The token goes to memory and the address
 * becomes `/invite` on the first render (review H1). Open to signed-out visitors, who sign in —
 * or sign up — here first: the server's preview needs a session (its failure budget is per account). Then the preview
 * (`POST /invites/preview`, the token in the body only), what joining shares, and “가입하기” (`POST /invites/accept`) or
 * “거절” (nothing sent). Joining starts with every alarm off (FR-005); the group opens and the token leaves the address bar.
 */
export default function InvitePage({ route }: { route: RouteDef }) {
  const t = useT();
  const { state, signup, api } = useSession();
  const [token, setToken] = useState(takeInviteToken);
  useEffect(() => {
    navigate('/invite', { replace: true }); // tell the router the address changed (no fragment any more)
    // Another invite link opened in this same tab changes only the fragment: no new page load, so the token is taken again
    // here — the last link's group must never stay with “가입하기” (web-check bug 3).
    const onHash = () => {
      if (!window.location.hash.replace(/^#/, '')) return;
      setToken(takeInviteToken());
      navigate('/invite', { replace: true });
    };
    window.addEventListener('hashchange', onHash);
    return () => window.removeEventListener('hashchange', onHash);
  }, []);
  return (
    <>
      <div className="web-head">
        <h1 tabIndex={-1}>{t(route.title)}</h1>
      </div>
      {token === 'bad' || token === 'none' ? null : <OpenInApp token={token} />}
      {token === 'bad' || token === 'none' ? (
        <InviteProblem why={token === 'bad' ? 'web.inv.badLink' : 'web.inv.reopen'} />
      )
        : state.status !== 'signedIn' ? (
          signup ? <SignupPanel level={2} /> : (
            <section className="panel glass invite-panel login-panel">
              <SignInForm />
            </section>
          )
        ) : <InviteCard key={token} api={api} token={token} />}
    </>
  );
}

/**
 * “앱에서 열기” (user decision 2026-12-03), on Android only (an intent opens nothing on a desktop or iOS): the same invite in the
 * app, signed in or not; joining here stays as it is. In an app's web view the intent may be refused (KakaoTalk…): one line
 * says to use another browser then — the way there is the in-app notice below, before signing in.
 */
function OpenInApp({ token }: { token: string }) {
  const t = useT();
  const [where] = useState(() => ({ android: isAndroid(), inApp: inAppBrowser() !== null }));
  const href = where.android ? openInAppUrl(token) : null;
  if (!href) return null;
  return (
    <div className="invite-app">
      {/* A link, not a script: the browser hands the intent to the system; this page goes nowhere itself. */}
      <a className="btn btn-glass" href={href}>{t('web.inv.openApp')}</a>
      {where.inApp ? <p className="muted small">{t('web.inv.openAppInApp')}</p> : null}
    </div>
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

  return (
    <section className="panel glass invite-panel" aria-labelledby="inv-group">
      {/* The server works the colour out: someone not yet in the group has no group ID (S1-d8); an older server sends none. */}
      {p.orb != null ? <Orb color={p.orb} groupId="" size={48} /> : null}
      <h2 id="inv-group">{p.groupName}</h2>
      {/* Who asked, then how many are in it — one fact per line (copy-diet §3 B); the link's end is the error's business. */}
      {p.inviterDisplayName ? <p className="muted small">{t('web.inv.from', { name: p.inviterDisplayName })}</p> : null}
      <p className="muted small">{t('web.grp.members', { n: p.memberCount })}</p>
      {p.alreadyMember ? (
        <>
          <p>{t('web.inv.already')}</p>
          <div className="head-acts mt"><Button variant="primary" onClick={() => { void accept(true); }} disabled={busy}>{t('web.inv.openGroup')}</Button></div>
        </>
      ) : (
        <>
          <p className="small mt">{t('web.inv.sharedLine')}</p>
          {/* How many, never which: titles, times and days stay with the group's members (PRD 5.3, S1-d8). */}
          {p.alarmCount ? <h3 className="small mt">{t('inv.alarmsN', { n: p.alarmCount })}</h3> : null}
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
        <p role="alert">{t(next ?? why)}</p>
        {retry ? <Button onClick={retry}>{t('exp.retry')}</Button>
          : <Button onClick={() => navigate('/schedules')}>{t('web.err.toSchedules')}</Button>}
      </div>
    </section>
  );
}
