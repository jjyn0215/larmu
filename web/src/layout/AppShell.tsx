import { useEffect, useId, useRef, useState, type MouseEvent, type ReactNode, type RefObject } from 'react';
import { focusElement } from '../a11y/focus';
import { useModal } from '../a11y/useModal';
import { IconButton } from '../components/Button';
import { Logo } from '../components/Logo';
import { PeekSlotContext } from '../components/SidePeek';
import { HelpProvider } from '../help/help';
import { useT } from '../i18n/I18nProvider';
import { useMobileKind } from '../platform/media';
import { navigate } from '../router/router';
import { SkyBackground } from '../theme/ThemeProvider';
import { useNavLayout } from './navLayout';
import { bannerState, useShellStatus } from './shellStatus';
import { SideNav, type NavItem } from './SideNav';
import { TopBar } from './TopBar';

export interface AppShellProps {
  /** Side nav entries; none while signed out (login page). */
  nav?: readonly NavItem[];
  /** Current path for aria-current. */
  current?: string;
  children: ReactNode;
  /** Bottom of the side nav (signed-in account, W1). */
  navFooter?: ReactNode;
  /** Where the top bar's “turn on / how to fix” goes (the devices page holds the ringing setting, W7). */
  ringSettingsPath?: string;
}

/**
 * Page frame of the web (design/web-v2 관리 레이아웃): skip link, the top bar across the top (this browser's ringing in a few
 * words and “도움말”; up to 1023px also the menu button that opens the nav as a modal drawer), then the side nav (wide or folded
 * to icons) beside <main>, and a slot for the side peek beside <main>. The help is one dialog for every page. The sky is
 * painted behind everything.
 */
export function AppShell({ nav, current, children, navFooter, ringSettingsPath = '/devices' }: AppShellProps) {
  const t = useT();
  const status = useShellStatus();
  const mobile = useMobileKind();
  const { mode, toggle } = useNavLayout();
  const navId = useId();
  const drawerId = useId();
  const shell = useRef<HTMLDivElement>(null);
  const banner = useRef<HTMLElement>(null);
  const main = useRef<HTMLElement>(null);
  const menuButton = useRef<HTMLButtonElement>(null);
  const [slot, setSlot] = useState<HTMLElement | null>(null);
  /** The page the drawer was opened on; null: closed. It shows only on that page, signed in, in the drawer's range. */
  const [drawer, setDrawer] = useState<string | null>(null);
  /** Whether focus goes back to the menu button when the drawer goes (read by the drawer as it closes). */
  const drawerReturn = useRef(true);
  /** After the drawer went for its own page's link: that page's heading takes focus. */
  const headingNext = useRef(false);

  useEffect(() => {
    // The nav and the peek stick below the top bar, whose height changes with wrapping text and zoom.
    const el = banner.current;
    if (!el || typeof ResizeObserver === 'undefined') return;
    const observer = new ResizeObserver(() => shell.current?.style.setProperty('--banner-h', `${el.offsetHeight}px`));
    observer.observe(el);
    return () => observer.disconnect();
  }, []);

  const withNav = !!nav;
  const page = current ?? '';
  const drawerShown = withNav && mode === 'drawer' && drawer === page;
  if (drawer !== null && !drawerShown) {
    // Gone without a close: signed out, or another page (a link, Back) — that page's heading takes focus; widened — focus goes
    // to the side nav (the menu button is gone with the top bar).
    drawerReturn.current = withNav && drawer === page;
  }
  useEffect(() => {
    if (drawer !== null && !drawerShown) setDrawer(null); // so it never comes back by itself (after signing in again)
  }, [drawer, drawerShown]);
  useEffect(() => {
    if (drawer !== null || !headingNext.current) return;
    headingNext.current = false;
    focusElement(main.current?.querySelector<HTMLElement>('h1') ?? main.current);
  }, [drawer]);

  const closeDrawer = (returnFocus: boolean) => { drawerReturn.current = returnFocus; setDrawer(null); };
  /** A link in the drawer: another page shows and its heading takes focus; this page's link closes it onto the heading. */
  const linkInDrawer = (e: MouseEvent, path: string) => {
    if (e.button !== 0 || e.metaKey || e.altKey || e.ctrlKey || e.shiftKey) return; // opens elsewhere: the drawer stays
    if (path !== page) return;
    headingNext.current = true;
    closeDrawer(false);
  };

  return (
    <HelpProvider>
      <div ref={shell} className={withNav ? 'shell' : 'shell shell-bare'} data-nav={withNav ? mode : undefined}>
        <SkyBackground />
        <a className="skip-link" href="#main" onClick={(e) => { e.preventDefault(); focusElement(main.current); }}>{t('web.skipToMain')}</a>
        <TopBar ref={banner} state={bannerState(status, mobile)} onAction={(s) => navigate(`${ringSettingsPath}?ring=${s === 'denied' ? 'fix' : 'setup'}`)} lead={nav && mode === 'drawer' ? (
          <>
            {/* Focused on press, so the drawer gives focus back to it even where a click does not focus a button (Safari). */}
            <IconButton ref={menuButton} icon="menu" label={t('web.nav.open')} aria-controls={drawerId} aria-expanded={drawerShown}
              onClick={(e) => { e.currentTarget.focus(); drawerReturn.current = true; setDrawer(page); }} />
            <span className="logo"><Logo size={24} /><span>{t('appName')}</span></span>
          </>
        ) : null} />
        {nav && mode !== 'drawer' ? <SideNav id={navId} items={nav} current={page} mode={mode} footer={navFooter} onToggle={toggle} /> : null}
        {nav && drawerShown ? (
          <NavDrawer id={drawerId} onClose={() => closeDrawer(true)} returnFocus={() => drawerReturn.current} menuButton={menuButton}>
            <SideNav id={navId} items={nav} current={page} mode="drawer" footer={navFooter} onClose={() => closeDrawer(true)} onNavigate={linkInDrawer} />
          </NavDrawer>
        ) : null}
        <div className="web-body">
          <main ref={main} id="main" className="web-main" tabIndex={-1}>
            <PeekSlotContext.Provider value={slot}>{children}</PeekSlotContext.Provider>
          </main>
          <div ref={setSlot} className="peek-slot" />
        </div>
      </div>
    </HelpProvider>
  );
}

