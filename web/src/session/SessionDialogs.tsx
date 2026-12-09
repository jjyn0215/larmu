import { useRef, useSyncExternalStore, type ComponentType } from 'react';
import { Button } from '../components/Button';
import { Dialog } from '../components/Dialog';
import { useT } from '../i18n/I18nProvider';
import type { StringKey } from '../i18n/strings';
import { FREE_PLAN } from './plan';

/** What the session's own dialogs show and do (SessionProvider keeps their state; a view draws them, old or web v4). */
export interface SessionDialogsProps {
  /** The session asks to sign in again (401 with a Google account to confirm): later, or again with Google. */
  reauth: { open: boolean; busy: boolean; notice: StringKey | null; later(): void; again(): void; prepare(): void };
  /** The session ended elsewhere: why in one line, what more there is to know, then the landing on OK. */
  ended: { title: string; description?: string; ok(): void } | null;
  /** Deleting the account may have gone through: sign out and look again. */
  maybeDeleted: { open: boolean; close(): void; signOut(): void };
}

/** The old screens' look of the session's dialogs. */
export function OldSessionDialogs({ reauth, ended, maybeDeleted }: SessionDialogsProps) {
  const t = useT();
  return (
    <>
      <Dialog open={reauth.open} onClose={reauth.later} title={t('web.sessionEndedTitle')} description={t('web.sessionEndedBody')}
        actions={<>
          <Button onClick={reauth.later} disabled={reauth.busy}>{t('common.later')}</Button>
          <Button variant="primary" onClick={reauth.again} onFocus={reauth.prepare} disabled={reauth.busy} aria-busy={reauth.busy}>
            {t(reauth.busy ? 'web.signingIn' : 'web.signInAgain')}
          </Button>
        </>}>
        {/* Signing in again is a web sign-in too (FR-031): said before the button, as on the sign-in page. */}
        <p className="muted small">{t('web.login.limit', { n: FREE_PLAN.webSessions })}</p>
        {reauth.notice ? <p className="notice-line" role="alert">{t(reauth.notice)}</p> : null}
      </Dialog>
      {/* The session ended: why, in one line, and whether this browser stopped ringing; then the landing. Replaced by a sign-in
          elsewhere: also that signing in here again signs that browser out (FR-031). */}
      <Dialog open={ended !== null} role="alertdialog" dismissible={false} title={ended?.title ?? ''} description={ended?.description}
        actions={<Button variant="primary" onClick={() => ended?.ok()}>{t('common.ok')}</Button>} />
      <Dialog open={maybeDeleted.open} role="alertdialog" onClose={maybeDeleted.close} title={t('web.delMaybeTitle')} description={t('web.delMaybe')}
        actions={<Button variant="primary" onClick={maybeDeleted.signOut}>{t('set.logout')}</Button>} />
    </>
  );
}

let view: ComponentType<SessionDialogsProps> = OldSessionDialogs;
const watchers = new Set<() => void>();

/** Web v4's screens bring their own look of these dialogs when their module loads (with the flag off nothing does). */
export function setSessionDialogsView(next: ComponentType<SessionDialogsProps>): void {
  if (view === next) return;
  view = next;
  watchers.forEach((watch) => watch());
}

/** The view to draw with; one that is open keeps the look it opened with until it closes. */
export function useSessionDialogsView(open: boolean): ComponentType<SessionDialogsProps> {
  const current = useSyncExternalStore((watch) => { watchers.add(watch); return () => { watchers.delete(watch); }; }, () => view, () => view);
  const held = useRef(current);
  if (!open) held.current = current;
  return open ? held.current : current;
}
