import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { focusElement } from '../a11y/focus';
import { modalOpen } from '../a11y/useModal';
import { PeekSlotContext } from '../components/SidePeek';
import { Avatar, Button, IconButton, Icon, Logo, Menu, useGlassIdle, type IconName } from '../ds';
import { HelpProvider, useHelp } from '../help/help';
import { useT } from '../i18n/I18nProvider';
import type { StringKey } from '../i18n/strings';
import { BandsProvider, BandStack } from '../layout/Bands';
import { RingStatus } from '../layout/RingStatus';
import { bannerState, useShellStatus } from '../layout/shellStatus';
import { useMobileKind } from '../platform/media';
import { Link } from '../router/Link';
import { navigate } from '../router/router';
import { useSession } from '../session/SessionProvider';
import './SessionDialogs';
import { V4FrameContext } from './shellContext';
import './v4.css';

/**
 * The web v4 frame (docs/web-v4-plan.md V2, design/web-v4/b2): from 1024 px a sidebar beside the main panel, 600–1023 a rail of
 * icons with short names, under 600 a bar on top and the tab bar at the bottom — the width decides, there is no fold button and
 * no drawer. The sidebar ends with this browser's ringing when it is on (a link to the devices page), the help, and who is
 * signed in with the account menu (sign out). The main panel starts with the bands (one at a time, layout/Bands) and then the
 * page. A screen not moved to v4 yet shows inside it as it was ([data-v3]: the old stylesheets only, v4.css), its side peek
 * beside it; the frame keeps it usable until its own stage (V3–V7).
 */
export interface V4NavItem { path: string; label: StringKey; id: string }

const ICONS: Record<string, IconName> = { schedules: 'week', groups: 'users', devices: 'devices', account: 'user' };

export default function V4Shell({ nav, current, legacyPage, ringSettingsPath = '/devices', children }: {
  nav: readonly V4NavItem[]; current: string; legacyPage: boolean; ringSettingsPath?: string; children: ReactNode;
}) {
  useGlassIdle();
  useEffect(() => {
    // The v4 root (ds.css .v4 resets, v4.css isolation): on while this frame is shown.
    document.documentElement.classList.add('v4');
    return () => document.documentElement.classList.remove('v4');
  }, []);
  return (
    <HelpProvider>
      <BandsProvider>
        <Frame nav={nav} current={current} legacyPage={legacyPage} ringSettingsPath={ringSettingsPath}>{children}</Frame>
      </BandsProvider>
    </HelpProvider>
  );
}

