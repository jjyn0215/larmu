/**
 * Browser-local display preferences (language, theme, blur). Not account data: nothing here is sent to the server, and
 * storage failures (private mode, quota, disabled storage) fall back to defaults instead of breaking the page.
 */
const PREFIX = 'larmu.';

export function readPref(name: string): string | null {
  try {
    return globalThis.localStorage?.getItem(PREFIX + name) ?? null;
  } catch {
    return null;
  }
}

export function writePref(name: string, value: string | null): void {
  try {
    if (value === null) globalThis.localStorage?.removeItem(PREFIX + name);
    else globalThis.localStorage?.setItem(PREFIX + name, value);
  } catch {
    // Display preferences are best effort.
  }
}
