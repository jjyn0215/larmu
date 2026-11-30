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

/**
 * What leaving would lose (web v2 step 6: the peek's unsaved changes): [blocks] says which destinations it holds, [ask] asks the
 * person and calls back to go on. Going on drops the guard — what it guarded is being left.
 */
export interface LeaveGuard {
  blocks(to: URL): boolean;
  ask(proceed: () => void): void;
}

let guard: LeaveGuard | null = null;

/** Holds navigations [g] blocks until the person agrees; returns its removal. One guard at a time (the page in view). */
export function setLeaveGuard(g: LeaveGuard): () => void {
  guard = g;
  return () => { if (guard === g) guard = null; };
}

/** A navigation the page itself decided on after asking (or with nothing to lose): the guard does not ask again. */
export function leaveFreely(run: () => void): void {
  guard = null;
  run();
}

/** True when the guard holds a navigation to [to]; it then asks, and [proceed] runs only if the person agrees. */
function held(to: URL, proceed: () => void): boolean {
  const g = guard;
  if (!g || !g.blocks(to)) return false;
  g.ask(() => {
    if (guard === g) guard = null;
    proceed();
  });
  return true;
}

const onPopState = () => {
  // Back/Forward has already moved the address: put the guarded one back (as a new entry) and ask; going on goes back again.
  if (current && guard) {
    const from = current.pathname + current.search + current.hash;
    if (held(new URL(window.location.href), () => window.history.back())) {
      window.history.pushState(window.history.state, '', from);
      return;
    }
  }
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

/**
 * Same-origin path (with optional ?query#hash). Going to the URL already shown replaces it instead of adding a history entry.
 * A leave guard may hold it until the person agrees (`setLeaveGuard`).
 */
export function navigate(to: string, options: NavigateOptions = {}): void {
  if (held(new URL(to, window.location.href), () => go(to, options))) return;
  go(to, options);
}

function go(to: string, { replace = false }: NavigateOptions): void {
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
