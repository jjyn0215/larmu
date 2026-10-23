import type { RouteDef } from '../app/routes';
import { Icon } from '../components/Icon';
import { useT } from '../i18n/I18nProvider';

/** The token of `https://larmu.app/invite#<token>`: only in the fragment, so it never reaches a server log (m4-api-gap 2.3). */
export function inviteTokenFromHash(hash: string = window.location.hash): string | null {
  const token = hash.replace(/^#/, '');
  return /^[A-Za-z0-9_-]{16,512}$/.test(token) ? token : null;
}

/**
 * `/invite#<token>` opened in a browser (no app, or a PC). Open to signed-out visitors.
 *
 * Boundary — **waiting for the user's decision** on accepting invites and signing up on the web: when allowed, this page
 * reads [inviteTokenFromHash], shows `POST /invites/preview` (body only, never in a URL) and joins with `POST /invites/accept`,
 * and people without an account go through `POST /account/enroll` (16+, policy versions) first. Until then nothing is sent:
 * the page says to open the link in the app, and the token stays in the address bar only.
 */
export default function InvitePage({ route }: { route: RouteDef }) {
  const t = useT();
  return (
    <>
      <div className="web-head">
        <h1 tabIndex={-1}>{t(route.title)}</h1>
      </div>
      <section className="panel glass invite-panel" aria-label={t(route.title)}>
        <Icon name="phone" size={28} />
        <p>{t('web.inv.inApp')}</p>
        <ul className="rules">
          <li>{t('il.r1')}</li>
          <li>{t('il.r3')}</li>
        </ul>
      </section>
    </>
  );
}
