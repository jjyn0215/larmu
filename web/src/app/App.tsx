import { Suspense, useEffect, useMemo } from 'react';
import { focusElement } from '../a11y/focus';
import { I18nProvider, useT } from '../i18n/I18nProvider';
import type { Lang } from '../i18n/strings';
import { AppShell } from '../layout/AppShell';
import type { NavItem } from '../layout/SideNav';
import { navigate, useLocation } from '../router/router';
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

export function App({ lang, now }: { lang?: Lang; now?: () => Date }) {
  useEffect(() => installRipple(), []);
  return (
    <I18nProvider lang={lang}>
      <ThemeProvider now={now} phase={devPhase()}>
        <AppRoutes />
      </ThemeProvider>
    </I18nProvider>
  );
}

const NAV: readonly NavItem[] = ROUTES.flatMap((r) => (r.nav ? [{ path: r.path, ...r.nav }] : []));

/**
 * Route → page inside the shell. Unknown paths go home (replace). On a page change by link or Back/Forward, focus moves
 * to the new page's <h1> (README 접근성: 화면 전환 시 제목) and the document title follows; query changes (?peek) do not move it.
 */
export function AppRoutes() {
  const t = useT();
  const location = useLocation();
  const route = useMemo(() => matchRoute(location.pathname), [location.pathname]);

  useEffect(() => {
    if (!route) navigate(HOME, { replace: true });
  }, [route]);

  useEffect(() => {
    if (route) document.title = `${t(route.title)} · ${t('appName')}`;
  }, [route, t]);

  useEffect(() => {
    if (location.action !== 'PUSH' && location.action !== 'POP') return;
    focusElement(document.querySelector<HTMLElement>('#main h1') ?? document.getElementById('main'));
    if (location.action === 'PUSH') window.scrollTo(0, 0);
    // Only the path: `?peek=` and other query state keep focus where it is.
  }, [location.pathname]);

  if (!route) return null;
  return (
    <AppShell nav={NAV} current={route.path}>
      <Suspense fallback={null}>
        <route.Page route={route} />
      </Suspense>
    </AppShell>
  );
}
