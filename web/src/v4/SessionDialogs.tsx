import { AlertDialog, Button, Dialog } from '../ds';
import { useI18n } from '../i18n/I18nProvider';
import { FREE_PLAN } from '../session/plan';
import { setSessionDialogsView, type SessionDialogsProps } from '../session/SessionDialogs';

/**
 * The session's own dialogs in web v4 (docs/web-v4-plan.md V7): sign in again (the sign-in limit before the button, FR-031);
 * the session ended elsewhere — why in one line (another browser's sign-in: signing in here again signs that one out; whether
 * this browser stopped ringing), then the landing, only its button ends it; deleting the account may have gone through. The
 * state is the session's (SessionProvider); this module registers the look when web v4's screens load.
 */
export function SessionDialogsV4({ reauth, ended, maybeDeleted }: SessionDialogsProps) {
  const { t } = useI18n();
  return (
    <>
      <Dialog open={reauth.open} onClose={reauth.later} title={t('web.sessionEndedTitle')} description={t('web.sessionEndedBody')}
        actions={<>
          <Button onClick={reauth.later} disabled={reauth.busy}>{t('common.later')}</Button>
          <Button variant="primary" onClick={reauth.again} onFocus={reauth.prepare} loading={reauth.busy} disabled={reauth.busy}>
            {t(reauth.busy ? 'web.signingIn' : 'web.signInAgain')}
          </Button>
        </>}>
        <p className="dlg-note">{t('web.login.limit', { n: FREE_PLAN.webSessions })}</p>
        {reauth.notice ? <p className="dlg-note problem" role="alert">{t(reauth.notice)}</p> : null}
      </Dialog>
      <Dialog open={ended !== null} role="alertdialog" dismissible={false} onClose={() => undefined} title={ended?.title ?? ''} description={ended?.description}
        actions={<Button variant="primary" onClick={() => ended?.ok()}>{t('common.ok')}</Button>} />
      <AlertDialog open={maybeDeleted.open} title={t('web.delMaybeTitle')} description={t('web.delMaybe')}
        cancelLabel={t('common.close')} confirmLabel={t('set.logout')} onCancel={maybeDeleted.close} onConfirm={maybeDeleted.signOut} />
    </>
  );
}

setSessionDialogsView(SessionDialogsV4);
