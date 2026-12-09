import { Button } from '../components/Button';
import { useI18n, useT } from '../i18n/I18nProvider';
import { InAppNotice } from './InAppNotice';
import { FREE_PLAN } from './plan';
import { useSession } from './SessionProvider';
import { policyBase } from '../i18n/languages';
import { QrSignInArea } from './QrSignInPanel';
import { noticeIsProblem, useSignInForm, useSignup } from './useSignIn';

/**
 * W1 sign-in (design web.js loginView) and web sign-up (user decision 2026-10-23): Google, with no age check (PRD rev 9, user
 * decision 2026-11-29 — who may use the service is in the terms). A Google account without a Larmu account gets the sign-up step
 * instead of an error. Below it, the QR a signed-in phone approves (web-qr, QrSignInPanel.tsx).
 */
export function LoginPage() {
  const t = useT();
  const { signup } = useSession();
  // design/web-v3 로그인 전: the title, the sign-in limit right above the Google button; home and the language are the header's.
  return (
    <div className="web-login">
      {signup ? <SignupPanel level={1} /> : (
        <section className="login-panel" aria-labelledby="login-title">
          <h1 id="login-title" tabIndex={-1}>{t('web.login.title')}</h1>
          <SignInForm />
          {/* A browser's QR sign-in (web-qr, user decision 2026-12-09): after Google's button, as the PC signs in. */}
          <QrSignInArea />
        </section>
      )}
    </div>
  );
}

/** The Google button, with the last notice (sign-in page and the signed-out invite page). */
export function SignInForm() {
  const t = useT();
  const { inApp, waiting, arriving, notice } = useSignInForm();
  // While the cookie session is still being checked (the invite page shows before the answer) there is no button: the person
  // may well be signed in already (Gemini review). Back from Google, that wait is the sign-in itself.
  if (waiting) return <p className="muted small" role="status">{t(arriving ? 'web.signingIn' : 'web.checkingSession')}</p>;
  if (inApp) return <InAppNotice browser={inApp} />;
  return (
    <>
      {/* Signing in here may sign another browser out (FR-031): said right before the button. A signed-out visitor's plan is
          not known: the free plan's number (the only plan now). A session that ended never comes back here: its dialog says
          why and whether this browser stopped ringing, then the landing. */}
      <p className="muted small">{t('web.login.limit', { n: FREE_PLAN.webSessions })}</p>
      <GoogleButton />
      {notice ? <p className={noticeIsProblem(notice) ? 'notice-line problem' : 'notice-line'} role={noticeIsProblem(notice) ? 'alert' : 'status'}>{t(notice)}</p> : null}
    </>
  );
}

/**
 * Our own button (user decision 2026-12-02): the page goes to Google's sign-in and comes back signed in — or, where that
 * cannot work, Firebase's popup. While the page is leaving, and on its way back until the session is made, it rests and says so.
 */
function GoogleButton() {
  const t = useT();
  const { busy, arriving, signIn } = useSession();
  const working = busy || arriving;
  return (
    <Button variant="primary" size="lg" block disabled={working} aria-busy={working || undefined} onClick={() => { void signIn(); }}>
      {t(working ? 'web.signingIn' : 'web.googleContinue')}
    </Button>
  );
}

/**
 * Sign-up (design web.js signupView, wording until the design keys `wsg.*` reach the contract): the display name is the Google
 * name by default (server rule 1–40 characters); nothing is sent before “계정 만들기”.
 */
export function SignupPanel({ level }: { level: 1 | 2 }) {
  const { t, lang } = useI18n();
  const site = policyBase(lang); // the terms and privacy policy: ko and en only
  const { name, setName, shown, submit, cancel: cancelSignup, busy, fieldId, heading, field } = useSignup();
  const hintId = `${fieldId}-hint`;
  const Heading = level === 1 ? 'h1' : 'h2';
  return (
    <section className="login-panel signup" aria-labelledby={`${fieldId}-t`}>
      <Heading id={`${fieldId}-t`} ref={heading} tabIndex={-1}>{t('web.signup.head')}</Heading>
      <label className="small" htmlFor={fieldId}>{t('web.signup.nameLabel')}</label>
      <input ref={field} id={fieldId} className="field" value={name} autoComplete="name" maxLength={80} placeholder={t('inv.displayPh')}
        aria-invalid={shown ? true : undefined} aria-describedby={hintId}
        onChange={(e) => setName(e.target.value)} onKeyDown={(e) => { if (e.key === 'Enter') submit(); }} />
      <p id={hintId} className="muted small">{t('web.signup.nameHint')}</p>
      {shown ? <p className="notice-line problem" role="alert">{t(shown)}</p> : null}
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
