import { lazy, type ComponentType, type LazyExoticComponent } from 'react';
import type { IconName } from '../components/Icon';
import type { StringKey } from '../i18n/strings';
import { sitePath } from '../router/sitePath';

export type RouteId = 'schedules' | 'groups' | 'devices' | 'account' | 'invite' | 'catalog';

export interface RouteDef {
  id: RouteId;
  path: string;
  /** Page heading and document title. */
  title: StringKey;
  /** Side nav entry (label + icon); routes without one are reachable by URL only. */
  nav?: { label: StringKey; icon: IconName };
  /** Shown to signed-out visitors too (the invite landing page); everything else needs a session. */
  public?: boolean;
  /** The page's web v4 screen (docs/web-v4-plan.md V2–V7), shown with the ui=v4 flag; without one the old page shows in the v4 frame. */
  v4?: LazyExoticComponent<ComponentType<{ route: RouteDef }>>;
  Page: ComponentType<{ route: RouteDef }> | LazyExoticComponent<ComponentType<{ route: RouteDef }>>;
}

/**
 * Every page loads in its own chunk, keeping the first load small (the sign-in page needs none of them). The home page's chunk
 * is fetched as soon as the app starts, beside the session check, so a signed-in first load does not wait for it afterwards
 * (W6).
 */
const schedulesChunk = import('../schedules/SchedulesPage');
const SchedulesPage = lazy(() => schedulesChunk);
const GroupsPage = lazy(() => import('../groups/GroupsPage'));
const InvitePage = lazy(() => import('../groups/InvitePage'));
const DevicesPage = lazy(() => import('../devices/DevicesPage'));
const AccountPage = lazy(() => import('../account/AccountPage'));
/** Web v4 screens (behind the flag): chunks of their own, never loaded with it off. */
const AccountScreen = lazy(() => import('../v4/AccountScreen'));
const SchedulesScreen = lazy(() => import('../v4/SchedulesScreen'));
const GroupsScreen = lazy(() => import('../v4/GroupsScreen'));
const InviteScreen = lazy(() => import('../v4/InviteScreen'));
const DevicesScreen = lazy(() => import('../v4/DevicesScreen'));

/** Component catalogue for development and screenshots; not part of a production build. */
const Catalog = import.meta.env.DEV ? lazy(() => import('../dev/Catalog')) : null;

/**
 * Pages of the web (design web.js): schedules (W2), groups (W3/W4), devices (W5; ringing in this browser W7), account & data
 * (W5). The side nav order is this order.
 */
export const ROUTES: readonly RouteDef[] = [
  { id: 'schedules', path: '/schedules', title: 'web.sched', nav: { label: 'web.nav.schedules', icon: 'alarm' }, Page: SchedulesPage, v4: SchedulesScreen },
  { id: 'groups', path: '/groups', title: 'web.groups', nav: { label: 'web.nav.groups', icon: 'users' }, Page: GroupsPage, v4: GroupsScreen },
  { id: 'devices', path: '/devices', title: 'web.nav.devices', nav: { label: 'web.nav.devices', icon: 'phone' }, Page: DevicesPage, v4: DevicesScreen },
  { id: 'account', path: '/account', title: 'web.nav.acct', nav: { label: 'web.nav.acct', icon: 'user' }, Page: AccountPage, v4: AccountScreen },
  { id: 'invite', path: '/invite', title: 'inv.title', public: true, Page: InvitePage, v4: InviteScreen },
  ...(Catalog ? [{ id: 'catalog' as const, path: '/_catalog', title: 'appName' as const, Page: Catalog }] : []),
];

export const HOME = '/schedules';
/** Google sign-in (web v2 step 2): signed out it is the sign-in page; signed in it goes to [nextAfterLogin]. */
export const LOGIN = '/login';

/**
 * Where `/login?next=` may send a signed-in visitor: a page of this app by its path only — never another site, `//host`,
 * a backslash trick, the sign-in page itself or a query someone wrote into the link. Anything else: [HOME].
 */
export function nextAfterLogin(search: string): string {
  const next = new URLSearchParams(search).get('next');
  const url = next ? sitePath(next) : null;
  if (!url) return HOME;
  const route = matchRoute(url.pathname);
  return route && !route.public ? route.path : HOME;
}

export function matchRoute(pathname: string): RouteDef | null {
  const path = pathname.length > 1 ? pathname.replace(/\/+$/, '') : pathname;
  return ROUTES.find((r) => r.path === path) ?? null;
}
