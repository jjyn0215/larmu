import { useEffect, useState, type ReactNode } from 'react';
import { Banner, Button, Field, Icon, IconButton, Logo, Select, buttonClass } from '../ds';
import { useI18n } from '../i18n/I18nProvider';
import { LANGS, language, policyBase, siteBase, type Lang } from '../i18n/languages';
import type { InAppBrowser } from '../platform/inAppBrowser';
import { navigate } from '../router/router';
import { FREE_PLAN } from '../session/plan';
import { QrImage, qrStatus, useQrTimeLeft } from '../session/QrSignInPanel';
import { useInAppNotice } from '../session/InAppNotice';
import { useSession } from '../session/SessionProvider';
import { useQrSignIn, useQrSignInShown } from '../session/useQrSignIn';
import { noticeIsProblem, useSignInForm, useSignup } from '../session/useSignIn';
import { useScheme } from '../theme/scheme';

/**
 * Signing in, in web v4 (docs/web-v4-plan.md V7, design/web-v4/b2 login): one glass card — Larmu, the title, Google's button
 * (our own, as the old page: the page goes to Google and back, or the browser's chooser; Google's mark per its brand rules), the
 * sign-in limit in one line (FR-031); or the QR a signed-in phone approves (two minutes, a bar for the time left, a new one after
 * it rested); at the foot the language and the theme. A Google account without Larmu gets the sign-up card instead; an app's web
 * view gets the way to a real browser (Google refuses its sign-in there) and no QR. The logic is the old page's
 * (session/useSignIn, useQrSignIn, useInAppNotice). [title]: the invite page asks to sign in under its own title.
 */
export function LoginCard({ title, extra }: { title?: string; extra?: ReactNode }) {
  const { t } = useI18n();
  const { signup } = useSession();
  const form = useSignInForm();
  const qr = useQrSignInShown();
  // The sign-up step keeps what the page is about on top (the invite's title, 앱에서 열기), as the old invite page did.
  if (signup) return <SignupCard head={title ? <><h1 tabIndex={-1}>{title}</h1>{extra}</> : undefined} />;
  return (
    <main id="main" tabIndex={-1} className={qr ? 'panel lcard' : 'panel lcard one'}>
      <div className="lc-a">
        <Brand />
        <h1 tabIndex={-1}>{title ?? t('web.login.title')}</h1>
        {extra}
        {form.waiting ? <p className="lc-wait" role="status">{t(form.arriving ? 'web.signingIn' : 'web.checkingSession')}</p>
          : form.inApp ? <InAppNoticeV4 browser={form.inApp} />
          : (
            <>
              <button type="button" className="btn google" disabled={form.working} aria-busy={form.working || undefined} onClick={() => { void form.signIn(); }}>
                <GoogleMark /><span>{t(form.working ? 'web.signingIn' : 'web.googleContinue')}</span>
              </button>
              {/* Signing in here may sign another browser out (FR-031): said right with the button. */}
              <p className="limit"><Icon name="alert" size={16} /><span>{t('web.login.limit', { n: FREE_PLAN.webSessions })}</span></p>
              {form.notice ? (
                <p className={noticeIsProblem(form.notice) ? 'lc-note problem' : 'lc-note'} role={noticeIsProblem(form.notice) ? 'alert' : 'status'}>{t(form.notice)}</p>
              ) : null}
            </>
          )}
      </div>
      {qr ? (
        <>
          <div className="lc-or" aria-hidden="true"><span>{t('web.login.or')}</span></div>
          <QrArea />
        </>
      ) : null}
      <CardFoot />
    </main>
  );
}

/** Larmu, to the site's home in this language. */
function Brand() {
  const { t, lang } = useI18n();
  return <a className="brand" href={`${siteBase(lang)}/`}><Logo size={32} /><span>{t('appName')}</span></a>;
}

