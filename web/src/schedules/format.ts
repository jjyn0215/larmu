import type { Profile } from '../api';
import type { Translate } from '../i18n/I18nProvider';
import type { Lang } from '../i18n/strings';
import { hasDay } from './content';
import { language } from '../i18n/languages';
import { zonePlace } from './zoneNames';

/*
 * Display formatting for server values (PRD 4 글로벌 형식): the UI language picks the words, the account's format locale
 * (`formatLocale`) the region (date order, first day of the week), `displayZoneId` where instants are shown, `hourCycle`
 * 12/24. Only server-given instants and dates are formatted here; no occurrence is ever computed on the web.
 */

const ISO_DAYS = [1, 2, 3, 4, 5, 6, 7] as const;
/** Regions whose week starts on Sunday when the browser has no week data (design i18n.js FIRST). */
const SUNDAY_REGIONS = new Set(['KR', 'US', 'CA', 'JP', 'TW', 'HK', 'IL', 'BR', 'MX', 'PH', 'IN', 'AU']);

const pad = (n: number) => String(n).padStart(2, '0');

/** `YYYY-MM-DD` ± [days] (plain calendar dates, no zone involved). */
export function addDays(date: string, days: number): string {
  const [y, m, d] = date.split('-').map(Number);
  const t = new Date(Date.UTC(y, m - 1, d + days));
  return `${t.getUTCFullYear()}-${pad(t.getUTCMonth() + 1)}-${pad(t.getUTCDate())}`;
}

export const daysBetween = (from: string, to: string): number => {
  const ms = (s: string) => { const [y, m, d] = s.split('-').map(Number); return Date.UTC(y, m - 1, d); };
  return Math.round((ms(to) - ms(from)) / 86_400_000);
};

/** ISO weekday (1 Monday … 7 Sunday) of a plain date. */
export const isoDayOf = (date: string): number => {
  const [y, m, d] = date.split('-').map(Number);
  return ((new Date(Date.UTC(y, m - 1, d)).getUTCDay() + 6) % 7) + 1;
};

/** Today's date on the wall clock of [zone]. */
export function dateIn(zone: string, at: number): string {
  const parts = new Intl.DateTimeFormat('en-US', { timeZone: zone, year: 'numeric', month: '2-digit', day: '2-digit' }).formatToParts(at);
  const get = (type: string) => parts.find((p) => p.type === type)?.value ?? '';
  return `${get('year')}-${get('month')}-${get('day')}`;
}

/** UI language with the format locale's region (`en` + `ko-KR` → `en-KR`). */
export function intlLocale(lang: Lang, formatLocale: string): string {
  const region = (() => { try { return new Intl.Locale(formatLocale).region; } catch { return undefined; } })();
  // The language and script of [lang] (zh-Hant stays zh-Hant; the pseudo-locale en-XA is en), the region of the format.
  const base = (() => { const l = new Intl.Locale(lang); return l.script ? `${l.language}-${l.script}` : l.language; })();
  return region ? `${base}-${region}` : base;
}

/** First day of the week for the format locale (1 Monday … 7 Sunday). */
export function firstDayOf(formatLocale: string): number {
  try {
    const locale = new Intl.Locale(formatLocale) as Intl.Locale & { getWeekInfo?: () => { firstDay: number }; weekInfo?: { firstDay: number } };
    const info = locale.getWeekInfo?.() ?? locale.weekInfo;
    if (info?.firstDay) return info.firstDay;
    return SUNDAY_REGIONS.has(locale.region ?? '') ? 7 : 1;
  } catch {
    return 1;
  }
}

export interface Formats {
  /** The UI language (zone places are per language: useZonePlaces). */
  lang: Lang;
  locale: string;
  zone: string;
  h12: boolean;
  /** Week order, ISO days starting at the region's first day. */
  week: number[];
  /** `07:00` (wall time of a rule) → `07:00` / `오전 7:00` / `7:00 AM`. */
  wallTime(hhmm: string): string;
  /** A server instant's time in the display zone. */
  instantTime(iso: string): string;
  today(at?: number): string;
  /** `오늘`/`Today`, `내일`, `어제` for the dates next to [today]; otherwise null. */
  relativeDay(date: string, today: string): string | null;
  /** `10월 24일 (토)` / `Sat, Oct 24`. */
  dayLabel(date: string): string;
  /** Next ring: `오늘 07:00`, `10월 24일 (토) 06:30`. */
  whenLabel(iso: string, displayLocalDate: string, at?: number): string;
  /** `50분 후` / `in 50 minutes` (largest whole unit). */
  remain(iso: string, at?: number): string;
  ago(iso: string, at?: number): string;
  weekdayShort(isoDay: number): string;
  weekdayLong(isoDay: number): string;
  /** Repeat as the design words it: every day, weekdays, weekends, once, or the days in week order. */
  days(bits: number): string;
  /**
   * Where a zone is, in the UI language (`뉴욕`, `ニューヨーク`, `New York`; a country with one zone by the country: `대한민국`).
   * Every place a zone is named uses it (web polish 2026-12-03: one form, not “Seoul”, “한국 표준시” and “New York”).
   */
  zoneName(zone: string): string;
  /** The zone with today's offset: `뉴욕 (UTC−5)` — the picker, the peek and the conflict comparison. */
  zoneLabel(zone: string, at?: number): string;
  utcOffset(zone: string, at?: number): string;
  /** The language's names for before and after noon (`오전`, `오후`; `AM`, `PM`), for a 12-hour account's time picker. */
  dayPeriods: readonly [string, string];
  /** Whether the language writes the day period before the hour (`오전 7:05`) or after it (`7:05 AM`). */
  periodFirst: boolean;
  hourCycleName: string;
}

