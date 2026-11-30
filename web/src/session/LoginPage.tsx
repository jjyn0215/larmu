import { useEffect, useId, useRef, useState } from 'react';
import { Button } from '../components/Button';
import { Logo } from '../components/Logo';
import { useI18n, useT } from '../i18n/I18nProvider';
import type { StringKey } from '../i18n/strings';
import { validDisplayName } from './displayName';
import { FREE_PLAN } from './plan';
import { useSession } from './SessionProvider';

/** Messages that report a problem (alert); others are notes (status). */
const PROBLEMS = new Set(['web.signInFailed', 'web.popupBlocked', 'web.deletionPending', 'web.signInUnavailable', 'offline.login', 'web.signup.expired',
  'web.sessionReplaced']);

/**
 * W1 sign-in (design web.js loginView) and web sign-up (user decision 2026-10-23): Google, with no age check (PRD rev 9, user
 * decision 2026-11-29 — who may use the service is in the terms). A Google account without a Larmu account gets the sign-up step
 * instead of an error.
 */
export function LoginPage() {
  const t = useT();
  const { signup } = useSession();
  return (
    <div className="web-login">
      {signup ? <SignupPanel level={1} /> : (
        <section className="panel glass login-panel" aria-labelledby="login-title">
          <Logo size={40} />
          <h1 id="login-title" tabIndex={-1}>{t('web.loginTitle')}</h1>
          <p className="muted">{t('web.loginBody')}</p>
          <SignInForm />
        </section>
      )}
    </div>
  );
}

/** The Google button, with the last notice (sign-in page and the signed-out invite page). */
export function SignInForm() {
  const t = useT();
  const { busy, notice, signIn, prepareSignIn, ringingStopped } = useSession();
  useEffect(() => prepareSignIn(), [prepareSignIn]);
  const replacedHere = notice === 'web.sessionReplaced';
  return (
    <>
      {/* Signing in here may sign another browser out (FR-031): said before it happens, not again under the “signed out” reason.
          A signed-out visitor's plan is not known: the free plan's number (the only plan now). */}
      {replacedHere ? null : (
        <>
          <p className="muted small">{t('wso.loginNote', { n: FREE_PLAN.webSessions })}</p>
          {/* Why the other browser's ringing stops too, folded (design/web-v2 문구를 줄이는 위치). */}
          <details className="more-inline"><summary>{t('web.more')}</summary><p className="muted small">{t('wso.body', { n: FREE_PLAN.webSessions })}</p></details>
        </>
      )}
      <Button variant="primary" size="lg" block disabled={busy} aria-busy={busy || undefined} onClick={() => { void signIn(); }}>
        {t(busy ? 'web.signingIn' : 'web.googleSignIn')}
      </Button>
      {notice ? <p className={PROBLEMS.has(notice) ? 'notice-line problem' : 'notice-line'} role={PROBLEMS.has(notice) ? 'alert' : 'status'}>{t(notice)}</p> : null}
      {replacedHere ? <p className="muted small">{t('wso.body', { n: FREE_PLAN.webSessions })}</p> : null}
      {/* W13: this browser was set to ring; signed out it does not (until signing in again). */}
      {ringingStopped ? <p className="notice-line" role="status">{t('web.ring.signedOutNoRing')}</p> : null}
    </>
  );
}

/**
 * Sign-up (design web.js signupView, wording until the design keys `wsg.*` reach the contract): the display name is the Google
 * name by default (server rule 1–40 characters); nothing is sent before “계정 만들기”.
 */
export function SignupPanel({ level }: { level: 1 | 2 }) {
  const { t, lang } = useI18n();
  const site = lang === 'en' ? '/en' : '';
  const { signup, completeSignup, cancelSignup, busy, notice } = useSession();
  const [name, setName] = useState(signup?.suggestedName ?? '');
  const [error, setError] = useState<StringKey | null>(null);
  const fieldId = useId();
  const heading = useRef<HTMLHeadingElement>(null);
  const field = useRef<HTMLInputElement>(null);
  useEffect(() => { heading.current?.focus(); }, []);
  const shown = error ?? (notice === 'web.signup.nameRule' ? notice : null);
  const submit = () => {
    if (!name.trim()) { setError('inv.needName'); field.current?.focus(); return; }
    if (!validDisplayName(name)) { setError('web.signup.nameRule'); field.current?.focus(); return; }
    setError(null);
    void completeSignup(name);
  };
  const Heading = level === 1 ? 'h1' : 'h2';
  return (
    <section className="panel glass login-panel" aria-labelledby={`${fieldId}-t`}>
      <Logo size={40} />
      <Heading id={`${fieldId}-t`} ref={heading} tabIndex={-1}>{t('web.signup.head')}</Heading>
      <p className="muted">{t('web.signup.body')}</p>
      <label className="small" htmlFor={fieldId}>{t('inv.display')}</label>
      <input ref={field} id={fieldId} className="field" value={name} autoComplete="name" maxLength={80} placeholder={t('inv.displayPh')}
        aria-invalid={shown ? true : undefined} aria-describedby={`${fieldId}-hint`}
        onChange={(e) => { setName(e.target.value); setError(null); }} onKeyDown={(e) => { if (e.key === 'Enter') submit(); }} />
      {shown ? <p className="notice-line problem" role="alert">{t(shown)}</p> : null}
      <p className="muted small" id={`${fieldId}-hint`}>{t('web.signup.nameHint')}</p>
      {/* A new account starts on the free plan (design web.js signupView `wsg-plan`). */}
      <p className="muted small">{t('plan.freeLine', { devices: FREE_PLAN.alarmDevices, ringers: FREE_PLAN.webRingers, sessions: FREE_PLAN.webSessions })}</p>
      {/* Right before the button, with the documents it means (design/web-v2 화면별 명세 가입). */}
      <p className="muted small">{t('web.signup.policy')}</p>
      {/* In a new tab: leaving this one would lose the Google sign-in, the name typed here and an invite kept only in memory. */}
      <p className="small signup-links">
        <a href={`${site}/terms/`} target="_blank" rel="noopener noreferrer">{t('web.site.footer.terms')}</a>
        <a href={`${site}/privacy/`} target="_blank" rel="noopener noreferrer">{t('web.site.footer.privacy')}</a>
      </p>
      <div className="head-acts mt">
        <Button onClick={cancelSignup} disabled={busy}>{t('common.cancel')}</Button>
        <Button variant="primary" onClick={submit} disabled={busy} aria-busy={busy || undefined}>{t(busy ? 'web.signup.creating' : 'web.signup.create')}</Button>
      </div>
    </section>
  );
}
