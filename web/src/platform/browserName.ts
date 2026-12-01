import { validDeviceNameText } from './names';

type Brand = { brand: string; version?: string };
type NavigatorLike = {
  userAgent: string;
  platform?: string;
  maxTouchPoints?: number;
  userAgentData?: { brands?: readonly Brand[]; platform?: string };
};

/** UA Client Hints brands worth naming, most specific first (“Chromium” only when nothing else is there). */
const BRANDS: readonly [RegExp, string][] = [
  [/^Microsoft Edge$/, 'Edge'], [/^Opera$/, 'Opera'], [/^Brave$/, 'Brave'], [/^Samsung Internet$/, 'Samsung Internet'],
  [/^Google Chrome$/, 'Chrome'], [/^Chromium$/, 'Chromium'],
];
const CH_PLATFORMS: Record<string, string> = {
  Windows: 'Windows', macOS: 'macOS', Linux: 'Linux', Android: 'Android', 'Chrome OS': 'ChromeOS', ChromeOS: 'ChromeOS', iOS: 'iOS',
};
/** The user-agent string, for browsers without Client Hints (Firefox, Safari): order matters (Edge and Opera say Chrome too). */
const UA_BROWSERS: readonly [RegExp, string][] = [
  [/\bEdg(e|A|iOS)?\//, 'Edge'], [/\b(OPR|OPT)\//, 'Opera'], [/\bSamsungBrowser\//, 'Samsung Internet'], [/\b(Firefox|FxiOS)\//, 'Firefox'],
  [/\b(CriOS|Chrome)\//, 'Chrome'], [/\bVersion\/[\d.]+.*\bSafari\//, 'Safari'],
];
const UA_SYSTEMS: readonly [RegExp, string][] = [
  [/\bWindows\b/, 'Windows'], [/\b(iPhone|iPod)\b/, 'iOS'], [/\biPad\b/, 'iPadOS'], [/\bCrOS\b/, 'ChromeOS'], [/\bAndroid\b/, 'Android'],
  [/\b(Macintosh|Mac OS X)\b/, 'macOS'], [/\bLinux\b/, 'Linux'],
];

/**
 * This browser's name for its device row, e.g. “Chrome (Windows)” (orchestrator decision 2026-10-24: the web sends it when
 * signing in so that `replaced[].deviceName` and `activeRingers` have names). Client Hints first (low-entropy `brands` and
 * `platform`, no permission prompt), else the user-agent string. Only the browser and the system — no versions, nothing else
 * from the user agent, made again at every sign-in. Null when neither is known; the result follows the server's G3 rule.
 */
export function browserDeviceName(nav: NavigatorLike | undefined = typeof navigator === 'undefined' ? undefined : navigator): string | null {
  if (!nav) return null;
  const hints = nav.userAgentData;
  const brands = hints?.brands?.map((b) => b.brand) ?? [];
  const browser = BRANDS.find(([re]) => brands.some((b) => re.test(b)))?.[1] ?? UA_BROWSERS.find(([re]) => re.test(nav.userAgent))?.[1] ?? null;
  let system = (hints?.platform && CH_PLATFORMS[hints.platform]) || UA_SYSTEMS.find(([re]) => re.test(nav.userAgent))?.[1] || null;
  // iPadOS in desktop mode says it is a Mac.
  if (system === 'macOS' && nav.platform === 'MacIntel' && (nav.maxTouchPoints ?? 0) > 1) system = 'iPadOS';
  // `Chrome (Windows)` (copy-diet §3 F); names already saved stay as they are.
  const name = browser && system ? `${browser} (${system})` : browser ?? system ?? '';
  return name ? validDeviceNameText(name) : null;
}
