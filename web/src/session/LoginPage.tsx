import { useEffect, useId, useState } from 'react';
import { Button } from '../components/Button';
import { Logo } from '../components/Logo';
import { useT } from '../i18n/I18nProvider';
import { useSession } from './SessionProvider';

/** Messages that report a problem (alert); others are notes (status). */
const PROBLEMS = new Set(['web.signInFailed', 'web.popupBlocked', 'web.enrollRequired', 'web.deletionPending', 'web.signInUnavailable', 'offline.login']);

/**
 * W1 sign-in (design web.js loginView): the 16+ self-check first (no birthday or ID, PRD 4 첫 시작), then Google. The web
 * signs in to an account made in the app; a Google account without one gets “start in the app first”.
 */
export function LoginPage() {
  const t = useT();
  const { busy, notice, signIn, prepareSignIn } = useSession();
  const [age, setAge] = useState(false);
  const ageId = useId();
  useEffect(() => prepareSignIn(), [prepareSignIn]);
  return (
    <div className="web-login">
      <section className="panel glass login-panel" aria-labelledby="login-title">
        <Logo size={40} />
        <h1 id="login-title" tabIndex={-1}>{t('web.loginTitle')}</h1>
        <p className="muted">{t('web.loginBody')}</p>
        <label className="checkrow" htmlFor={ageId}>
          <input id={ageId} type="checkbox" checked={age} onChange={(e) => setAge(e.target.checked)} />
          <span>{t('web.age')}</span>
        </label>
        <Button variant="primary" size="lg" block disabled={!age || busy} aria-busy={busy || undefined} onClick={() => { void signIn(); }}>
          {t(busy ? 'web.signingIn' : 'web.googleSignIn')}
        </Button>
        {notice ? <p className={PROBLEMS.has(notice) ? 'notice-line problem' : 'notice-line'} role={PROBLEMS.has(notice) ? 'alert' : 'status'}>{t(notice)}</p> : null}
      </section>
    </div>
  );
}
