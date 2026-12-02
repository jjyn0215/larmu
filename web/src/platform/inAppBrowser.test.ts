import { describe, expect, it } from 'vitest';
import { inAppBrowser, openInBrowserUrl } from './inAppBrowser';

/* Real user agents (2024–2026) of the in-app browsers Google refuses to sign in from, and of browsers that are fine. */
const ANDROID_WV = 'Mozilla/5.0 (Linux; Android 14; SM-S926N Build/UP1A.231005.007; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.6778.39 Mobile Safari/537.36';
const IOS = 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148';
const UA = {
  kakaoAndroid: `${ANDROID_WV};KAKAOTALK 2411150`,
  kakaoIos: `${IOS} KAKAOTALK 10.9.0`,
  naverAndroid: `${ANDROID_WV} NAVER(inapp; search; 2000; 12.10.2)`,
  naverIos: `${IOS} NAVER(inapp; search; 2000; 12.10.2; 15PRO)`,
  lineAndroid: `${ANDROID_WV} Line/14.19.0/IAB`,
  lineIos: `${IOS} Safari Line/14.19.0`,
  instagramAndroid: `${ANDROID_WV} Instagram 357.0.0.25.101 Android (34/14; 480dpi; 1080x2340; samsung; SM-S926N; e1s; s5e9945; ko_KR; 123)`,
  instagramIos: `${IOS} Instagram 357.0.0.25.101 (iPhone15,3; iOS 17_6; ko_KR; ko; scale=3.00; 1290x2796; 123)`,
  facebookAndroid: `${ANDROID_WV} [FB_IAB/FB4A;FBAV/489.0.0.40.98;]`,
  facebookIos: `${IOS} [FBAN/FBIOS;FBAV/489.0.0.40.98;FBBV/123;FBDV/iPhone15,3;FBMD/iPhone;FBSN/iOS;FBSV/17.6;FBSS/3;FBID/phone;FBLC/ko_KR;FBOP/80]`,
  bandAndroid: `${ANDROID_WV} BAND/16.2.0 (Android 14)`,
  bandIos: `${IOS} BAND/16.2.0`,
  daumAndroid: `${ANDROID_WV} DaumApps/8.10.0 DaumDevice/mobile`,
  webview: 'Mozilla/5.0 (Linux; Android 13; Pixel 7 Build/TQ3A.230805.001; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/120.0.6099.230 Mobile Safari/537.36',
  chromeAndroid: 'Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36',
  samsung: 'Mozilla/5.0 (Linux; Android 14; SAMSUNG SM-S926N) AppleWebKit/537.36 (KHTML, like Gecko) SamsungBrowser/26.0 Chrome/122.0.0.0 Mobile Safari/537.36',
  whale: 'Mozilla/5.0 (Linux; Android 14; SM-S926N) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Whale/3.28.1.2 Mobile Safari/537.36',
  safariIos: `${IOS.replace('Mobile/15E148', 'Version/17.6 Mobile/15E148')} Safari/604.1`,
  chromeIos: `${IOS.replace('Mobile/15E148', 'CriOS/131.0.6778.73 Mobile/15E148')} Safari/604.1`,
  chromeDesktop: 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36',
  firefoxDesktop: 'Mozilla/5.0 (X11; Linux x86_64; rv:133.0) Gecko/20100101 Firefox/133.0',
};

