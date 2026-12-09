import { useState } from 'react';
import type { ApiClient } from '../api';
import type { RouteDef } from '../app/routes';
import { loadProblemKey } from '../components/LoadProblem';
import { Banner, Button, Orb, StateBlock, buttonClass } from '../ds';
import { isAndroid, openInAppUrl } from '../groups/openInApp';
import { useInviteJoin, useInviteToken } from '../groups/useGroup';
import { useI18n } from '../i18n/I18nProvider';
import type { StringKey } from '../i18n/strings';
import { inAppBrowser } from '../platform/inAppBrowser';
import { navigate } from '../router/router';
import { useSession } from '../session/SessionProvider';
import { LoginCard } from './LoginCard';
import './groups.css';

/** Why a preview failed, without the next step (the problem says that on its own line). */
const PREVIEW_ERRORS: Record<number, StringKey> = { 404: 'web.inv.notFoundWhy', 410: 'web.inv.goneWhy', 429: 'web.inv.tooMany' };

/**
 * The invite page in web v4, signed in (docs/web-v4-plan.md V5): the group the link is for (orb, name, who asked, how many,
 * how many alarms — never which), then join or decline; a member already is offered the group; an unusable link says why and
 * what to do. On Android, “앱에서 열기” opens the same invite in the app. The token and joining are the old page's
 * (groups/useGroup useInviteToken, useInviteJoin): out of the address at once, in memory only. Signed out (V7), the sign-in
 * card on the sky under the invite's title.
 */
export default function InviteScreen({ route }: { route: RouteDef }) {
  const { t } = useI18n();
  const { api, state } = useSession();
  const token = useInviteToken();
  if (state.status !== 'signedIn') {
    // Signed out (V7): on the sky, signing in (or up) under the invite's title — the server's preview needs a session. The
    // token stays in memory meanwhile; “앱에서 열기” on Android as signed in.
    if (token === 'bad' || token === 'none') {
      return (
        <main id="main" tabIndex={-1} className="panel lcard one">
          <div className="lc-a"><h1 tabIndex={-1}>{t(route.title)}</h1><Problem why={token === 'bad' ? 'web.inv.badLink' : 'web.inv.reopen'} /></div>
        </main>
      );
    }
    return <LoginCard title={t(route.title)} extra={<OpenInApp token={token} />} />;
  }
  return (
    <>
      <header className="mh"><h1 tabIndex={-1}>{t(route.title)}</h1></header>
      {token === 'bad' || token === 'none' ? <Problem why={token === 'bad' ? 'web.inv.badLink' : 'web.inv.reopen'} />
        : <><OpenInApp token={token} /><InviteCard key={token} api={api} token={token} /></>}
    </>
  );
}

/** “앱에서 열기”, on Android only (an intent opens nothing elsewhere); in an app's web view one line says to try another browser. */
function OpenInApp({ token }: { token: string }) {
  const { t } = useI18n();
  const [where] = useState(() => ({ android: isAndroid(), inApp: inAppBrowser() !== null }));
  const href = where.android ? openInAppUrl(token) : null;
  if (!href) return null;
  return (
    <div className="inv-app">
      {/* A link, not a script: the browser hands the intent to the system. */}
      <a className={buttonClass('secondary')} href={href}>{t('web.inv.openApp')}</a>
      {where.inApp ? <p className="g-empty">{t('web.inv.openAppInApp')}</p> : null}
    </div>
  );
}

function InviteCard({ api, token }: { api: ApiClient; token: string }) {
  const { t } = useI18n();
  const j = useInviteJoin(api, token);
  if (j.preview.status === 'loading') return <StateBlock kind="loading" />;
  if (j.preview.status === 'error') {
    const why = PREVIEW_ERRORS[j.preview.failure.status ?? 0];
    if (why) return <Problem why={why} next={why === 'web.inv.tooMany' ? undefined : 'web.inv.askNew'} retry={why === 'web.inv.tooMany' ? j.preview.reload : undefined} />;
    return <StateBlock kind="error" title={t(loadProblemKey(j.preview.failure))} onRetry={j.preview.reload} />;
  }
  const p = j.preview.value;
  return (
    <section className="inv-card" aria-labelledby="inv-group">
      {/* The server works the colour out: someone not yet in the group has no group ID (S1-d8); an older server sends none. */}
      {p.orb != null ? <Orb color={p.orb} groupId="" size="big" /> : null}
      <h2 id="inv-group">{p.groupName}</h2>
      {p.inviterDisplayName ? <p className="inv-line">{t('web.inv.from', { name: p.inviterDisplayName })}</p> : null}
      <p className="inv-line">{t('web.grp.members', { n: p.memberCount })}</p>
      {p.alreadyMember ? (
        <>
          <p>{t('web.inv.already')}</p>
          <div className="inv-acts"><Button variant="primary" loading={j.busy} onClick={() => { void j.accept(true); }}>{t('web.inv.openGroup')}</Button></div>
        </>
      ) : (
        <>
          <p>{t('web.inv.sharedLine')}</p>
          {/* How many, never which: titles, times and days stay with the group's members (PRD 5.3, S1-d8). */}
          {p.alarmCount ? <p className="inv-line">{t('inv.alarmsN', { n: p.alarmCount })}</p> : null}
          <div className="inv-acts">
            <Button onClick={j.decline} disabled={j.busy}>{t('inv.decline')}</Button>
            <Button variant="primary" loading={j.busy} onClick={() => { void j.accept(false); }}>{t('inv.join')}</Button>
          </div>
        </>
      )}
      {j.problem ? <Banner tone="req" icon="alert" role="alert">{j.problem}</Banner> : null}
    </section>
  );
}

/** A link that cannot be used: why, what to do (ask for a new link), and the one action. */
function Problem({ why, next, retry }: { why: StringKey; next?: StringKey; retry?: () => void }) {
  const { t } = useI18n();
  return (
    <StateBlock kind="error" icon="link" title={t('web.inv.cantUse')} body={t(next ?? why)}
      action={retry ? <Button icon="sync" onClick={retry}>{t('exp.retry')}</Button> : <Button onClick={() => navigate('/schedules')}>{t('web.err.toSchedules')}</Button>} />
  );
}