function Frame({ nav, current, legacyPage, ringSettingsPath, children }: { nav: readonly V4NavItem[]; current: string; legacyPage: boolean; ringSettingsPath: string; children: ReactNode }) {
  const t = useT();
  const help = useHelp();
  const status = useShellStatus();
  const mobile = useMobileKind();
  const ring = bannerState(status, mobile);
  const main = useRef<HTMLElement>(null);
  const bar = useRef<HTMLElement>(null);
  const tabs = useRef<HTMLElement>(null);
  const [slot, setSlot] = useState<HTMLElement | null>(null);
  const [inspector, setInspector] = useState<HTMLElement | null>(null);
  // “새 일정”: the screen's own when it has one (the schedules' editor), else the schedules with a new one open.
  const own = useRef<(() => void) | null>(null);
  const newAlarm = useCallback(() => (own.current ? own.current() : navigate('/schedules?peek=new')), []);
  const frame = useMemo(() => ({ inspector, setNewAlarm: (run: (() => void) | null) => { own.current = run; } }), [inspector]);
  useEffect(() => {
    // N and Alt+N (U9; Ctrl+N is the browser's own new window): not while typing, nor with a dialog or a picker open.
    const onKey = (e: KeyboardEvent) => {
      if (e.code !== 'KeyN' || e.ctrlKey || e.metaKey || e.shiftKey || e.repeat || e.defaultPrevented || modalOpen()) return;
      const target = e.target instanceof Element ? e.target : null;
      if (target?.closest('input, textarea, select, [contenteditable], [role="spinbutton"], [role="combobox"], [role="listbox"], [role="menu"], .pop, .bsheet')) return;
      e.preventDefault();
      newAlarm();
    };
    document.addEventListener('keydown', onKey);
    return () => document.removeEventListener('keydown', onKey);
  }, [newAlarm]);
  // The phone bar stays on top and turns solid once the page has scrolled under it (U4).
  useEffect(() => {
    const onScroll = () => bar.current?.toggleAttribute('data-scrolled', window.scrollY > 0);
    onScroll();
    window.addEventListener('scroll', onScroll, { passive: true });
    return () => window.removeEventListener('scroll', onScroll);
  }, []);
  // Under 600 px the toasts stand above the tab bar, never on it (v4.css): how far its top is from the window's bottom, as
  // drawn — its height with the safe area it pads, and the gap under it — whenever its size changes (text size, rotation).
  useEffect(() => {
    const el = tabs.current;
    const root = document.documentElement;
    if (!el || typeof ResizeObserver === 'undefined') return;
    const measure = () => {
      const height = el.offsetHeight;
      if (height) root.style.setProperty('--v4-tabbar-top', `${height + (parseFloat(getComputedStyle(el).bottom) || 0)}px`);
      else root.style.removeProperty('--v4-tabbar-top'); // not shown (600 px and wider)
    };
    const observer = new ResizeObserver(measure);
    observer.observe(el, { box: 'border-box' });
    measure();
    return () => { observer.disconnect(); root.style.removeProperty('--v4-tabbar-top'); };
  }, []);
  const link = (item: V4NavItem, short?: boolean) => (
    <Link key={item.path} to={item.path} aria-current={item.path === current ? 'page' : undefined}>
      <Icon name={ICONS[item.id] ?? 'list'} size={short ? 22 : 20} />
      <span>{t(item.label)}</span>
    </Link>
  );
  const ringOn = ring === 'on';
  return (
    <>
      <a className="skip" href="#main" onClick={(e) => { e.preventDefault(); focusElement(main.current); }}>{t('web.skipToMain')}</a>
      <div className="sky" aria-hidden="true" />
      <header ref={bar} className="mtop">
        <Link className="brand" to={nav[0]?.path ?? '/'}><Logo size={26} /><span>{t('appName')}</span></Link>
        {ringOn ? <Link className="icon-btn bell" to={ringSettingsPath} aria-label={t('dev.ringerOn')}><Icon name="bell" /></Link> : null}
        <IconButton icon="info" label={t('web.help.title')} onClick={() => help?.open()} />
      </header>
      <div className="app">
        {/* Not a landmark of its own: its nav is (the tab bar's is the same nav at another width; one shows at a time). */}
        <div className="side">
          <Link className="brand" to={nav[0]?.path ?? '/'} aria-label={t('appName')}><Logo size={28} /><span aria-hidden="true">{t('appName')}</span></Link>
          <Button variant="primary" icon="plus" className="new" aria-keyshortcuts="N Alt+N" onClick={newAlarm}><span className="new-l">{t('web.newAlarm')}</span></Button>
          <nav className="nav" aria-label={t('web.menu')}>{nav.map((item) => link(item))}</nav>
          <div className="side-end">
            {ringOn ? (
              <Link className="ringon" to={ringSettingsPath} aria-label={t('dev.ringerOn')} title={t('web.top.on')}><Icon name="bell" size={16} /><span>{t('dev.ringerOn')}</span></Link>
            ) : null}
            <Me onHelp={() => help?.open()} />
          </div>
        </div>
        <main ref={main} id="main" tabIndex={-1} className="panel main">
          {ring === 'denied' ? <RingStatus state="denied" onFix={() => navigate(`${ringSettingsPath}?ring=fix`)} /> : null}
          <BandStack />
          {legacyPage ? (
            // Not moved to v4 yet: as it was, under the old stylesheets, its side peek beside it (components/SidePeek).
            <div className="v3-page" data-v3="">
              <div className="web-body">
                <div className="web-main"><PeekSlotContext.Provider value={slot}>{children}</PeekSlotContext.Provider></div>
                <div ref={setSlot} className="peek-slot" />
              </div>
            </div>
          ) : <V4FrameContext.Provider value={frame}>{children}</V4FrameContext.Provider>}
        </main>
        {/* The inspector's place (from 1024 px the third column): a screen's inspector or editor comes here (shellContext). */}
        <div ref={setInspector} className="insp-slot" />
      </div>
      <nav ref={tabs} className="tabbar" aria-label={t('web.menu')}>{nav.map((item) => link(item, true))}</nav>
    </>
  );
}

/** Who is signed in, at the end of the sidebar: the initial, the name, and a menu with the help and signing out. */
function Me({ onHelp }: { onHelp(): void }) {
  const t = useT();
  const { state, signOut } = useSession();
  if (state.status !== 'signedIn') return null;
  const { displayName } = state.profile;
  return (
    <div className="me">
      <Avatar name={displayName} me size="sm" />
      <span className="me-name">{displayName}</span>
      <Menu label={t('web.me.menuA11y', { name: displayName })} items={[
        { label: t('web.help.title'), icon: 'info', onSelect: onHelp },
        { label: t('set.logout'), icon: 'logout', separated: true, onSelect: () => { void signOut(); } },
      ]} />
    </div>
  );
}
