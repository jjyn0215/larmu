import { lazy, Suspense, useCallback, useContext, useEffect, useMemo, useRef, type ReactNode } from 'react';
import { focusElement } from '../a11y/focus';
import { I18nProvider, useT } from '../i18n/I18nProvider';
import type { Lang } from '../i18n/strings';
import { AppShell } from '../layout/AppShell';
import { PublicShell } from '../layout/PublicShell';
import { ShellStatusContext } from '../layout/shellStatus';
import type { NavItem } from '../layout/SideNav';
import { ToastProvider } from '../layout/Toaster';
import type { RingingEnv } from '../ringing/env';
import { RingingEnvContext } from '../ringing/envContext';
import { useNotificationPermission } from '../ringing/permission';
import { useRingOn } from '../ringing/settings';
import { navigate, useLocation } from '../router/router';
import { AccountFooter } from '../session/AccountFooter';
import type { IdTokenSource } from '../session/googleSignIn';
import { LoginPage } from '../session/LoginPage';
import { ConnectionBand } from '../session/ConnectionBand';
import { ReplacedBand } from '../session/ReplacedBand';
import { SessionProvider, useSession } from '../session/SessionProvider';
import { HOME, LOGIN, matchRoute, nextAfterLogin, ROUTES } from './routes';

/** The W8 scheduler loads only for a browser with ringing on (most never turn it on): its own chunk. */
const RingRuntime = lazy(() => import('../ringing/RingRuntime').then((m) => ({ default: m.RingRuntime })));

export interface AppProps {
  lang?: Lang;
  /** Network and Google sign-in doubles (tests, the development mock). */
  fetch?: typeof fetch;
  tokenSource?: IdTokenSource;
  /** Browser ringing platform double (the development mock: no real SSE). */
  ringingEnv?: RingingEnv;
}

/** The web has one light look (design/web-v3 1안): no sky stage, theme switch or ripple any more. */
export function App({ lang, fetch, tokenSource, ringingEnv }: AppProps) {
  return (
    <I18nProvider lang={lang}>
      <ToastProvider>
        <SessionProvider fetch={fetch} tokenSource={tokenSource}>
          <RingingEnvContext.Provider value={ringingEnv ?? null}>
            <AppRoutes />
          </RingingEnvContext.Provider>
        </SessionProvider>
      </ToastProvider>
    </I18nProvider>
  );
}

const NAV: readonly NavItem[] = ROUTES.flatMap((r) => (r.nav ? [{ path: r.path, ...r.nav }] : []));

const focusHeading = () => focusElement(document.querySelector<HTMLElement>('#main h1') ?? document.getElementById('main'));

/**
 * Session gate, then route → page inside the shell. Signed out, every URL shows the sign-in page and keeps its address, so
 * the same page (and `?peek=`) opens after signing in. Unknown paths go home (replace). On a page change by link or
 * Back/Forward, and after signing in, focus moves to the new page's <h1> (README 접근성) and the document title follows;
 * query changes (?peek) do not move it.
 */