export function makeFormats(t: Translate, lang: Lang, profile: Pick<Profile, 'formatLocale' | 'displayZoneId' | 'hourCycle'>): Formats {
  const locale = intlLocale(lang, profile.formatLocale);
  const zone = profile.displayZoneId;
  const h12 = profile.hourCycle === 'H12';
  const first = firstDayOf(profile.formatLocale);
  const week = ISO_DAYS.map((_, i) => ((first - 1 + i) % 7) + 1);
  const timeOpts: Intl.DateTimeFormatOptions = h12 ? { hour: 'numeric', minute: '2-digit', hourCycle: 'h12' } : { hour: '2-digit', minute: '2-digit', hourCycle: 'h23' };
  const wallFmt = new Intl.DateTimeFormat(locale, { ...timeOpts, timeZone: 'UTC' });
  const instantFmt = new Intl.DateTimeFormat(locale, { ...timeOpts, timeZone: zone });
  const dayFmt = new Intl.DateTimeFormat(locale, { timeZone: 'UTC', month: language(lang).month, day: 'numeric', weekday: 'short' });
  const shortDay = new Intl.DateTimeFormat(locale, { timeZone: 'UTC', weekday: 'short' });
  const longDay = new Intl.DateTimeFormat(locale, { timeZone: 'UTC', weekday: 'long' });
  const rtf = new Intl.RelativeTimeFormat(locale, { numeric: 'auto' });
  // en capitalises a relative day it starts a line with; whether es and fr do is decided with their translations (S2).
  const capital = (s: string) => (lang === 'en' ? s.charAt(0).toUpperCase() + s.slice(1) : s);
  const plainDate = (date: string) => { const [y, m, d] = date.split('-').map(Number); return Date.UTC(y, m - 1, d, 12); };
  const monday = Date.UTC(2024, 0, 1, 12); // 2024-01-01 was a Monday

  // The day periods as the language writes them with a 12-hour time (9:00 and 21:00), and on which side of the hour.
  const periodParts = (h: number) => new Intl.DateTimeFormat(locale, { hour: 'numeric', hourCycle: 'h12', timeZone: 'UTC' }).formatToParts(Date.UTC(2024, 0, 1, h));
  const amParts = periodParts(9);
  const periodOf = (parts: Intl.DateTimeFormatPart[], fallback: string) => parts.find((p) => p.type === 'dayPeriod')?.value ?? fallback;
  const dayPeriods = [periodOf(amParts, 'AM'), periodOf(periodParts(21), 'PM')] as const;
  const periodFirst = amParts.findIndex((p) => p.type === 'dayPeriod') < amParts.findIndex((p) => p.type === 'hour');

  const relative = (minutes: number) => {
    const abs = Math.abs(minutes);
    if (abs < 0.5) return rtf.format(0, 'second'); // “지금”/“now”, not Intl's “현재 분”/“this minute”
    if (abs < 60) return rtf.format(Math.round(minutes), 'minute');
    if (abs < 48 * 60) return rtf.format(Math.trunc(minutes / 60), 'hour');
    return rtf.format(Math.trunc(minutes / 1440), 'day');
  };

  const self: Formats = {
    lang, locale, zone, h12, week, dayPeriods, periodFirst,
    wallTime(hhmm) {
      const [h, m] = hhmm.split(':').map(Number);
      return wallFmt.format(Date.UTC(2024, 0, 1, h, m));
    },
    instantTime: (iso) => instantFmt.format(Date.parse(iso)),
    today: (at = Date.now()) => dateIn(zone, at),
    relativeDay(date, today) {
      const diff = daysBetween(today, date);
      return Math.abs(diff) <= 1 ? capital(rtf.format(diff, 'day')) : null;
    },
    dayLabel: (date) => dayFmt.format(plainDate(date)),
    whenLabel(iso, displayLocalDate, at = Date.now()) {
      return `${self.relativeDay(displayLocalDate, self.today(at)) ?? self.dayLabel(displayLocalDate)} ${self.instantTime(iso)}`;
    },
    remain: (iso, at = Date.now()) => relative((Date.parse(iso) - at) / 60_000),
    ago: (iso, at = Date.now()) => relative((Date.parse(iso) - at) / 60_000),
    weekdayShort: (isoDay) => shortDay.format(monday + (isoDay - 1) * 86_400_000),
    weekdayLong: (isoDay) => longDay.format(monday + (isoDay - 1) * 86_400_000),
    days(bits) {
      if (bits === 0) return t('days.once');
      if (bits === 127) return t('days.every');
      if (bits === 31) return t('days.weekdays');
      if (bits === 96) return t('days.weekend');
      // The language's list form (`app.days.join`: ko and en `a, b`, ja `a、b`), as the app joins days.
      return week.filter((d) => hasDay(bits, d)).map((d) => self.weekdayShort(d)).reduce((a, b) => t('app.days.join', { a, b }));
    },
    zoneName: (z) => zonePlace(lang, z),
    utcOffset(z, at = Date.now()) {
      const name = new Intl.DateTimeFormat('en-US', { timeZone: z, timeZoneName: 'longOffset' }).formatToParts(at).find((p) => p.type === 'timeZoneName')?.value ?? 'GMT';
      const m = /GMT([+-])(\d{2}):(\d{2})/.exec(name);
      if (!m) return 'UTC';
      const minutes = m[3] === '00' ? '' : `:${m[3]}`;
      return `UTC${m[1] === '-' ? '−' : '+'}${Number(m[2])}${minutes}`;
    },
    zoneLabel: (z, at = Date.now()) => `${self.zoneName(z)} (${self.utcOffset(z, at)})`,
    hourCycleName: t(h12 ? 'set.h12' : 'set.h24'),
  };
  return self;
}
