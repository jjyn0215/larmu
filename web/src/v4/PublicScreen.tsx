import { Suspense, useEffect, useLayoutEffect, type ReactNode } from 'react';
import type { RouteDef } from '../app/routes';
import { useI18n } from '../i18n/I18nProvider';
import { ConnectionBand } from '../session/ConnectionBand';
import { useSession } from '../session/SessionProvider';
import { LoginCard } from './LoginCard';
import './SessionDialogs';
import './v4.css';
import './login.css';

/**
 * Before signing in, in web v4 (docs/web-v4-plan.md V7): the sky and one card on it — the sign-in (or sign-up) card, the invite
 * page's own when it is the address (route.v4, signed out: its sign-in under its title), or one line while the cookie session
 * is being checked or on the way back from Google. [leaving]: the session is over and the landing is next (its dialog over the
 * sky). The connection band on top, as on every page. Its own chunk: with the flag off the old public frame shows.
 */
export default function PublicScreen({ route, leaving = false, path, onArrive }: {
  route: RouteDef | null; leaving?: boolean;
  /** The page shown (its route's path, or the address's for the sign-in) and the app's call once it is there: focus then. */
  path?: string; onArrive?(path: string): void;
}) {
  const { t } = useI18n();
  const session = useSession();
  useLayoutEffect(() => {
    document.documentElement.classList.add('v4');
    return () => document.documentElement.classList.remove('v4');
  }, []);
  const Page = route?.public ? route.v4 ?? null : null;
  return (
    <div className="pub4">
      <div className="sky" aria-hidden="true" />
      <div className="pub4-bands"><ConnectionBand /></div>
      {leaving ? null
        : Page && route ? <Suspense fallback={null}><Shown path={path} onArrive={onArrive}><Page route={route} /></Shown></Suspense>
        : session.state.status === 'checking' ? (
          // Back from Google's sign-in, the wait is the sign-in itself (not “checking”).
          <main id="main" tabIndex={-1} className="pub4-wait"><p role="status">{t(session.arriving ? 'web.signingIn' : 'web.checkingSession')}</p></main>
        ) : <Shown path={path} onArrive={onArrive}><LoginCard /></Shown>}
    </div>
  );
}

/** The page is there (its chunk loaded and mounted): the app moves focus to its heading if a page change asked for it. */
function Shown({ path, onArrive, children }: { path?: string; onArrive?(path: string): void; children: ReactNode }) {
  useEffect(() => { if (path && onArrive) onArrive(path); }, [path, onArrive]);
  return <>{children}</>;
}
