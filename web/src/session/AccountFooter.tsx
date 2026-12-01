import { Button } from '../components/Button';
import { Icon } from '../components/Icon';
import { useT } from '../i18n/I18nProvider';
import { useSession } from './SessionProvider';

/** `ji•••@gmail.com`: enough to recognise the account on a shared screen (design web nav). */
export function maskEmail(email: string): string {
  const at = email.lastIndexOf('@');
  if (at <= 0) return email;
  return Array.from(email.slice(0, at)).slice(0, 2).join('') + '•••' + email.slice(at);
}

/** Bottom of the side nav: who is signed in, and sign out (design `.web-nav .me`). */
export function AccountFooter() {
  const t = useT();
  const { state, signOut } = useSession();
  if (state.status !== 'signedIn') return null;
  const { displayName, email } = state.profile;
  return (
    <>
      <span className="avatar sm" aria-hidden="true">{Array.from(displayName.trim())[0] ?? <Icon name="user" size={16} />}</span>
      <span className="me-text">
        <span className="me-n">{displayName}</span>
        {email ? <span className="muted me-e">{maskEmail(email)}</span> : null}
      </span>
      {/* Folded to icons, only the icon shows: its name stays (nav-label) and shows beside it like the links' (nav-tip). */}
      <span className="tip-host me-out-host">
        <Button size="sm" icon="logout" className="me-out" onClick={() => { void signOut(); }}><span className="nav-label">{t('set.logout')}</span></Button>
        <span className="nav-tip" aria-hidden="true">{t('set.logout')}</span>
      </span>
    </>
  );
}
