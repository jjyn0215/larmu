import { describe, expect, it } from 'vitest';
import { browserDeviceName } from './browserName';

const ua = {
  chromeWin: 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36',
  edgeWin: 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36 Edg/141.0.0.0',
  firefoxMac: 'Mozilla/5.0 (Macintosh; Intel Mac OS X 14.6; rv:144.0) Gecko/20100101 Firefox/144.0',
  safariMac: 'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15',
  firefoxLinux: 'Mozilla/5.0 (X11; Linux x86_64; rv:144.0) Gecko/20100101 Firefox/144.0',
  safariIphone: 'Mozilla/5.0 (iPhone; CPU iPhone OS 26_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Mobile/15E148 Safari/604.1',
  samsungAndroid: 'Mozilla/5.0 (Linux; Android 15; SM-S926N) AppleWebKit/537.36 (KHTML, like Gecko) SamsungBrowser/28.0 Chrome/130.0.0.0 Mobile Safari/537.36',
};

describe('browser name for the web device row (sent at sign-in once the server reads it)', () => {
  it('Client Hints first: the specific brand over Chromium, the platform', () => {
    expect(browserDeviceName({ userAgent: ua.chromeWin, userAgentData: { brands: [{ brand: 'Not)A;Brand' }, { brand: 'Chromium' }, { brand: 'Google Chrome' }], platform: 'Windows' } }))
      .toBe('Chrome (Windows)');
    expect(browserDeviceName({ userAgent: ua.edgeWin, userAgentData: { brands: [{ brand: 'Chromium' }, { brand: 'Microsoft Edge' }], platform: 'Windows' } }))
      .toBe('Edge (Windows)');
    expect(browserDeviceName({ userAgent: '', userAgentData: { brands: [{ brand: 'Chromium' }], platform: 'Chrome OS' } })).toBe('Chromium (ChromeOS)');
  });

  it('the user agent without Client Hints (Firefox, Safari); Edge and Samsung Internet before Chrome', () => {
    expect(browserDeviceName({ userAgent: ua.firefoxMac })).toBe('Firefox (macOS)');
    expect(browserDeviceName({ userAgent: ua.safariMac })).toBe('Safari (macOS)');
    expect(browserDeviceName({ userAgent: ua.firefoxLinux })).toBe('Firefox (Linux)');
    expect(browserDeviceName({ userAgent: ua.safariIphone })).toBe('Safari (iOS)');
    expect(browserDeviceName({ userAgent: ua.edgeWin })).toBe('Edge (Windows)');
    expect(browserDeviceName({ userAgent: ua.samsungAndroid })).toBe('Samsung Internet (Android)');
    expect(browserDeviceName({ userAgent: ua.chromeWin })).toBe('Chrome (Windows)');
  });

  it('iPadOS in desktop mode, half-known and unknown agents', () => {
    expect(browserDeviceName({ userAgent: ua.safariMac, platform: 'MacIntel', maxTouchPoints: 5 })).toBe('Safari (iPadOS)');
    expect(browserDeviceName({ userAgent: 'SomeBot/1.0 (Windows NT 10.0)' })).toBe('Windows');
    expect(browserDeviceName({ userAgent: 'curl/8.0' })).toBeNull();
    expect(browserDeviceName(undefined)).toBeNull();
  });
});
