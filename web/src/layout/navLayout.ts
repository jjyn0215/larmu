import { useCallback, useSyncExternalStore } from 'react';
import { useMediaQuery } from '../platform/media';

/*
 * How the admin pages hold their side nav (design/web-v2 관리 레이아웃): wide (224px) or folded to icons (72px) from 1024px,
 * and from 1023px down a top bar whose menu button opens a modal drawer. The fold is the person's choice and is remembered
 * in one web UI setting; until they choose, 1200px and wider starts wide, 1024–1199px folded. The drawer is never remembered.
 */

/** Up to 1023px: no side nav, a top bar with the menu button (the drawer). */
export const NAV_DRAWER = '(max-width: 1023px)';
/** From 1200px the nav starts wide (folded from 1024 to 1199px). */
export const NAV_WIDE = '(min-width: 1200px)';
/** The web UI setting: `{ "nav": "wide" | "rail" }`. */
export const NAV_STORAGE_KEY = 'larmu.web.ui';

export type NavFold = 'wide' | 'rail';
export type NavMode = NavFold | 'drawer';

/** The choice of this visit when the browser does not keep it (storage blocked or full). */
let visitChoice: NavFold | null = null;
const listeners = new Set<() => void>();

function stored(): NavFold | null {
  if (visitChoice) return visitChoice;
  try {
    const nav = (JSON.parse(localStorage.getItem(NAV_STORAGE_KEY) ?? 'null') as { nav?: unknown } | null)?.nav;
    return nav === 'wide' || nav === 'rail' ? nav : null;
  } catch {
    return null;
  }
}

/** The other web UI settings to keep beside the fold: a plain object, or nothing (a broken or foreign value is replaced). */
function otherSettings(): Record<string, unknown> {
  try {
    const value: unknown = JSON.parse(localStorage.getItem(NAV_STORAGE_KEY) ?? '{}');
    return value && typeof value === 'object' && !Array.isArray(value) ? value as Record<string, unknown> : {};
  } catch {
    return {};
  }
}

function choose(fold: NavFold): void {
  const next = JSON.stringify({ ...otherSettings(), nav: fold });
  try {
    localStorage.setItem(NAV_STORAGE_KEY, next);
    visitChoice = null;
  } catch {
    visitChoice = fold; // kept for this visit only
  }
  for (const listener of listeners) listener();
}

function subscribe(onChange: () => void): () => void {
  listeners.add(onChange);
  const fromOtherTab = (e: StorageEvent) => { if (e.key === null || e.key === NAV_STORAGE_KEY) onChange(); };
  window.addEventListener('storage', fromOtherTab);
  return () => { listeners.delete(onChange); window.removeEventListener('storage', fromOtherTab); };
}

/** Tests start each case without a choice kept from the one before. */
export function resetNavChoiceForTests(): void {
  visitChoice = null;
}

export function useNavLayout(): { mode: NavMode; toggle(): void } {
  const drawer = useMediaQuery(NAV_DRAWER);
  const wide = useMediaQuery(NAV_WIDE);
  const choice = useSyncExternalStore(subscribe, stored, () => null);
  const fold: NavFold = choice ?? (wide ? 'wide' : 'rail');
  const toggle = useCallback(() => choose(fold === 'wide' ? 'rail' : 'wide'), [fold]);
  return { mode: drawer ? 'drawer' : fold, toggle };
}
