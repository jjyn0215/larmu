import { buildDefaultV4, decideUiV4, safeStorage } from './uiFlag';

/**
 * API base for the client: `/api/v1` (same origin behind Caddy, which keeps the prefix). `VITE_API_BASE_URL` points a
 * development server elsewhere and is ignored in production builds, so a local `.env.local` can never ship.
 */
export const apiBaseUrl: string = (import.meta.env.DEV ? import.meta.env.VITE_API_BASE_URL : undefined) ?? '/api/v1';

/**
 * The web v4 (B2) screens for this page (docs/web-v4-plan.md 3.1, app/uiFlag.ts): `?ui=v4`/`?ui=v3`, else this browser's
 * kept choice, else the build's default (on from V8; buildDefaultV4). Decided on the first ask (the app's start) and kept for
 * the page. A function, not a value, so the public pages that read this file for apiBaseUrl never run it.
 */
let decided: boolean | undefined;
export function uiV4(): boolean {
  decided ??= typeof location === 'undefined'
    ? false
    : decideUiV4(location.search, safeStorage(), buildDefaultV4(import.meta.env.VITE_WEB_V4, import.meta.env.MODE));
  return decided;
}
