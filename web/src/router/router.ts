/**
 * A small History API router. The web has a handful of flat pages plus URL state such as `?peek=<id>` (W2: back/forward
 * and shareable links), so a store over `history` + `popstate` is enough and keeps a router dependency out (docs/worklog.md P6).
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
  /**
   * This history entry's place as the router numbered it (+1 for each entry it pushes, kept by a replace), or null for an entry
   * made elsewhere: how far and which way Back/Forward went (web v2 step 6 review).
   */
  index: number | null;
}

let seq = 0;
let current: Location | null = null;
const listeners = new Set<() => void>();
const INDEX = 'larmuIndex';
/** The entry a held Back/Forward is being stepped back to: its own popstate is not a navigation. */
let restoring: number | null = null;

function indexOf(state: unknown): number | null {
  const value = state && typeof state === 'object' ? (state as Record<string, unknown>)[INDEX] : undefined;
  return typeof value === 'number' ? value : null;
}

/** The entry's own state with [index] added (another script's fields are kept). */
function numbered(index: number): Record<string, unknown> {
  const state: unknown = window.history.state;
  return { ...(state && typeof state === 'object' ? state : {}), [INDEX]: index };
}

function read(action: NavAction): Location {
  const { pathname, search, hash } = window.location;
  return { pathname, search, hash, action, key: ++seq, index: indexOf(window.history.state) };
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
  const arrived = indexOf(window.history.state);
  if (restoring !== null && arrived === restoring) { restoring = null; return; }
  restoring = null;
  // Back/Forward has already moved the address. Held: step back by as many entries and the same way (both numbered), so the
  // history keeps its order, and ask; going on repeats the step. An entry from elsewhere: put the address back as a new entry
  // and, going on, go back.
  if (current && guard) {
    const from = current;
    const delta = arrived !== null && from.index !== null ? arrived - from.index : 0;
    if (held(new URL(window.location.href), () => { if (delta) window.history.go(delta); else window.history.back(); })) {
      if (delta) {
        restoring = from.index;
        window.history.go(-delta);
      } else {
        window.history.pushState(from.index === null ? null : { [INDEX]: from.index }, '', from.pathname + from.search + from.hash);
      }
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
  // A held Back/Forward is being stepped back (asynchronously): the address is off for a moment, the location is not.
  if (restoring !== null && current !== null) return current;
  const { pathname, search, hash } = window.location;
  if (current === null || current.pathname !== pathname || current.search !== search || current.hash !== hash) {
    // An entry not numbered yet (the first page, another script's replace): number it in place — the same entry.
    if (indexOf(window.history.state) === null) window.history.replaceState(numbered(current?.index ?? 0), '');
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
  const here = current?.index ?? indexOf(window.history.state) ?? 0;
  if (asReplace) window.history.replaceState(numbered(here), '', to);
  else window.history.pushState({ [INDEX]: here + 1 }, '', to);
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
