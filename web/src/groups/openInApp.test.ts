import { describe, expect, it } from 'vitest';
import { ANDROID_APP_ID, ANDROID_STORE_URL, isAndroid, openInAppUrl } from './openInApp';

const TOKEN = 'tok_ABCDEFGHIJKLMNOPQRSTUV';

/** As Android's `Intent.parseUri(uri, URI_INTENT_SCHEME)` reads the new format: data up to the last `#`, then `key=value;…`. */
function parseIntent(uri: string) {
  const at = uri.lastIndexOf('#');
  expect(uri.startsWith('#Intent;', at)).toBe(true);
  const fields = Object.fromEntries(uri.slice(at + '#Intent;'.length).split(';').filter((f) => f && f !== 'end').map((f) => {
    const eq = f.indexOf('=');
    return [f.slice(0, eq), decodeURIComponent(f.slice(eq + 1))];
  }));
  expect(uri.endsWith(';end')).toBe(true);
  const data = `${fields.scheme}:${uri.slice('intent:'.length, at)}`;
  return { data, fields };
}

describe('앱에서 열기: an intent for the app with the invite link it already takes', () => {
  it('hands the app https://larmu.app/invite#<token> (its App Link), the store page when it is not installed', () => {
    const uri = openInAppUrl(TOKEN)!;
    const { data, fields } = parseIntent(uri);
    expect(data).toBe(`https://larmu.app/invite#${TOKEN}`);
    expect(new URL(data).pathname).toBe('/invite'); // what the manifest's filter takes (path=/invite)
    expect(new URL(data).search).toBe(''); // the token only in the fragment: never in a request if a browser loads it
    expect(fields.package).toBe(ANDROID_APP_ID);
    expect(fields['S.browser_fallback_url']).toBe(ANDROID_STORE_URL);
    expect(fields['S.browser_fallback_url']).not.toContain(TOKEN);
    expect(ANDROID_STORE_URL).toBe('https://play.google.com/store/apps/details?id=app.larmu');
  });

  it('only a real invite token: nothing an intent parser could read as its own', () => {
    for (const bad of ['', 'short', `${TOKEN}#Intent;component=evil/.A`, `${TOKEN};S.x=y`, 'a'.repeat(65)]) expect(openInAppUrl(bad), bad).toBeNull();
  });

  it('Android only: Chrome, Samsung Internet and an app web view; not iOS, a desktop or Chrome’s desktop site', () => {
    const android = [
      'Mozilla/5.0 (Linux; Android 14; SM-S926N) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36',
      'Mozilla/5.0 (Linux; Android 14; SAMSUNG SM-S926N) AppleWebKit/537.36 (KHTML, like Gecko) SamsungBrowser/26.0 Chrome/122.0.0.0 Mobile Safari/537.36',
      'Mozilla/5.0 (Linux; Android 14; SM-S926N Build/UP1A.231005.007; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.6778.39 Mobile Safari/537.36;KAKAOTALK 2411150',
    ];
    const not = [
      'Mozilla/5.0 (iPhone; CPU iPhone OS 17_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.6 Mobile/15E148 Safari/604.1',
      'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36',
      'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36',
    ];
    for (const ua of android) expect(isAndroid({ userAgent: ua }), ua).toBe(true);
    for (const ua of not) expect(isAndroid({ userAgent: ua }), ua).toBe(false);
    expect(isAndroid({ userAgent: '' })).toBe(false);
    expect(isAndroid(undefined)).toBe(false);
  });
});
