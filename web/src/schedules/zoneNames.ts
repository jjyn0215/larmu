import { useEffect, useSyncExternalStore } from 'react';

/*
 * A time zone's place in the UI language (web polish 2026-12-03: “Seoul (UTC+9)”, “한국 표준시”, “New York” were all in use,
 * and Japanese showed English cities). The app reads ICU's exemplar city (AndroidPorts.zoneName); the browser has no such
 * call, but Intl writes a zone with no short name in the CLDR location form — “뉴욕 시간”, “ニューヨーク時間”,
 * “New York Time”, and the country for a country with one zone (“대한민국 시간”) — so the place is that form without its
 * words around it, found by formatting a zone whose place is known (Asia/Seoul, the region KR). Where the language has a
 * short name instead (“JST”, “ET”), the English location says where it is: a country is named in the UI language, a city
 * stays as English writes it; last, the IANA city.
 *
 * Chrome's ICU data has the countries in every language but the cities in English only (“New York 시간”): the cities come from
 * a table per language generated with Node's full ICU data (scripts/gen-zone-places.mjs, zone-places/<id>.json), loaded when
 * the language is used ([useZonePlaces]) and read before Intl.
 */

const tableLoaders = import.meta.glob<{ default: Record<string, string> }>('./zone-places/*.json');
const tables = new Map<string, Record<string, string>>();
const loading = new Map<string, Promise<void>>();
let version = 0;
const listeners = new Set<() => void>();

/** Brings [lang]'s city table (once; a failed load is tried again next time). */
export function loadZonePlaces(lang: string): Promise<void> {
  if (tables.has(lang)) return Promise.resolve();
  const load = tableLoaders[`./zone-places/${lang}.json`];
  if (!load) { tables.set(lang, {}); return Promise.resolve(); }
  let pending = loading.get(lang);
  if (!pending) {
    pending = load().then((m) => {
      tables.set(lang, m.default);
      cache.delete(lang);
      version++;
      for (const l of listeners) l();
    }).finally(() => loading.delete(lang));
    loading.set(lang, pending);
  }
  return pending;
}

/** For components that name zones: renders again once [lang]'s cities are here. */
export function useZonePlaces(lang: string): number {
  useEffect(() => { void loadZonePlaces(lang).catch(() => {}); }, [lang]);
  return useSyncExternalStore((l) => { listeners.add(l); return () => listeners.delete(l); }, () => version, () => version);
}

const cache = new Map<string, Map<string, string>>();
const PROBE_ZONE = 'Asia/Seoul';
const PROBE_REGION = 'KR';
/** en-001: English without the US short names (ET, PT), so every zone is in the location form. */
const ENGLISH = 'en-001';

function shortGeneric(locale: string, zone: string): string | null {
  try {
    return new Intl.DateTimeFormat(locale, { timeZone: zone, timeZoneName: 'shortGeneric' }).formatToParts(0).find((p) => p.type === 'timeZoneName')?.value ?? null;
  } catch {
    return null;
  }
}

function regionName(locale: string, code: string): string | null {
  try {
    const name = new Intl.DisplayNames(locale, { type: 'region', fallback: 'none' }).of(code);
    return name && name !== code ? name : null;
  } catch {
    return null;
  }
}

/** The words around a place in [locale]'s location form (`{0} 시간` → ['', ' 시간']); null where it cannot be found. */
const patterns = new Map<string, readonly [string, string] | null>();
function pattern(locale: string): readonly [string, string] | null {
  if (patterns.has(locale)) return patterns.get(locale)!;
  const full = shortGeneric(locale, PROBE_ZONE);
  const place = regionName(locale, PROBE_REGION);
  const at = full && place ? full.indexOf(place) : -1;
  const found = at >= 0 ? [full!.slice(0, at), full!.slice(at + place!.length)] as const : null;
  patterns.set(locale, found);
  return found;
}

function placeIn(locale: string, zone: string): string | null {
  const words = pattern(locale);
  const full = shortGeneric(locale, zone);
  if (!words || !full) return null;
  const [before, after] = words;
  if (!full.startsWith(before) || !full.endsWith(after) || full.length <= before.length + after.length) return null;
  const place = full.slice(before.length, full.length - after.length).trim();
  return place && !/^(GMT|UTC)/.test(place) ? place : null;
}

/** English country name → region code (for a place English names by its country). */
let countries: Map<string, string> | null = null;
function countryCode(name: string): string | null {
  if (!countries) {
    countries = new Map();
    const A = 65;
    for (let i = 0; i < 26; i++) for (let j = 0; j < 26; j++) {
      const code = String.fromCharCode(A + i, A + j);
      const en = regionName(ENGLISH, code);
      if (en) countries.set(en, code);
    }
  }
  return countries.get(name) ?? null;
}

/**
 * Middle dots (the user's rule: none in the UI). CLDR writes some places with one (ブラン・サブロン, 迪蒙·迪维尔, ボスニア・
 * ヘルツェゴビナ): the tables leave those out (scripts/gen-zone-places.mjs, the same set) and a browser with the full data does
 * not use them either, so such a place is named as for a city with no name in the language (the country, or English).
 */
export const MIDDLE_DOT = /[\u00B7\u0387\u16EB\u2022\u2027\u2219\u22C5\u2E31\u30FB\u318D\uA78F\uFF65]/u;
const noDot = (s: string | null) => (s && !MIDDLE_DOT.test(s) ? s : null);

const ianaCity = (zone: string) => (zone.split('/').pop() ?? zone).replace(/_/g, ' ');

/** The place of [zone] in [lang] (a BCP 47 language: `ko`, `ja`, `en`, `zh-Hant`). */
export function zonePlace(lang: string, zone: string): string {
  let names = cache.get(lang);
  if (!names) { names = new Map(); cache.set(lang, names); }
  const known = names.get(zone);
  if (known !== undefined) return known;
  const city = tables.get(lang)?.[zone];
  if (city) { names.set(zone, city); return city; }
  const locale = lang === 'en' || lang.startsWith('en-') ? ENGLISH : lang;
  let place = noDot(placeIn(locale, zone));
  if (place === null) {
    const english = placeIn(ENGLISH, zone);
    const code = english ? countryCode(english) : null;
    place = (code ? noDot(regionName(locale, code)) : null) ?? english ?? ianaCity(zone);
  }
  names.set(zone, place);
  return place;
}
