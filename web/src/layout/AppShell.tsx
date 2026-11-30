import { useEffect, useId, useRef, useState, type ReactNode, type RefObject } from 'react';
import { focusElement } from '../a11y/focus';
import { useModal } from '../a11y/useModal';
import { IconButton } from '../components/Button';
import { Logo } from '../components/Logo';
import { PeekSlotContext } from '../components/SidePeek';
import { useT } from '../i18n/I18nProvider';
import { useMobileKind } from '../platform/media';
import { navigate } from '../router/router';
import { SkyBackground } from '../theme/ThemeProvider';
import { useNavLayout } from './navLayout';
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
 * Page frame of the web (design/web-v2 관리 레이아웃): skip link, the ringing banner across the top, then the side nav (wide or
 * folded to icons) beside <main> — or, up to 1023px, a top bar whose menu button opens the nav as a modal drawer — and a slot
 * for the side peek beside <main>. The sky is painted behind everything.
 */
export function AppShell({ nav, current, children, navFooter, ringSettingsPath = '/devices' }: AppShellProps) {
  const t = useT();
  const status = useShellStatus();
  const mobile = useMobileKind();
  const { mode, toggle } = useNavLayout();
  const navId = useId();
  const drawerId = useId();
  const shell = useRef<HTMLDivElement>(null);
  const banner = useRef<HTMLDivElement>(null);
  const main = useRef<HTMLElement>(null);
  const menuButton = useRef<HTMLButtonElement>(null);
  const [slot, setSlot] = useState<HTMLElement | null>(null);
  const [drawerOpen, setDrawerOpen] = useState(false);

  useEffect(() => {
    // The nav and the peek stick below the banner, whose height changes with wrapping text and zoom.
    const el = banner.current;
    if (!el || typeof ResizeObserver === 'undefined') return;
    const observer = new ResizeObserver(() => shell.current?.style.setProperty('--banner-h', `${el.offsetHeight}px`));
    observer.observe(el);
    return () => observer.disconnect();
  }, []);

  // Wider than the drawer's range while it is open: it closes, and focus goes to the same page's link in the side nav.
  useEffect(() => { if (mode !== 'drawer') setDrawerOpen(false); }, [mode]);

  const withNav = !!nav;
  const shown = withNav ? mode : undefined;
  return (
    <div ref={shell} className={withNav ? 'shell' : 'shell shell-bare'} data-nav={shown}>
      <SkyBackground />
      <a className="skip-link" href="#main" onClick={(e) => { e.preventDefault(); focusElement(main.current); }}>{t('web.skipToMain')}</a>
      <RingBanner ref={banner} state={bannerState(status, mobile)} onAction={() => navigate(ringSettingsPath)} />
      {nav && mode === 'drawer' ? (
        <header className="web-top">
          <IconButton ref={menuButton} icon="menu" label={t('web.nav.open')} aria-controls={drawerId} aria-expanded={drawerOpen}
            onClick={() => setDrawerOpen(true)} />
          <span className="logo"><Logo size={24} /><span>{t('appName')}</span></span>
        </header>
      ) : null}
      {nav && mode !== 'drawer' ? <SideNav id={navId} items={nav} current={current ?? ''} mode={mode} footer={navFooter} onToggle={toggle} /> : null}
      {nav && mode === 'drawer' && drawerOpen ? (
        <NavDrawer id={drawerId} onClose={() => setDrawerOpen(false)} menuButton={menuButton}>
          {(close) => <SideNav id={navId} items={nav} current={current ?? ''} mode="drawer" footer={navFooter} onClose={() => close(true)}
            onNavigate={() => close(false)} />}
        </NavDrawer>
      ) : null}
      <div className="web-body">
        <main ref={main} id="main" className="web-main" tabIndex={-1}>
          <PeekSlotContext.Provider value={slot}>{children}</PeekSlotContext.Provider>
        </main>
        <div ref={setSlot} className="peek-slot" />
      </div>
    </div>
  );
}

/**
 * The nav as a modal drawer (up to 1023px): the page behind is inert, Tab stays inside, Esc, the close button and a click on
 * the scrim close it and give focus back to the menu button. A link closes it without that: the new page's heading takes
 * focus. If the window widens while it is open, it closes and focus goes to the current page's link in the side nav.
 */
function NavDrawer({ id, onClose, menuButton, children }: {
  id: string; onClose(): void; menuButton: RefObject<HTMLButtonElement | null>; children: (close: (returnFocus: boolean) => void) => ReactNode;
}) {
  const t = useT();
  const layer = useRef<HTMLDivElement>(null);
  const panel = useRef<HTMLDivElement>(null);
  const back = useRef(true);
  const close = (returnFocus: boolean) => { back.current = returnFocus; onClose(); };
  const current = useRef<HTMLElement | null>(null);
  useModal(panel, true, {
    onEscape: () => close(true),
    initialFocus: current,
    layer,
    returnFocus: () => back.current,
    // Opened by a click that gave the button no focus (Safari): back to it all the same; widened: the side nav's current link.
    fallbackFocus: () => (menuButton.current?.isConnected ? menuButton.current : document.querySelector<HTMLElement>('.web-nav a[aria-current="page"]')),
  });
  return (
    <div ref={layer} className="drawer-layer">
      <div className="drawer-scrim" aria-hidden="true" onClick={() => close(true)} />
      <div ref={(el) => {
        panel.current = el;
        current.current = el?.querySelector<HTMLElement>('a[aria-current="page"]') ?? null;
      }} id={id} className="drawer" role="dialog" aria-modal="true" aria-label={t('web.menu')}>
        {children(close)}
      </div>
    </div>
  );
}
