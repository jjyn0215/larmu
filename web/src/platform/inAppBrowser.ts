import { INVITE_TOKEN } from '../groups/inviteToken';

/**
 * In-app browsers (the web views of messengers and social apps): Google refuses its sign-in there (OAuth `disallowed_useragent`,
 * “Use secure browsers”), by redirect and popup alike, so the sign-in and invite pages send the person to a real browser
 * instead (user decision 2026-12-02; the list and why in deploy/README “인앱 브라우저”).
 *
 * Told from the user-agent string: each app adds its own token, and an Android WebView says `; wv)` — the token Google
 * itself looks for. iOS web views of other apps are not guessed (a home-screen web app looks alike); only the named apps.
 */
export type InAppApp = 'kakaotalk' | 'naver' | 'line' | 'instagram' | 'facebook' | 'band' | 'daum' | 'webview';
export type InAppOs = 'android' | 'ios' | 'other';
export type InAppBrowser = { app: InAppApp; os: InAppOs };

type NavigatorLike = { userAgent: string; platform?: string; maxTouchPoints?: number };

/** Each app's own token in its user agent (examples in inAppBrowser.test.ts). Named apps first, the bare web view last. */
const APPS: readonly [RegExp, InAppApp][] = [
  [/\bKAKAOTALK\b/i, 'kakaotalk'],
  [/\bNAVER\(inapp;/, 'naver'],
  [/\bLine\/\d/, 'line'],
  [/\bInstagram \d/, 'instagram'],
  [/\b(FBAN|FBAV|FB_IAB)\//, 'facebook'],
  [/\bBAND\/\d/, 'band'],
  [/\bDaumApps\//, 'daum'],
  [/; wv\)/, 'webview'],
];

function osOf(nav: NavigatorLike): InAppOs {
  if (/\bAndroid\b/.test(nav.userAgent)) return 'android';
  if (/\b(iPhone|iPad|iPod)\b/.test(nav.userAgent)) return 'ios';
  // iPadOS asks for desktop pages and says it is a Mac.
  if (/\bMacintosh\b/.test(nav.userAgent) && (nav.maxTouchPoints ?? 0) > 1) return 'ios';
  return 'other';
}

/** This page's in-app browser, or null in a browser of its own (Chrome, Safari, Samsung Internet, a Custom Tab…). */
export function inAppBrowser(nav: NavigatorLike | undefined = typeof navigator === 'undefined' ? undefined : navigator): InAppBrowser | null {
  if (!nav?.userAgent) return null;
  const app = APPS.find(([re]) => re.test(nav.userAgent))?.[1];
  return app ? { app, os: osOf(nav) } : null;
}

/**
 * The address that hands [url] to a real browser, or null where there is none (iOS outside KakaoTalk: the person copies the
 * link; an address that is not http(s)).
 * - KakaoTalk (Android and iOS): its own `kakaotalk://web/openExternal?url=`.
 * - Other Android web views: an intent for Chrome. Android reads an intent URI's data up to its last `#` (`#Intent;…;end`), so
 *   the page's own fragment (an invite token) stays in the address Chrome opens.
 * Only an invite page's fragment goes along, and only a real invite token (no `#` or `;` for a looser intent parser to read
 * as its own); any other fragment is dropped.
 */
export function openInBrowserUrl(browser: InAppBrowser, url: string): string | null {
  let u: URL;
  try {
    u = new URL(url);
  } catch {
    return null;
  }
  if (u.protocol !== 'https:' && u.protocol !== 'http:') return null;
  const token = u.hash.slice(1);
  u.hash = u.pathname === '/invite' && INVITE_TOKEN.test(token) ? token : '';
  if (browser.app === 'kakaotalk') return `kakaotalk://web/openExternal?url=${encodeURIComponent(u.href)}`;
  if (browser.os !== 'android') return null;
  return `intent://${u.host}${u.pathname}${u.search}${u.hash}#Intent;scheme=${u.protocol.replace(/:$/, '')};package=com.android.chrome;end`;
}