/** Google's “G” (its brand rules for a sign-in button: the mark in its colours on a white or dark button). */
function GoogleMark() {
  return (
    <svg className="gmark" width="20" height="20" viewBox="0 0 48 48" aria-hidden="true" focusable="false">
      <path fill="#FFC107" d="M43.6 20.5H42V20H24v8h11.3C33.7 32.7 29.2 36 24 36c-6.6 0-12-5.4-12-12s5.4-12 12-12c3.1 0 5.8 1.2 7.9 3.1l5.7-5.7C34 6.1 29.3 4 24 4 12.9 4 4 12.9 4 24s8.9 20 20 20 20-8.9 20-20c0-1.3-.1-2.4-.4-3.5z" />
      <path fill="#FF3D00" d="M6.3 14.7l6.6 4.8C14.7 15.1 19 12 24 12c3.1 0 5.8 1.2 7.9 3.1l5.7-5.7C34 6.1 29.3 4 24 4 16.3 4 9.7 8.3 6.3 14.7z" />
      <path fill="#4CAF50" d="M24 44c5.2 0 9.9-2 13.4-5.2l-6.2-5.2C29.2 35.1 26.7 36 24 36c-5.2 0-9.6-3.3-11.3-8l-6.5 5C9.5 39.6 16.2 44 24 44z" />
      <path fill="#1976D2" d="M43.6 20.5H42V20H24v8h11.3c-.8 2.2-2.2 4.2-4.1 5.6l6.2 5.2C37 39.2 44 34 44 24c0-1.3-.1-2.4-.4-3.5z" />
    </svg>
  );
}

/** “휴대폰으로 로그인”: the QR and its code, what to do now, the time left as a bar; resting, a new one when asked. */
function QrArea() {
  const { t } = useI18n();
  const { view, renew } = useQrSignIn();
  return (
    <section className="lc-b" aria-labelledby="qr-t">
      <div className={view.kind === 'showing' && view.scanned ? 'qr-wrap scanned' : 'qr-wrap'}>
        {view.kind === 'showing' ? <QrImage text={view.link} />
          : view.kind === 'paused' ? <Button onClick={renew}>{t('web.qr.again')}</Button>
          : <span className="qr-empty" aria-hidden="true" />}
      </div>
      {view.kind === 'showing' ? <p className="qr-code num">{view.code}</p> : null}
      <h2 id="qr-t">{t('web.qr.title')}</h2>
      <p className="qr-status" role="status">{qrStatus(view, t)}</p>
      {view.kind === 'showing' ? <QrLife expiresAt={view.expiresAt} /> : null}
    </section>
  );
}

function QrLife({ expiresAt }: { expiresAt: number }) {
  const left = useQrTimeLeft(expiresAt);
  return <div className="qr-life" aria-hidden="true"><i style={{ transform: `scaleX(${left})` }} /></div>;
}

/**
 * The card's foot: the language (this browser's), the theme (this browser's), the terms, the privacy policy and support — not on
 * the sign-up card, whose documents open in a new tab (leaving would lose the Google sign-in and the name).
 */
function CardFoot({ links = true }: { links?: boolean }) {
  const { t, lang, setLang } = useI18n();
  const [scheme, setScheme] = useScheme();
  const dark = useDark(scheme);
  const policy = policyBase(lang);
  const switchLang = (next: Lang) => {
    setLang(next);
    // `/login?lang=` brought the site's language for this visit: it follows the switch, so a reload keeps it.
    const query = new URLSearchParams(window.location.search);
    if (query.has('lang')) {
      query.set('lang', next);
      navigate(`${window.location.pathname}?${query.toString()}`, { replace: true });
    }
  };
  return (
    <footer className="lc-f">
      <Select<Lang> label={t('set.lang')} value={lang} icon="globe" onChange={switchLang}
        options={LANGS.map((l) => ({ value: l, label: language(l).native }))} />
      <IconButton icon={dark ? 'moon' : 'sun'} label={t(dark ? 'web.login.light' : 'web.login.dark')} onClick={() => setScheme(dark ? 'light' : 'dark')} />
      {links ? (
        <nav className="lc-links" aria-label={t('web.site.footer.label')}>
          <a href={`${policy}/terms/`}>{t('web.site.footer.terms')}</a>
          <a href={`${policy}/privacy/`}>{t('web.site.footer.privacy')}</a>
          <a href={`${siteBase(lang)}/support/`}>{t('web.site.footer.support')}</a>
        </nav>
      ) : null}
    </footer>
  );
}