describe('in-app browsers (Google refuses its sign-in there)', () => {
  it.each([
    ['kakaoAndroid', 'kakaotalk', 'android'], ['kakaoIos', 'kakaotalk', 'ios'],
    ['naverAndroid', 'naver', 'android'], ['naverIos', 'naver', 'ios'],
    ['lineAndroid', 'line', 'android'], ['lineIos', 'line', 'ios'],
    ['instagramAndroid', 'instagram', 'android'], ['instagramIos', 'instagram', 'ios'],
    ['facebookAndroid', 'facebook', 'android'], ['facebookIos', 'facebook', 'ios'],
    ['bandAndroid', 'band', 'android'], ['bandIos', 'band', 'ios'],
    ['daumAndroid', 'daum', 'android'], ['webview', 'webview', 'android'],
  ] as const)('%s → %s on %s', (ua, app, os) => {
    expect(inAppBrowser({ userAgent: UA[ua] })).toEqual({ app, os });
  });

  it.each(['chromeAndroid', 'samsung', 'whale', 'safariIos', 'chromeIos', 'chromeDesktop', 'firefoxDesktop'] as const)('%s is a browser of its own', (ua) => {
    expect(inAppBrowser({ userAgent: UA[ua] })).toBeNull();
  });

  it('iPadOS asking for desktop pages (it says Mac) is iOS', () => {
    const ua = 'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) KAKAOTALK 10.9.0';
    expect(inAppBrowser({ userAgent: ua, maxTouchPoints: 5 })).toEqual({ app: 'kakaotalk', os: 'ios' });
    expect(inAppBrowser({ userAgent: ua, maxTouchPoints: 0 })).toEqual({ app: 'kakaotalk', os: 'other' });
  });
});

describe('the way to a real browser keeps the whole address, fragment included', () => {
  const url = 'https://larmu.app/invite#tok_ABCDEFGHIJKLMNOPQRSTUV';

  it('KakaoTalk (Android and iOS): its openExternal scheme with the address encoded', () => {
    for (const os of ['android', 'ios'] as const) {
      const open = openInBrowserUrl({ app: 'kakaotalk', os }, url)!;
      expect(open).toBe('kakaotalk://web/openExternal?url=https%3A%2F%2Flarmu.app%2Finvite%23tok_ABCDEFGHIJKLMNOPQRSTUV');
      expect(decodeURIComponent(new URL(open).searchParams.get('url')!)).toBe(url);
    }
  });

  it('other Android web views: an intent for Chrome whose data (up to the last #) is the address with its fragment', () => {
    const open = openInBrowserUrl({ app: 'naver', os: 'android' }, `${url.replace('/invite', '/invite?x=1')}`)!;
    expect(open).toBe('intent://larmu.app/invite?x=1#tok_ABCDEFGHIJKLMNOPQRSTUV#Intent;scheme=https;package=com.android.chrome;end');
    // As Android's Intent.parseUri reads it: data = up to the last '#', `intent:` swapped for the scheme.
    const data = `https:${open.slice('intent:'.length, open.lastIndexOf('#'))}`;
    expect(data).toBe('https://larmu.app/invite?x=1#tok_ABCDEFGHIJKLMNOPQRSTUV');
    expect(openInBrowserUrl({ app: 'webview', os: 'android' }, 'http://127.0.0.1:5173/login')).toBe('intent://127.0.0.1:5173/login#Intent;scheme=http;package=com.android.chrome;end');
  });

  it('only http(s); a fragment only on the invite page and only a real token — nothing a looser intent parser could read', () => {
    const android = { app: 'line', os: 'android' } as const;
    const kakao = { app: 'kakaotalk', os: 'android' } as const;
    for (const bad of ['javascript:alert(1)', 'intent://x#Intent;end', 'file:///etc/passwd', 'not a url']) {
      expect(openInBrowserUrl(android, bad), bad).toBeNull();
      expect(openInBrowserUrl(kakao, bad), bad).toBeNull();
    }
    expect(openInBrowserUrl(android, 'https://larmu.app/invite#x;component=evil/.A#Intent;S.a=b'))
      .toBe('intent://larmu.app/invite#Intent;scheme=https;package=com.android.chrome;end');
    expect(openInBrowserUrl(android, 'https://larmu.app/login#tok_ABCDEFGHIJKLMNOPQRSTUV'))
      .toBe('intent://larmu.app/login#Intent;scheme=https;package=com.android.chrome;end');
    expect(openInBrowserUrl(kakao, 'https://larmu.app/login#anything')).toBe(`kakaotalk://web/openExternal?url=${encodeURIComponent('https://larmu.app/login')}`);
  });

  it('iOS outside KakaoTalk (and anything else): none — the person copies the link', () => {
    expect(openInBrowserUrl({ app: 'line', os: 'ios' }, url)).toBeNull();
    expect(openInBrowserUrl({ app: 'instagram', os: 'ios' }, url)).toBeNull();
    expect(openInBrowserUrl({ app: 'facebook', os: 'other' }, url)).toBeNull();
  });
});
