import { useRef, useState } from 'react';
import { newIdempotencyKey, type ApiClient } from '../api';
import type { RouteDef } from '../app/routes';
import { Button } from '../components/Button';
import { useT } from '../i18n/I18nProvider';
import type { StringKey } from '../i18n/strings';
import { useToast } from '../layout/Toaster';
import { isOnline } from '../platform/online';
import { navigate, useLocation } from '../router/router';
import { useLoad } from '../schedules/data';
import { SignInForm, SignupPanel } from '../session/LoginPage';
import { useSession } from '../session/SessionProvider';

/** The token of `https://larmu.app/invite#<token>`: only in the fragment (never sent in a URL or logged, m4-api-gap 2.3). */
const TOKEN = /^[A-Za-z0-9_-]{16,64}$/;

const PREVIEW_ERRORS: Record<number, StringKey> = { 404: 'web.inv.notFound', 410: 'web.inv.gone', 429: 'web.inv.tooMany' };

/**
 * `/invite#<token>` (user decision 2026-10-23: invites are accepted on the web too). Open to signed-out visitors, who sign in —
 * or sign up — here first: the server's preview needs a session (its failure budget is per account). Then the preview
 * (`POST /invites/preview`, the token in the body only), what joining shares, and “가입하기” (`POST /invites/accept`) or
 * “거절” (nothing sent). Joining starts with every alarm off (FR-005); the group opens and the token leaves the address bar.
 */
export default function InvitePage({ route }: { route: RouteDef }) {
  const t = useT();
  const { state, signup, api } = useSession();
  const { hash } = useLocation();
  const token = hash.replace(/^#/, '');
  return (
    <>
      <div className="web-head">
        <h1 tabIndex={-1}>{t(route.title)}</h1>
      </div>
      {!TOKEN.test(token) ? <section className="panel glass invite-panel"><p className="notice-line problem" role="alert">{t('web.inv.badLink')}</p></section>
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
    const why = PREVIEW_ERRORS[preview.failure.status ?? 0] ?? 'web.loadFailed';
    return <section className="panel glass invite-panel"><p className="notice-line problem" role="alert">{t(why)}</p></section>;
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
        if (!member) toast.show(t('inv.joined', { name: r.value.name }));
        navigate(`/groups?g=${encodeURIComponent(r.value.groupId)}`, { replace: true });
        return;
      }
      if (r.kind === 'REAUTH') return;
      setProblem(r.code === 'GROUP_FULL' ? t('web.inv.full') : r.code === 'GROUP_LIMIT_EXCEEDED' ? `${t('lim.grpTitle')} · ${t('lim.grpBody')}`
        : r.status === 410 ? t('web.inv.gone') : r.status === 404 ? t('web.inv.notFound') : r.status === 429 ? t('web.inv.tooMany')
        : t('web.inv.joinFailed', { code: r.code }));
    } finally {
      setBusy(false);
    }
  };

  return (
    <section className="panel glass invite-panel" aria-labelledby="inv-group">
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
          <p className="small mt"><b>{t('inv.noRingYet')}</b> · {t('inv.joinedSub')}</p>
          <div className="head-acts mt">
            <Button onClick={() => { toast.show(t('inv.declined')); navigate('/schedules', { replace: true }); }} disabled={busy}>{t('inv.decline')}</Button>
            <Button variant="primary" onClick={() => { void accept(false); }} disabled={busy} aria-busy={busy || undefined}>{t('inv.join')}</Button>
          </div>
        </>
      )}
      {problem ? <p className="notice-line problem" role="alert">{problem}</p> : null}
    </section>
  );
}
