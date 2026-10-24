import { useEffect, useId, useRef, useState } from 'react';
import { Button } from '../components/Button';
import { Logo } from '../components/Logo';
import { useT } from '../i18n/I18nProvider';
import type { StringKey } from '../i18n/strings';
import { validDisplayName } from './displayName';
import { FREE_PLAN } from './plan';
import { useSession } from './SessionProvider';

/** Messages that report a problem (alert); others are notes (status). */
const PROBLEMS = new Set(['web.signInFailed', 'web.popupBlocked', 'web.deletionPending', 'web.signInUnavailable', 'offline.login', 'web.signup.expired',
  'web.sessionReplaced']);

/**
 * W1 sign-in (design web.js loginView) and web sign-up (user decision 2026-10-23): the 16+ self-check first (no birthday or
 * ID, PRD 4 첫 시작), then Google. A Google account without a Larmu account gets the sign-up step instead of an error.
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

/** The 16+ check and the Google button, with the last notice (sign-in page and the signed-out invite page). */
export function SignInForm() {
  const t = useT();
  const { busy, notice, signIn, prepareSignIn, ringingStopped } = useSession();
  const [age, setAge] = useState(false);
  const ageId = useId();
  useEffect(() => prepareSignIn(), [prepareSignIn]);
  const replacedHere = notice === 'web.sessionReplaced';
  return (
    <>
      {/* Signing in here may sign another browser out (FR-031): said before it happens, not again under the “signed out” reason.
          A signed-out visitor's plan is not known: the free plan's number (the only plan now). */}
      {replacedHere ? null : <p className="muted small">{t('wso.loginNote', { n: FREE_PLAN.webSessions })}</p>}
      <label className="checkrow" htmlFor={ageId}>
        <input id={ageId} type="checkbox" checked={age} onChange={(e) => setAge(e.target.checked)} />
        <span>{t('web.age')}</span>
      </label>
      <Button variant="primary" size="lg" block disabled={!age || busy} aria-busy={busy || undefined} onClick={() => { void signIn(); }}>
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
 * name by default (server rule 1–40 characters); nothing is sent before “계정 만들기”. 16+ was confirmed before Google.
 */
export function SignupPanel({ level }: { level: 1 | 2 }) {
  const t = useT();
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
      <Heading id={`${fieldId}-t`} ref={heading} tabIndex={-1}>{t('web.signup.title')}</Heading>
      <p className="muted">{t('web.signup.body')}</p>
      <label className="small" htmlFor={fieldId}>{t('inv.display')}</label>
      <input ref={field} id={fieldId} className="field" value={name} autoComplete="name" maxLength={80} placeholder={t('inv.displayPh')}
        aria-invalid={shown ? true : undefined} aria-describedby={`${fieldId}-hint`}
        onChange={(e) => { setName(e.target.value); setError(null); }} onKeyDown={(e) => { if (e.key === 'Enter') submit(); }} />
      {shown ? <p className="notice-line problem" role="alert">{t(shown)}</p> : null}
      <p className="muted small" id={`${fieldId}-hint`}>{t('gn.displayHint')}</p>
      {/* A new account starts on the free plan (design web.js signupView `wsg-plan`). */}
      <p className="muted small">{t('plan.freeLine', { devices: FREE_PLAN.alarmDevices, ringers: FREE_PLAN.webRingers, sessions: FREE_PLAN.webSessions })}</p>
      <p className="muted small">{t('web.signup.policy')}</p>
      <div className="head-acts mt">
        <Button onClick={cancelSignup} disabled={busy}>{t('common.cancel')}</Button>
        <Button variant="primary" onClick={submit} disabled={busy} aria-busy={busy || undefined}>{t(busy ? 'web.signup.creating' : 'web.signup.create')}</Button>
      </div>
    </section>
  );
}
