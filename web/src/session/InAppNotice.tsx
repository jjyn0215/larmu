import { useEffect, useRef, useState } from 'react';
import { Button } from '../components/Button';
import { heldInviteToken } from '../groups/inviteToken';
import { useT } from '../i18n/I18nProvider';
import { useToast } from '../layout/Toaster';
import { openInBrowserUrl, type InAppBrowser } from '../platform/inAppBrowser';

/** How long the page waits after “open in browser” before offering the link instead (nothing tells it the app said no). */
export const NOT_OPENED_MS = 1500;
/** How long copying may take before the address is shown to copy by hand. */
const COPY_WAIT_MS = 2000;

/**
 * This page's address for another browser. The invite page holds its token in memory only (it left the address bar at once,
 * review H1): it goes back into the fragment here, so the other browser opens the same invite. Never sent anywhere by this
 * page: handed to the app, the system or the clipboard, and a fragment is never part of a request.
 */
export function pageUrlToOpen(loc: Pick<Location, 'origin' | 'pathname' | 'search' | 'hash'> = window.location,
  invite: string | null = heldInviteToken()): string {
  const fragment = loc.pathname === '/invite' && invite ? `#${invite}` : loc.hash;
  return `${loc.origin}${loc.pathname}${loc.search}${fragment}`;
}

/**
 * The in-app notice's logic (old and web v4): this page's address for another browser, the link that hands it over where the
 * app or the system can (`open`), whether that seems not to have opened anything (`notOpened`, after [NOT_OPENED_MS]), and
 * copying the address — with the address shown, selected, to copy by hand when copying fails or never answers.
 */
export function useInAppNotice(browser: InAppBrowser) {
  const t = useT();
  const toast = useToast();
  const [url] = useState(() => pageUrlToOpen());
  const open = openInBrowserUrl(browser, url);
  const [tried, setTried] = useState(false);
  const [notOpened, setNotOpened] = useState(false);
  const [copyFailed, setCopyFailed] = useState(false);
  const field = useRef<HTMLInputElement>(null);
  useEffect(() => {
    if (!tried) return;
    const timer = setTimeout(() => setNotOpened(true), NOT_OPENED_MS);
    return () => clearTimeout(timer);
  }, [tried]);
  useEffect(() => { if (copyFailed) field.current?.select(); }, [copyFailed]);
  const copy = async () => {
    try {
      // Some web views never answer (no focus after the app was asked to open a browser): then as if it failed.
      let timer: ReturnType<typeof setTimeout> | undefined;
      const late = new Promise((_, reject) => { timer = setTimeout(() => reject(new Error('no answer')), COPY_WAIT_MS); });
      await Promise.race([navigator.clipboard.writeText(url), late]).finally(() => clearTimeout(timer));
      toast.show(t('il.copied'));
    } catch {
      setCopyFailed(true);
      field.current?.select();
    }
  };
  return { url, open, notOpened, copyFailed, field, opened: () => setTried(true), copy };
}

/**
 * In an in-app browser (platform/inAppBrowser.ts) the sign-in and invite pages show this instead of the Google button: Google
 * refuses to sign in there. A link that hands the page to a real browser where the app or the system can (KakaoTalk, Android),
 * and the address to copy — at once on iOS, after a try that did not open anything elsewhere.
 */
export function InAppNotice({ browser }: { browser: InAppBrowser }) {
  const t = useT();
  const { url, open, notOpened, copyFailed, field, opened, copy } = useInAppNotice(browser);
  return (
    <>
      <p className="notice-line problem" role="alert">{t('web.inApp.title')}</p>
      <p className="muted small">{t(open ? 'web.inApp.openHint' : 'web.inApp.iosHint')}</p>
      {open ? (
        // A link, not a script: the app or the system takes the address; this page goes nowhere itself.
        <a className="btn btn-primary btn-lg btn-block" href={open} onClick={opened}>{t('web.inApp.open')}</a>
      ) : null}
      {notOpened ? <p className="notice-line" role="status">{t('web.inApp.notOpened')}</p> : null}
      {!open || notOpened ? (
        <Button variant={open ? 'glass' : 'primary'} size="lg" block onClick={() => { void copy(); }}>{t('il.copy')}</Button>
      ) : null}
      {copyFailed ? (
        <>
          <p className="notice-line problem" role="alert">{t('web.inv.copyFailed')}</p>
          <input ref={field} className="field" readOnly value={url} aria-label={t('web.inApp.linkA11y')} onFocus={(e) => e.currentTarget.select()} />
        </>
      ) : null}
    </>
  );
}
