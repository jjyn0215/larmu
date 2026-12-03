#!/usr/bin/env node
// Time zone places in each language (web polish 2026-12-03): Chrome's ICU data names countries in every language but cities
// only in English (“New York 시간”), so the web cannot ask the browser for “뉴욕”. Node ships the full ICU data: this writes,
// per language of ui-contract/i18n/languages.json (en needs none), the cities the CLDR location form names —
// src/schedules/zone-places/<id>.json, `{ "America/New_York": "뉴욕" }` — which src/schedules/zoneNames.ts reads before Intl.
// Countries are left to Intl.DisplayNames in the browser. Run again after a Node (ICU) update or a new language:
//   node web/scripts/gen-zone-places.mjs
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';

const languages = JSON.parse(readFileSync(new URL('../../ui-contract/i18n/languages.json', import.meta.url), 'utf8'));
const out = new URL('../src/schedules/zone-places/', import.meta.url);
mkdirSync(out, { recursive: true });

const shortGeneric = (locale, zone) =>
  new Intl.DateTimeFormat(locale, { timeZone: zone, timeZoneName: 'shortGeneric' }).formatToParts(0).find((p) => p.type === 'timeZoneName')?.value ?? '';
const regionName = (locale, code) => {
  const name = new Intl.DisplayNames(locale, { type: 'region', fallback: 'none' }).of(code);
  return name && name !== code ? name : null;
};

if (regionName('ja', 'US') === null || !/ニューヨーク/.test(shortGeneric('ja', 'America/New_York'))) {
  throw new Error('This Node has no full ICU data (localized city names): use an official Node build');
}

// Middle dots (the user's rule: none in the UI; CLDR writes ブラン・サブロン, 迪蒙·迪维尔): such a city is left out, not
// respelled, so the app shows what it shows for a city it has no name for (the country, or the English city).
// Same set as MIDDLE_DOT in src/schedules/zoneNames.ts.
const MIDDLE_DOT = /[\u00B7\u0387\u16EB\u2022\u2027\u2219\u22C5\u2E31\u30FB\u318D\uA78F\uFF65]/u;

const zones = Intl.supportedValuesOf('timeZone');
for (const { id } of languages) {
  if (id === 'en') continue;
  // The words around a place in this language's location form, from a zone whose place (the country KR) is known.
  const full = shortGeneric(id, 'Asia/Seoul');
  const country = regionName(id, 'KR');
  const at = country ? full.indexOf(country) : -1;
  if (at < 0) throw new Error(`${id}: no location form for Asia/Seoul (${full})`);
  const [before, after] = [full.slice(0, at), full.slice(at + country.length)];
  const countries = new Set();
  for (let i = 0; i < 26; i++) for (let j = 0; j < 26; j++) {
    const name = regionName(id, String.fromCharCode(65 + i, 65 + j));
    if (name) countries.add(name);
  }
  const places = {};
  for (const zone of zones) {
    const name = shortGeneric(id, zone);
    if (!name.startsWith(before) || !name.endsWith(after) || name.length <= before.length + after.length) continue;
    const place = name.slice(before.length, name.length - after.length).trim();
    if (!place || /^(GMT|UTC)/.test(place) || countries.has(place)) continue; // offsets; countries: the browser names those
    if (MIDDLE_DOT.test(place)) continue;
    places[zone] = place;
  }
  writeFileSync(new URL(`${id}.json`, out), `${JSON.stringify(places, Object.keys(places).sort(), 1)}\n`);
  console.log(`${id}: ${Object.keys(places).length} cities`);
}