/** First of: the menu button, the side nav's current page, its first link, the page heading (where focus lands after the drawer). */
function afterDrawer(menuButton: RefObject<HTMLButtonElement | null>): HTMLElement | null {
  if (menuButton.current?.isConnected) return menuButton.current;
  return document.querySelector<HTMLElement>('.web-nav a[aria-current="page"]') ?? document.querySelector<HTMLElement>('.web-nav a')
    ?? document.querySelector<HTMLElement>('#main h1');
}

/**
 * The nav as a modal drawer (up to 1023px): the page behind is inert, Tab stays inside, focus starts on the current page's link
 * (or the first one). Esc, the close button and a click on the scrim close it and give focus back to the menu button; when it
 * goes for another reason, [returnFocus] says false and the page decides (AppShell).
 */
function NavDrawer({ id, onClose, returnFocus, menuButton, children }: {
  id: string; onClose(): void; returnFocus(): boolean; menuButton: RefObject<HTMLButtonElement | null>; children: ReactNode;
}) {
  const t = useT();
  const layer = useRef<HTMLDivElement>(null);
  const panel = useRef<HTMLDivElement>(null);
  const start = useRef<HTMLElement | null>(null);
  useModal(panel, true, { onEscape: onClose, initialFocus: start, layer, returnFocus, fallbackFocus: () => afterDrawer(menuButton) });
  return (
    <div ref={layer} className="drawer-layer">
      <div className="drawer-scrim" aria-hidden="true" onClick={onClose} />
      <div ref={(el) => {
        panel.current = el;
        start.current = el?.querySelector<HTMLElement>('a[aria-current="page"]') ?? el?.querySelector<HTMLElement>('a') ?? null;
      }} id={id} className="drawer" role="dialog" aria-modal="true" aria-label={t('web.menu')} tabIndex={-1}>
        {children}
      </div>
    </div>
  );
}
