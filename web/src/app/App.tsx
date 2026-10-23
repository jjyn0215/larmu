import { Suspense, useContext, useEffect, useMemo, useRef } from 'react';
import { focusElement } from '../a11y/focus';
import { I18nProvider, useT } from '../i18n/I18nProvider';
import type { Lang } from '../i18n/strings';
import { AppShell } from '../layout/AppShell';
import { defaultShellStatus, ShellStatusContext } from '../layout/shellStatus';
import type { NavItem } from '../layout/SideNav';
import { ToastProvider } from '../layout/Toaster';
import { navigate, useLocation } from '../router/router';
import { AccountFooter } from '../session/AccountFooter';
import type { IdTokenSource } from '../session/googleSignIn';
import { LoginPage } from '../session/LoginPage';
import { SessionProvider, useSession } from '../session/SessionProvider';
import { installRipple } from '../theme/ripple';
import type { Sky } from '../theme/sky';
import { SKY_ORDER } from '../theme/sky';
import { ThemeProvider } from '../theme/ThemeProvider';
import { HOME, matchRoute, ROUTES } from './routes';

/** Development only: `?sky=day` pins the stage for screenshots and contrast checks. */
function devPhase(): Sky | undefined {
  if (!import.meta.env.DEV) return undefined;
  const sky = new URLSearchParams(window.location.search).get('sky');
  return (SKY_ORDER as readonly string[]).includes(sky ?? '') ? (sky as Sky) : undefined;
}

export interface AppProps {
  lang?: Lang;
  now?: () => Date;
  /** Network and Google sign-in doubles (tests, the development mock). */
  fetch?: typeof fetch;
  tokenSource?: IdTokenSource;
}

export function App({ lang, now, fetch, tokenSource }: AppProps) {
  useEffect(() => installRipple(), []);
  return (
    <I18nProvider lang={lang}>
      <ThemeProvider now={now} phase={devPhase()}>
        <ToastProvider>
          <SessionProvider fetch={fetch} tokenSource={tokenSource}>
            <AppRoutes />
          </SessionProvider>
        </ToastProvider>
      </ThemeProvider>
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
  const outer = useContext(ShellStatusContext) ?? defaultShellStatus();
  const location = useLocation();
  const route = useMemo(() => matchRoute(location.pathname), [location.pathname]);
  const signedIn = session.state.status === 'signedIn';
  const status = useMemo(() => ({ ...outer, signedIn }), [outer, signedIn]);

  useEffect(() => {
    if (signedIn && !route) navigate(HOME, { replace: true });
  }, [route, signedIn]);

  useEffect(() => {
    document.title = (signedIn || route?.public) && route ? `${t(route.title)} · ${t('appName')}` : t('web.loginTitle');
  }, [route, signedIn, t]);

  useEffect(() => {
    if (location.action !== 'PUSH' && location.action !== 'POP') return;
    focusHeading();
    if (location.action === 'PUSH') window.scrollTo(0, 0);
    // Only the path: `?peek=` and other query state keep focus where it is.
  }, [location.pathname]);

  // Signing in (not the first check) or a session that ended: the heading of what is shown now takes focus.
  const wasSignedIn = useRef<boolean | null>(null);
  useEffect(() => {
    if (session.state.status === 'checking') return;
    if (wasSignedIn.current !== null && wasSignedIn.current !== signedIn) focusHeading();
    wasSignedIn.current = signedIn;
  }, [session.state.status, signedIn]);

  if (!signedIn) {
    return (
      <ShellStatusContext.Provider value={status}>
        <AppShell>
          {route?.public ? (
            <Suspense fallback={null}><route.Page route={route} /></Suspense>
          ) : session.state.status === 'checking'
            ? <p className="muted center-note" role="status">{t('web.checkingSession')}</p>
            : <LoginPage />}
        </AppShell>
      </ShellStatusContext.Provider>
    );
  }
  if (!route) return null;
  return (
    <ShellStatusContext.Provider value={status}>
      <AppShell nav={NAV} current={route.path} navFooter={<AccountFooter />}>
        <Suspense fallback={null}>
          {/* Keyed on the account: nothing loaded for another account survives a switch. */}
          <route.Page key={session.accountKey} route={route} />
        </Suspense>
      </AppShell>
    </ShellStatusContext.Provider>
  );
}
