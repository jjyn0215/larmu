import { useRef, type ReactNode } from 'react';
import { focusElement } from '../a11y/focus';
import { Logo } from '../components/Logo';
import { HelpProvider } from '../help/help';
import { useI18n } from '../i18n/I18nProvider';
import { navigate } from '../router/router';

/**
 * The frame of the pages before signing in (design/web-v3 로그인 전): the public site's header — home in this language and
 * the other language — then the page on the web's plain page colour, and the site's footer. No sky, no side nav and no
 * ringing status: this browser's ringing is a signed-in matter.
 */
export function PublicShell({ children }: { children: ReactNode }) {
  const { t, lang, setLang } = useI18n();
  const main = useRef<HTMLElement>(null);
  const other = lang === 'ko' ? 'en' : 'ko';
  const site = lang === 'en' ? '/en' : '';
  const switchLang = () => {
    setLang(other);
    // `/login?lang=` brought the site's language for this visit: it follows the switch, so a reload keeps it.
    const query = new URLSearchParams(window.location.search);
    if (query.has('lang')) {
      query.set('lang', other);
      navigate(`${window.location.pathname}?${query.toString()}`, { replace: true });
    }
  };
  return (
    <HelpProvider>
      <div className="pub">
        <a className="skip-link" href="#main" onClick={(e) => { e.preventDefault(); focusElement(main.current); }}>{t('web.skipToMain')}</a>
        <header className="pub-top">
          <div className="pub-in pub-top-in">
            <a className="pub-brand" href={`${site}/`}><Logo size={28} /><span>{t('appName')}</span></a>
            <button type="button" className="pub-lang" lang={other} onClick={switchLang}>{t('web.site.langSwitch')}</button>
          </div>
        </header>
        <main ref={main} id="main" className="pub-in pub-main" tabIndex={-1}>{children}</main>
        <footer className="pub-foot">
          <div className="pub-in pub-foot-in">
            <nav aria-label={t('web.site.footer.label')}>
              <a href={`${site}/terms/`}>{t('web.site.footer.terms')}</a>
              <a href={`${site}/privacy/`}>{t('web.site.footer.privacy')}</a>
              <a href={`${site}/support/`}>{t('web.site.footer.support')}</a>
            </nav>
            <p>© Larmu</p>
          </div>
        </footer>
      </div>
    </HelpProvider>
  );
}
