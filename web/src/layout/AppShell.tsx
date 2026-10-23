import { useEffect, useRef, useState, type ReactNode } from 'react';
import { focusElement } from '../a11y/focus';
import { PeekSlotContext } from '../components/SidePeek';
import { useT } from '../i18n/I18nProvider';
import { useIsMobileBrowser } from '../platform/media';
import { navigate } from '../router/router';
import { SkyBackground } from '../theme/ThemeProvider';
import { RingBanner } from './RingBanner';
import { bannerState, useShellStatus } from './shellStatus';
import { SideNav, type NavItem } from './SideNav';

export interface AppShellProps {
  /** Side nav entries; none while signed out (login page). */
  nav?: readonly NavItem[];
  /** Current path for aria-current. */
  current?: string;
  children: ReactNode;
  /** Bottom of the side nav (signed-in account, W1). */
  navFooter?: ReactNode;
  /** Where the banner’s “turn on / how to fix” goes (the devices page holds the ringing setting, W7). */
  ringSettingsPath?: string;
}

/**
 * Page frame of the web (design web.js W.render, web.css): skip link, fixed ringing banner across the top, side nav,
 * <main>, and a slot for the side peek beside <main>. The sky is painted behind everything.
 */
export function AppShell({ nav, current, children, navFooter, ringSettingsPath = '/devices' }: AppShellProps) {
  const t = useT();
  const status = useShellStatus();
  const mobile = useIsMobileBrowser();
  const shell = useRef<HTMLDivElement>(null);
  const banner = useRef<HTMLDivElement>(null);
  const main = useRef<HTMLElement>(null);
  const [slot, setSlot] = useState<HTMLElement | null>(null);

  useEffect(() => {
    // The nav and the peek stick below the banner, whose height changes with wrapping text and zoom.
    const el = banner.current;
    if (!el || typeof ResizeObserver === 'undefined') return;
    const observer = new ResizeObserver(() => shell.current?.style.setProperty('--banner-h', `${el.offsetHeight}px`));
    observer.observe(el);
    return () => observer.disconnect();
  }, []);

  return (
    <div ref={shell} className={nav ? 'shell' : 'shell shell-bare'}>
      <SkyBackground />
      <a className="skip-link" href="#main" onClick={(e) => { e.preventDefault(); focusElement(main.current); }}>{t('web.skipToMain')}</a>
      <RingBanner ref={banner} state={bannerState(status, mobile)} onAction={() => navigate(ringSettingsPath)} />
      {nav ? <SideNav items={nav} current={current ?? ''} footer={navFooter} /> : null}
      <div className="web-body">
        <main ref={main} id="main" className="web-main" tabIndex={-1}>
          <PeekSlotContext.Provider value={slot}>{children}</PeekSlotContext.Provider>
        </main>
        <div ref={setSlot} className="peek-slot" />
      </div>
    </div>
  );
}
