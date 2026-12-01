import { useEffect, useId, useRef, useState } from 'react';
import { Button } from '../components/Button';
import { useI18n, useT } from '../i18n/I18nProvider';
import type { StringKey } from '../i18n/strings';
import { validDisplayName } from './displayName';
import { FREE_PLAN } from './plan';
import { useShownScheme } from '../theme/scheme';
import { useSession } from './SessionProvider';

/** Messages that report a problem (alert); others are notes (status). */
const PROBLEMS = new Set(['web.signInFailed', 'web.popupBlocked', 'web.deletionPending', 'web.signInUnavailable', 'offline.login', 'web.signup.expired']);

/**
 * W1 sign-in (design web.js loginView) and web sign-up (user decision 2026-10-23): Google, with no age check (PRD rev 9, user
 * decision 2026-11-29 — who may use the service is in the terms). A Google account without a Larmu account gets the sign-up step
 * instead of an error.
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
        </section>
      )}
    </div>
  );
}

/** The Google button, with the last notice (sign-in page and the signed-out invite page). */
export function SignInForm() {
  const t = useT();
  const { notice, prepareSignIn, state } = useSession();
  useEffect(() => prepareSignIn(), [prepareSignIn]);
  // While the cookie session is still being checked (the invite page shows before the answer), nothing starts GIS or One
  // Tap: the person may well be signed in already (Gemini review).
  if (state.status !== 'signedOut') return <p className="muted small" role="status">{t('web.checkingSession')}</p>;
  return (
    <>
      {/* Signing in here may sign another browser out (FR-031): said right before the button. A signed-out visitor's plan is
          not known: the free plan's number (the only plan now). A session that ended never comes back here: its dialog says
          why and whether this browser stopped ringing, then the landing. */}
      <p className="muted small">{t('web.login.limit', { n: FREE_PLAN.webSessions })}</p>
      <GoogleButton />
      {notice ? <p className={PROBLEMS.has(notice) ? 'notice-line problem' : 'notice-line'} role={PROBLEMS.has(notice) ? 'alert' : 'status'}>{t(notice)}</p> : null}
    </>
  );
}

/**
 * Google Identity Services where it can run (user decision 2026-12-02): Google's own “Sign in with Google” button, in the page
 * (light or dark as the page, in its language), and One Tap. Otherwise — no client ID, the script blocked or not loading —
 * Firebase's popup behind our own button, as before.
 */
function GoogleButton() {
  const { t, lang } = useI18n();
  const { busy, signIn, gis, signInWithGoogle } = useSession();
  const scheme = useShownScheme();
  const slot = useRef<HTMLDivElement>(null);
  /** null: still finding out; then whether Google's button is there. */
  const [ready, setReady] = useState<boolean | null>(gis ? null : false);
  const credential = useRef(signInWithGoogle);
  credential.current = signInWithGoogle;
  useEffect(() => {
    if (!gis) return;
    let live = true;
    void gis.start((c) => { void credential.current(c); }).then((ok) => {
      if (!live) return;
      setReady(ok);
      if (ok) gis.prompt(); // One Tap on the sign-in page (Google keeps its cool-down after it is closed)
    });
    return () => { live = false; gis.cancel(); };
  }, [gis]);
  useEffect(() => {
    if (!gis || !ready || !slot.current) return;
    let live = true;
    // A button Google never draws (its origin check refused, the frame blocked): the popup instead.
    void gis.renderButton(slot.current, { theme: scheme, locale: lang, width: slot.current.clientWidth || 400 })
      .then((shown) => { if (live && !shown) { gis.cancel(); setReady(false); } });
    return () => { live = false; };
  }, [gis, ready, scheme, lang]);
  if (ready === false) {
    return (
      <Button variant="primary" size="lg" block disabled={busy} aria-busy={busy || undefined} onClick={() => { void signIn(); }}>
        {t(busy ? 'web.signingIn' : 'web.googleSignIn')}
      </Button>
    );
  }
  // Google draws the button in its frame; while signing in it rests, and one line under it says so (the popup button says
  // it on itself, so that line is GIS's only).
  return (
    <>
      <div ref={slot} className="gis-button" aria-busy={busy || undefined} data-busy={busy || undefined} />
      {busy ? <p className="notice-line" role="status">{t('web.signingIn')}</p> : null}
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
  const hintId = `${fieldId}-hint`;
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
    <section className="login-panel signup" aria-labelledby={`${fieldId}-t`}>
      <Heading id={`${fieldId}-t`} ref={heading} tabIndex={-1}>{t('web.signup.head')}</Heading>
      <label className="small" htmlFor={fieldId}>{t('web.signup.nameLabel')}</label>
      <input ref={field} id={fieldId} className="field" value={name} autoComplete="name" maxLength={80} placeholder={t('inv.displayPh')}
        aria-invalid={shown ? true : undefined} aria-describedby={hintId}
        onChange={(e) => { setName(e.target.value); setError(null); }} onKeyDown={(e) => { if (e.key === 'Enter') submit(); }} />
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
