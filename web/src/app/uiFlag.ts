/**
 * The web v4 (B2) screens behind a flag (docs/web-v4-plan.md 3.1, decision U1): decided once when the app starts and kept for
 * the page, so the old shell and the v4 shell never meet on one screen. `?ui=v4` turns it on and `?ui=v3` off for this browser
 * (kept in localStorage `larmu.web.ui`, the web UI setting layout/navLayout.ts keeps the nav fold in, as `"v4": true | false`);
 * without a choice the build decides (buildDefaultV4: on from V8, 2026-12-30). `?ui=v3` stays for two weeks after V8, then V9
 * removes the old screens and this flag.
 */
export const UI_STORAGE_KEY = 'larmu.web.ui';

/**
 * The build's default (V8, docs/web-v4-plan.md 3.2): on. `VITE_WEB_V4=0` builds the old screens by default (and `=1` says on
 * outright). Vitest (mode `test`) keeps the old screens unless a test asks for v4: their unit tests run until V9. Given the
 * two values, not `import.meta.env` itself, so a build does not inline the whole env (the Google client ID) here.
 */
export function buildDefaultV4(flag: string | undefined, mode: string): boolean {
  if (flag === '1') return true;
  if (flag === '0') return false;
  return mode !== 'test';
}

/** `?ui=v4` → on, `?ui=v3` → off, anything else → no choice in the address. */
export function uiParam(search: string): boolean | null {
  const v = new URLSearchParams(search).get('ui');
  return v === 'v4' ? true : v === 'v3' ? false : null;
}

/** The web UI setting as a plain object (a broken or foreign value counts as none). */
function settings(storage: Storage | undefined): Record<string, unknown> {
  try {
    const value: unknown = JSON.parse(storage?.getItem(UI_STORAGE_KEY) ?? '{}');
    return value && typeof value === 'object' && !Array.isArray(value) ? value as Record<string, unknown> : {};
  } catch {
    return {};
  }
}

/**
 * On or off for this page: the address's choice (kept for the next visits beside the other settings), else the kept choice,
 * else the build's default. Storage refused: the address still decides this page.
 */
export function decideUiV4(search: string, storage: Storage | undefined, buildDefault: boolean): boolean {
  const asked = uiParam(search);
  const kept = settings(storage);
  if (asked !== null) {
    try {
      storage?.setItem(UI_STORAGE_KEY, JSON.stringify({ ...kept, v4: asked }));
    } catch {
      // storage full or refused: this page only
    }
    return asked;
  }
  return typeof kept.v4 === 'boolean' ? kept.v4 : buildDefault;
}

/** localStorage, or none where reading it throws (blocked storage). */
export function safeStorage(): Storage | undefined {
  try {
    return globalThis.localStorage ?? undefined;
  } catch {
    return undefined;
  }
}