export function AppRoutes() {
  const t = useT();
  const session = useSession();
  const outer = useContext(ShellStatusContext);
  const location = useLocation();
  const route = useMemo(() => matchRoute(location.pathname), [location.pathname]);
  const signedIn = session.state.status === 'signedIn';
  const userId = session.state.status === 'signedIn' ? session.state.profile.userId : null;
  // This browser's ringing setting and notification permission, live (W7); a test may pass a fixed status instead.
  const [ringEnabled] = useRingOn(userId);
  const notificationPermission = useNotificationPermission();
  const status = useMemo(() => ({ ...(outer ?? { ringEnabled, notificationPermission }), signedIn }),
    [outer, ringEnabled, notificationPermission, signedIn]);
  const { reloadProfile } = session;
  const accountMismatch = useCallback(() => { void reloadProfile(); }, [reloadProfile]); // W13 completes this (all tabs, caches)

  useEffect(() => {
    // Signed in: the sign-in address goes on to its checked `next` (or home); unknown addresses go home.
    if (signedIn && location.pathname.replace(/\/+$/, '') === LOGIN) navigate(nextAfterLogin(location.search), { replace: true });
    else if (signedIn && !route) navigate(HOME, { replace: true });
  }, [route, signedIn, location.pathname, location.search]);

  useEffect(() => {
    // Leaving (the session is over, the landing is next): the name only — never the sign-in page's title on the way.
    document.title = session.state.status === 'leaving' ? t('appName')
      : (signedIn || route?.public) && route ? `${t(route.title)} - ${t('appName')}` : t('web.login.title');
  }, [route, signedIn, session.state.status, t]);

  /**
   * A page whose chunk is still loading has no heading yet (the old page may still be in the DOM, hidden by Suspense): its
   * heading takes focus when the page has mounted ([Arrived] reports the path).
   */
  const shownPath = useRef<string | null>(null);
  const focusPending = useRef<string | null>(null);
  useEffect(() => {
    if (location.action !== 'PUSH' && location.action !== 'POP') return;
    const path = route?.path ?? location.pathname;
    if (!signedIn || shownPath.current === path) focusHeading(); // signed out: the sign-in or invite page, never lazy
    else focusPending.current = path;
    if (location.action === 'PUSH') window.scrollTo(0, 0);
    // Only the path: `?peek=` and other query state keep focus where it is.
  }, [location.pathname]);
  const arrived = useCallback((path: string) => {
    shownPath.current = path;
    if (focusPending.current !== path) return;
    focusPending.current = null;
    focusHeading();
  }, []);

  // Signing in (not the first check) or a session that ended: the heading of what is shown now takes focus.
  const wasSignedIn = useRef<boolean | null>(null);
  useEffect(() => {
    if (session.state.status === 'checking') return;
    if (!signedIn) shownPath.current = null;
    if (wasSignedIn.current !== null && wasSignedIn.current !== signedIn) {
      const path = route?.path ?? null;
      if (!signedIn || !path || shownPath.current === path) focusHeading();
      else focusPending.current = path;
    }
    wasSignedIn.current = signedIn;
  }, [session.state.status, signedIn]);

  // The session is over and the landing is next (after a dialog or the clean-up): an empty public frame, not the sign-in page.
  if (session.state.status === 'leaving') return <PublicShell>{null}</PublicShell>;
  if (!signedIn) {
    return (
      <ShellStatusContext.Provider value={status}>
        {/* Before signing in: the public site's frame, no ringing status (design/web-v3 로그인 전). */}
        <PublicShell>
          <ConnectionBand />
          {route?.public ? (
            <Suspense fallback={null}><route.Page route={route} /></Suspense>
          ) : session.state.status === 'checking'
            // Back from Google's sign-in, the wait is the sign-in itself (not “checking”).
            ? <p className="muted center-note" role="status">{t(session.arriving ? 'web.signingIn' : 'web.checkingSession')}</p>
            : <LoginPage />}
        </PublicShell>
      </ShellStatusContext.Provider>
    );
  }
  if (!route) return null;
  return (
    <ShellStatusContext.Provider value={status}>
      <AppShell nav={NAV} current={route.path} navFooter={<AccountFooter />}>
        {userId && ringEnabled ? (
          <Suspense fallback={null}><RingRuntime key={userId} api={session.api} userId={userId} onAccountMismatch={accountMismatch} /></Suspense>
        ) : null}
        <ConnectionBand />
        <ReplacedBand />
        <Suspense fallback={null}>
          {/* A page arriving fades in (web v3: screen changes are the one motion besides menus, the peek and dialogs). */}
          <div key={route.path} className="page-in">
            <Arrived path={route.path} onArrive={arrived}>
              {/* Keyed on the account: nothing loaded for another account survives a switch. */}
              <route.Page key={session.accountKey} route={route} />
            </Arrived>
          </div>
        </Suspense>
      </AppShell>
    </ShellStatusContext.Provider>
  );
}

/** Reports its page's path once the page has mounted (after a lazy page's chunk loaded), so focus can move to its heading. */
function Arrived({ path, onArrive, children }: { path: string; onArrive(path: string): void; children: ReactNode }) {
  useEffect(() => { onArrive(path); }, [onArrive, path]);
  return <>{children}</>;
}
