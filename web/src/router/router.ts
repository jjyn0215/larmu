/**
 * A small History API router. The web has a handful of flat pages plus URL state such as `?peek=<id>` (W2: back/forward
 * and shareable links), so a store over `history` + `popstate` is enough and keeps a router dependency out (README).
 */
import { useCallback, useSyncExternalStore } from 'react';

export type NavAction = 'INIT' | 'PUSH' | 'REPLACE' | 'POP';

export interface Location {
  pathname: string;
  search: string;
  hash: string;
  action: NavAction;
  /** Changes on every navigation, including to the same URL. */
  key: number;
}

let seq = 0;
let current: Location | null = null;
const listeners = new Set<() => void>();

function read(action: NavAction): Location {
  const { pathname, search, hash } = window.location;
  return { pathname, search, hash, action, key: ++seq };
}

const onPopState = () => {
  current = read('POP');
  listeners.forEach((l) => l());
};

function subscribe(listener: () => void): () => void {
  if (listeners.size === 0) window.addEventListener('popstate', onPopState);
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
    if (listeners.size === 0) window.removeEventListener('popstate', onPopState);
  };
}

/**
 * The current location. A URL changed behind the store's back (another script's replaceState) is picked up here: as the
 * first location when nothing is mounted yet, otherwise as a replace.
 */
export function getLocation(): Location {
  const { pathname, search, hash } = window.location;
  if (current === null || current.pathname !== pathname || current.search !== search || current.hash !== hash) {
    current = read(current === null || listeners.size === 0 ? 'INIT' : 'REPLACE');
  }
  return current;
}

export interface NavigateOptions {
  replace?: boolean;
}

/** True when `to` resolves to the URL already shown (path, query and hash). */
export function isCurrentUrl(to: string): boolean {
  const target = new URL(to, window.location.href);
  const { pathname, search, hash } = window.location;
  return target.pathname === pathname && target.search === search && target.hash === hash;
}

/** Same-origin path (with optional ?query#hash). Going to the URL already shown replaces it instead of adding a history entry. */
export function navigate(to: string, { replace = false }: NavigateOptions = {}): void {
  const asReplace = replace || isCurrentUrl(to);
  if (asReplace) window.history.replaceState(window.history.state, '', to);
  else window.history.pushState(null, '', to);
  current = read(asReplace ? 'REPLACE' : 'PUSH');
  listeners.forEach((l) => l());
}

export function useLocation(): Location {
  return useSyncExternalStore(subscribe, getLocation, getLocation);
}

/**
 * One query parameter as state. Setting `null` removes it. Opening a peek pushes (so Back closes it); changing which
 * row is peeked can pass `replace` to keep history short.
 */
export function useSearchParam(name: string): [string | null, (value: string | null, options?: NavigateOptions) => void] {
  const { search } = useLocation();
  const value = new URLSearchParams(search).get(name);
  const set = useCallback((next: string | null, options?: NavigateOptions) => {
    const { pathname, search: now, hash } = getLocation();
    const params = new URLSearchParams(now);
    if (next === null) params.delete(name);
    else params.set(name, next);
    const query = params.toString();
    navigate(pathname + (query ? `?${query}` : '') + hash, options);
  }, [name]);
  return [value, set];
}
