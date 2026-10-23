import { lazy, type ComponentType, type LazyExoticComponent } from 'react';
import type { IconName } from '../components/Icon';
import type { StringKey } from '../i18n/strings';
import GroupsPage from '../groups/GroupsPage';
import InvitePage from '../groups/InvitePage';
import SchedulesPage from '../schedules/SchedulesPage';
import { PlaceholderPage } from './PlaceholderPage';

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
  Page: ComponentType<{ route: RouteDef }> | LazyExoticComponent<ComponentType<{ route: RouteDef }>>;
}

/** Component catalogue for development and screenshots; not part of a production build. */
const Catalog = import.meta.env.DEV ? lazy(() => import('../dev/Catalog')) : null;

/**
 * Pages of the web (design web.js): schedules (W2), groups (W3/W4), devices (W5/W7), account & data (W5). The others are
 * placeholders until their W task; the side nav order is this order.
 */
export const ROUTES: readonly RouteDef[] = [
  { id: 'schedules', path: '/schedules', title: 'web.sched', nav: { label: 'web.nav.schedules', icon: 'alarm' }, Page: SchedulesPage },
  { id: 'groups', path: '/groups', title: 'web.groups', nav: { label: 'web.nav.groups', icon: 'users' }, Page: GroupsPage },
  { id: 'devices', path: '/devices', title: 'web.nav.devices', nav: { label: 'web.nav.devices', icon: 'phone' }, Page: PlaceholderPage },
  { id: 'account', path: '/account', title: 'web.nav.account', nav: { label: 'web.nav.account', icon: 'user' }, Page: PlaceholderPage },
  { id: 'invite', path: '/invite', title: 'inv.title', public: true, Page: InvitePage },
  ...(Catalog ? [{ id: 'catalog' as const, path: '/_catalog', title: 'appName' as const, Page: Catalog }] : []),
];

export const HOME = '/schedules';

export function matchRoute(pathname: string): RouteDef | null {
  const path = pathname.length > 1 ? pathname.replace(/\/+$/, '') : pathname;
  return ROUTES.find((r) => r.path === path) ?? null;
}
