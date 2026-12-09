import { lazy, Suspense, useCallback, useContext, useEffect, useMemo, useRef, type ReactNode } from 'react';
import { focusElement } from '../a11y/focus';
import { I18nProvider, useI18n } from '../i18n/I18nProvider';
import type { Lang } from '../i18n/strings';
import { AppShell } from '../layout/AppShell';
import { BandsProvider } from '../layout/Bands';
import { PublicShell } from '../layout/PublicShell';
import { ShellStatusContext } from '../layout/shellStatus';
import type { NavItem } from '../layout/SideNav';
import { ToastProvider } from '../layout/Toaster';
import type { RingingEnv } from '../ringing/env';
import { RingingEnvContext } from '../ringing/envContext';
import { useNotificationPermission } from '../ringing/permission';
import { useRingOn } from '../ringing/settings';
import { navigate, useLocation } from '../router/router';
import { AccountMenu } from '../session/AccountMenu';
import type { IdTokenSource } from '../session/googleSignIn';
import { LoginPage } from '../session/LoginPage';
import { ConnectionBand } from '../session/ConnectionBand';
import { ReplacedBand } from '../session/ReplacedBand';
import { SessionProvider, useSession } from '../session/SessionProvider';
import { uiV4 } from './config';
import { HOME, LOGIN, matchRoute, nextAfterLogin, ROUTES } from './routes';
import { UiV4Context } from './uiV4Context';

/** The W8 scheduler loads only for a browser with ringing on (most never turn it on): its own chunk. */
const RingRuntime = lazy(() => import('../ringing/RingRuntime').then((m) => ({ default: m.RingRuntime })));
/** The web v4 frame (docs/web-v4-plan.md V2): its own chunk with B2's stylesheets, loaded only with the ui=v4 flag. */
const V4Shell = lazy(() => import('../v4/Shell'));
/** Before signing in, with web v4 on (V7): the sky and its card; its own chunk. */
const V4Public = lazy(() => import('../v4/PublicScreen'));

export { UiV4Context } from './uiV4Context';

export interface AppProps {
  lang?: Lang;
  /** Network and Google sign-in doubles (tests, the development mock). */
  fetch?: typeof fetch;
  tokenSource?: IdTokenSource;
  /** Browser ringing platform double (the development mock: no real SSE). */
  ringingEnv?: RingingEnv;
  /** Web v4 on (`?ui=v4`, app/config.ts uiV4 by default; tests say it). */
  v4?: boolean;
}

/** The web has one light look (design/web-v3 1안): no sky stage, theme switch or ripple any more. */
export function App({ lang, fetch, tokenSource, ringingEnv, v4 = uiV4() }: AppProps) {
  return (
    <UiV4Context.Provider value={v4}>
    <I18nProvider lang={lang}>
      <ToastProvider>
        <SessionProvider fetch={fetch} tokenSource={tokenSource}>
          <RingingEnvContext.Provider value={ringingEnv ?? null}>
            <AppRoutes />
          </RingingEnvContext.Provider>
        </SessionProvider>
      </ToastProvider>
    </I18nProvider>
    </UiV4Context.Provider>
  );
}

const NAV: readonly NavItem[] = ROUTES.flatMap((r) => (r.nav ? [{ path: r.path, ...r.nav }] : []));
const V4_NAV = ROUTES.flatMap((r) => (r.nav ? [{ path: r.path, label: r.nav.label, id: r.id }] : []));

/** With web v4 on, the old screens that still show (the public frame, the sign-in page) keep to the old stylesheets (v4/v4.css). */
const Old = ({ v4, children }: { v4: boolean; children: ReactNode }) => (v4 ? <div data-v3="">{children}</div> : <>{children}</>);

const focusHeading = () => focusElement(document.querySelector<HTMLElement>('#main h1') ?? document.getElementById('main'));

/**
 * Session gate, then route → page inside the shell. Signed out, every URL shows the sign-in page and keeps its address, so
 * the same page (and `?peek=`) opens after signing in. Unknown paths go home (replace). On a page change by link or
 * Back/Forward, and after signing in, focus moves to the new page's <h1> (README 접근성) and the document title follows;
 * query changes (?peek) do not move it.
 */
