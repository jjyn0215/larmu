import { describe, expect, it } from 'vitest';
import { mobileKindOf } from './media';

describe('W6 phone and tablet browsers (W-D9: no ringing settings there; O2 re-check)', () => {
  it('phones: Chromium says so (UA Client Hints), or touch only on a phone-sized screen (iPhone Safari has no hints)', () => {
    expect(mobileKindOf({ userAgentData: { mobile: true }, platform: 'Linux armv81' }, true, { width: 412, height: 915 })).toBe('phone');
    expect(mobileKindOf({ platform: 'iPhone', maxTouchPoints: 5 }, true, { width: 393, height: 852 })).toBe('phone');
    expect(mobileKindOf({ platform: 'iPhone', maxTouchPoints: 5 }, true, { width: 932, height: 430 })).toBe('phone'); // landscape
  });

  it('tablets: Android tablets (hints say not mobile) and iPads, also in desktop mode (they report a Mac with touch points)', () => {
    expect(mobileKindOf({ userAgentData: { mobile: false }, platform: 'Linux armv81' }, true, { width: 800, height: 1280 })).toBe('tablet');
    expect(mobileKindOf({ userAgentData: { mobile: false }, platform: 'Linux armv81' }, true, { width: 600, height: 960 })).toBe('tablet'); // 7-inch
    expect(mobileKindOf({ platform: 'iPad', maxTouchPoints: 5 }, true, { width: 744, height: 1133 })).toBe('tablet'); // iPad mini
    expect(mobileKindOf({ platform: 'MacIntel', maxTouchPoints: 5 }, false, { width: 1024, height: 1366 })).toBe('tablet');
  });

  it('computers keep the setting: a mouse or trackpad as the primary pointer, also with a touch screen; a Mac without touch', () => {
    expect(mobileKindOf({ userAgentData: { mobile: false }, platform: 'Win32', maxTouchPoints: 10 }, false, { width: 1920, height: 1080 })).toBeNull();
    expect(mobileKindOf({ platform: 'MacIntel', maxTouchPoints: 0 }, false, { width: 1512, height: 982 })).toBeNull();
    expect(mobileKindOf({}, false, undefined)).toBeNull();
  });
});
