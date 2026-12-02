/** The origin untrusted paths are resolved against: never a real site, so anything that leaves it is another site's. */
const BASE = 'https://larmu.invalid';

/**
 * A path of this site from untrusted text (`/login?next=`, the way back from Google's sign-in), or null. It must start with
 * one `/`, have no `\` (browsers read it as `/`: `/\evil.example` is `//evil.example`), and still be this site once resolved
 * (`new URL` also drops tabs and newlines: `/\t/evil.example` is caught here). The caller takes `pathname` and `search` from
 * the result — normalized (`..`, encoding) — never the text it was given.
 */
export function sitePath(raw: string): URL | null {
  if (!raw.startsWith('/') || raw.startsWith('//') || raw.includes('\\')) return null;
  let url: URL;
  try {
    url = new URL(raw, BASE);
  } catch {
    return null;
  }
  return url.origin === BASE ? url : null;
}