export function AppRoutes() {
  const { t, follow } = useI18n();
  const v4 = useContext(UiV4Context);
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
  // Signed in, the account's language is shown (PRD 개정 16: an account setting, every device), for the session only — also when
  // the profile read again has another (changed on another device); signed out, this browser's again (I18nProvider.follow).
  const accountLanguage = session.state.status === 'signedIn' ? session.state.profile.uiLanguage : null;
  useEffect(() => { follow(accountLanguage); }, [accountLanguage, follow]);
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
  /** The same for web v4's pages before signing in (their own chunk, the invite's too): what they last reported. */
  const publicShown = useRef<string | null>(null);
  const focusPending = useRef<string | null>(null);
  useEffect(() => {
    if (location.action !== 'PUSH' && location.action !== 'POP') return;
    const path = route?.path ?? location.pathname;
    // Signed out: the old sign-in or invite page is never lazy; web v4's reports when it is there (V7 review).
    const shown = signedIn ? shownPath.current : publicShown.current;
    if ((!signedIn && !v4) || shown === path) focusHeading();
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
  const arrivedOut = useCallback((path: string) => {
    publicShown.current = path;
    if (focusPending.current !== path) return;
    focusPending.current = null;
    focusHeading();
  }, []);

  // Signing in (not the first check) or a session that ended: the heading of what is shown now takes focus.
  const wasSignedIn = useRef<boolean | null>(null);
  useEffect(() => {
    if (session.state.status === 'checking') return;
    if (!signedIn) shownPath.current = null;
    else publicShown.current = null;
    if (wasSignedIn.current !== null && wasSignedIn.current !== signedIn) {
      if (!signedIn && v4) {
        const path = route?.path ?? location.pathname;
        if (publicShown.current === path) focusHeading();
        else focusPending.current = path;
      } else {
        const path = route?.path ?? null;
        if (!signedIn || !path || shownPath.current === path) focusHeading();
        else focusPending.current = path;
      }
    }
    wasSignedIn.current = signedIn;
  }, [session.state.status, signedIn]);

  // The session is over and the landing is next (after a dialog or the clean-up): an empty public frame, not the sign-in page.
  if (session.state.status === 'leaving') {
    return v4 ? <Suspense fallback={null}><V4Public route={null} leaving /></Suspense> : <PublicShell>{null}</PublicShell>;
  }
  if (!signedIn && v4) {
    return (
      <ShellStatusContext.Provider value={status}>
        <Suspense fallback={null}><V4Public route={route} path={route?.path ?? location.pathname} onArrive={arrivedOut} /></Suspense>
      </ShellStatusContext.Provider>
    );
  }
  if (!signedIn) {
    return (
      <ShellStatusContext.Provider value={status}>
        {/* Before signing in: the public site's frame, no ringing status (design/web-v3 로그인 전). */}
        <Old v4={v4}>
        <PublicShell>
          <ConnectionBand />
          {route?.public ? (
            <Suspense fallback={null}><route.Page route={route} /></Suspense>
          ) : session.state.status === 'checking'
            // Back from Google's sign-in, the wait is the sign-in itself (not “checking”).
            ? <p className="muted center-note" role="status">{t(session.arriving ? 'web.signingIn' : 'web.checkingSession')}</p>
            : <LoginPage />}
        </PublicShell>
        </Old>
      </ShellStatusContext.Provider>
    );
  }
  let frame: ReactNode = null; // none for an unknown address on its way home
  if (route) {
    const Page = v4 && route.v4 ? route.v4 : route.Page;
    const content = (
      <>
        <ConnectionBand />
        <ReplacedBand />
        <Suspense fallback={null}>
          {/* A page arriving fades in (web v3: screen changes are the one motion besides menus, the peek and dialogs). */}
          <div key={route.path} className="page-in">
            <Arrived path={route.path} onArrive={arrived}>
              {/* Keyed on the account: nothing loaded for another account survives a switch. */}
              <Page key={session.accountKey} route={route} />
            </Arrived>
          </div>
        </Suspense>
      </>
    );
    frame = v4 ? (
      <Suspense fallback={null}>
        <V4Shell nav={V4_NAV} current={route.path} legacyPage={!route.v4}>{content}</V4Shell>
      </Suspense>
    ) : (
      <AppShell nav={NAV} current={route.path} navFooter={<AccountMenu />}>
        {content}
      </AppShell>
    );
  }
  return (
    <ShellStatusContext.Provider value={status}>
      {/* The frames' bands, shared with this browser's ringing (layout/Bands). */}
      <BandsProvider>
        {/*
          This browser's ringing (W8–W11) above the routes and the frame, whatever the flag: a page change, from an old page to
          a v4 one or back, never unmounts it (which would stop the scheduler and the sound, and end a press with noLeader).
          It draws nothing in place: its bands go to the stack, its screen and dialogs to the dialog host.
        */}
        {userId && ringEnabled ? (
          <Suspense fallback={null}><RingRuntime key={userId} api={session.api} userId={userId} onAccountMismatch={accountMismatch} /></Suspense>
        ) : null}
        {frame}
      </BandsProvider>
    </ShellStatusContext.Provider>
  );
}

/** Reports its page's path once the page has mounted (after a lazy page's chunk loaded), so focus can move to its heading. */
function Arrived({ path, onArrive, children }: { path: string; onArrive(path: string): void; children: ReactNode }) {
  useEffect(() => { onArrive(path); }, [onArrive, path]);
  return <>{children}</>;
}
