import { INVITE_TOKEN } from './inviteToken';

/** The Android app (androidApp/build.gradle.kts `applicationId`, release) and its store page. */
export const ANDROID_APP_ID = 'app.larmu';
export const ANDROID_STORE_URL = `https://play.google.com/store/apps/details?id=${ANDROID_APP_ID}`;
/** The host of the app's invite App Link (AndroidManifest: `https://larmu.app/invite`, the token in the fragment). */
const APP_LINK_HOST = 'larmu.app';

type NavigatorLike = { userAgent: string };

/**
 * An Android browser (Chrome, Samsung Internet, an app's web view…): only there can an intent open the app. A desktop browser,
 * iOS, and Chrome's “desktop site” on a phone (no `Android` in its user agent) are not.
 */
export function isAndroid(nav: NavigatorLike | undefined = typeof navigator === 'undefined' ? undefined : navigator): boolean {
  return !!nav?.userAgent && /\bAndroid\b/.test(nav.userAgent);
}

/**
 * “앱에서 열기” on the invite page (user decision 2026-12-03): an intent for the app with the same link the app takes as an App
 * Link, `https://larmu.app/invite#<token>` — for where App Links do not open the app (a messenger's web view, an APK installed
 * by hand). Not installed: the browser goes to the store page (`S.browser_fallback_url`, without the token).
 *
 * The token stays in the fragment. Android's `Intent.parseUri` takes the data up to the URI's **last** `#` (`#Intent;…;end`), so
 * `intent://larmu.app/invite#<token>#Intent;scheme=https;…` hands the app `https://larmu.app/invite#<token>` — what its link
 * parser (`InviteRules.token`) already reads. Opening an intent is no request: the browser gives it to the system, and a
 * fragment never goes in a request either, so the token reaches no server log or `Referer` (were it a query, a browser that
 * loaded the address itself would send it). Only a real invite token is put in (no `#` or `;` an intent parser could read).
 */
export function openInAppUrl(token: string): string | null {
  if (!INVITE_TOKEN.test(token)) return null;
  return `intent://${APP_LINK_HOST}/invite#${token}#Intent;scheme=https;package=${ANDROID_APP_ID};` +
    `S.browser_fallback_url=${encodeURIComponent(ANDROID_STORE_URL)};end`;
}