/** Whether the page shows dark now: this browser's choice, or the system's when it follows the system. */
function useDark(scheme: 'light' | 'dark' | 'system'): boolean {
  const query = typeof window !== 'undefined' && window.matchMedia ? window.matchMedia('(prefers-color-scheme: dark)') : null;
  const [systemDark, setSystemDark] = useState(() => query?.matches ?? false);
  useEffect(() => {
    if (!query) return;
    const change = () => setSystemDark(query.matches);
    query.addEventListener?.('change', change);
    return () => query.removeEventListener?.('change', change);
  }, [query]);
  return scheme === 'system' ? systemDark : scheme === 'dark';
}

/**
 * Sign-up in web v4: the display name (the Google name by default, the server's rule checked first), where it shows, what
 * creating it agrees to with the terms and the privacy policy (in a new tab: leaving would lose the Google sign-in, the name
 * and an invite kept in memory), cancel or create. [head]: what the page is about, above it (the invite's title and 앱에서
 * 열기) — then the sign-up's own heading is an h2 under that h1.
 */
export function SignupCard({ head }: { head?: ReactNode }) {
  const { t, lang } = useI18n();
  const site = policyBase(lang);
  const s = useSignup();
  const Heading = head ? 'h2' : 'h1';
  return (
    <main id="main" tabIndex={-1} className="panel lcard one signup">
      <div className="lc-a">
        <Brand />
        {head}
        <Heading ref={s.heading} tabIndex={-1}>{t('web.signup.head')}</Heading>
        <Field label={t('web.signup.nameLabel')} id={s.fieldId} help={t('web.signup.nameHint')} error={s.shown ? t(s.shown) : undefined}>
          {(ids) => (
            <input ref={s.field} id={ids.id} className="input" value={s.name} autoComplete="name" maxLength={80} placeholder={t('inv.displayPh')}
              aria-invalid={ids.invalid || undefined} aria-describedby={ids.describedBy}
              onChange={(e) => s.setName(e.target.value)} onKeyDown={(e) => { if (e.key === 'Enter') s.submit(); }} />
          )}
        </Field>
        {s.shown ? <p className="vh" role="alert">{t(s.shown)}</p> : null}
        <p className="lc-policy">{t('web.signup.policy')}</p>
        <p className="lc-links">
          <a href={`${site}/terms/`} target="_blank" rel="noopener noreferrer">{t('web.site.footer.terms')}</a>
          <a href={`${site}/privacy/`} target="_blank" rel="noopener noreferrer">{t('web.site.footer.privacy')}</a>
        </p>
        <div className="lc-acts">
          <Button onClick={s.cancel} disabled={s.busy}>{t('common.cancel')}</Button>
          <Button variant="primary" onClick={s.submit} loading={s.busy} disabled={s.busy}>{t(s.busy ? 'web.signup.creating' : 'web.signup.create')}</Button>
        </div>
      </div>
      <CardFoot links={false} />
    </main>
  );
}

/**
 * In an app's web view, instead of Google's button: why not here, and the way to a real browser — the link the app or the system
 * takes, then (or at once on iOS) the address to copy, shown to copy by hand when copying fails.
 */
export function InAppNoticeV4({ browser }: { browser: InAppBrowser }) {
  const { t } = useI18n();
  const n = useInAppNotice(browser);
  let open: ReactNode = null;
  if (n.open) open = <a className={buttonClass('primary', 'lg', 'block')} href={n.open} onClick={n.opened}>{t('web.inApp.open')}</a>;
  return (
    <div className="inapp">
      <Banner tone="req" icon="alert" role="alert">{t('web.inApp.title')}</Banner>
      <p className="lc-hint">{t(n.open ? 'web.inApp.openHint' : 'web.inApp.iosHint')}</p>
      {open}
      {n.notOpened ? <p className="lc-note" role="status">{t('web.inApp.notOpened')}</p> : null}
      {!n.open || n.notOpened ? (
        <Button variant={n.open ? 'secondary' : 'primary'} size="lg" className="block" onClick={() => { void n.copy(); }}>{t('il.copy')}</Button>
      ) : null}
      {n.copyFailed ? (
        <>
          <p className="lc-note problem" role="alert">{t('web.inv.copyFailed')}</p>
          <input ref={n.field} className="input" readOnly value={n.url} aria-label={t('web.inApp.linkA11y')} onFocus={(e) => e.currentTarget.select()} />
        </>
      ) : null}
    </div>
  );
}
