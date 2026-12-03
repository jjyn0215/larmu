// @vitest-environment jsdom
import { fireEvent, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { translate, type Lang } from '../i18n/strings';
import { renderUi } from '../test/dom';
import { makeFormats } from './format';
import { TimeFields } from './TimeFields';
import { loadZonePlaces, MIDDLE_DOT, zonePlace } from './zoneNames';
import ko from './zone-places/ko.json';
import ja from './zone-places/ja.json';

/* Web polish 2026-12-03: one way to name a time zone, in the UI language; the time picker follows the account's 12/24 hours. */
const formats = (lang: Lang, hourCycle: 'H12' | 'H23' = 'H23') =>
  makeFormats((k, p) => translate(lang, k, p), lang, { formatLocale: 'ko-KR', displayZoneId: 'Asia/Seoul', hourCycle });

describe('time zone names', () => {
  it('a city in the UI language where the country has several zones; the country where it has one', () => {
    expect(zonePlace('ko', 'America/New_York')).toBe('뉴욕');
    expect(zonePlace('ja', 'America/New_York')).toBe('ニューヨーク');
    expect(zonePlace('en', 'America/New_York')).toBe('New York');
    expect(zonePlace('ko', 'Asia/Seoul')).toBe('대한민국');
    expect(zonePlace('ja', 'Asia/Seoul')).toBe('韓国');
  });

  it('where the language has a short name instead (JST, ET) it still says the place', () => {
    expect(zonePlace('ja', 'Asia/Tokyo')).toBe('日本');
    expect(zonePlace('en', 'America/Los_Angeles')).toBe('Los Angeles');
  });

  it('review: no middle dot in any generated table nor in any name shown; such a place falls back (country or English)', async () => {
    const tables = import.meta.glob<Record<string, string>>('./zone-places/*.json', { eager: true, import: 'default' });
    expect(Object.keys(tables).length).toBeGreaterThan(0);
    for (const [file, table] of Object.entries(tables)) {
      const dotted = Object.entries(table).filter(([, name]) => MIDDLE_DOT.test(name));
      expect(dotted, file).toEqual([]);
    }
    const langs = Object.keys(tables).map((f) => f.replace(/^.*\/(.+)\.json$/, '$1'));
    for (const lang of langs) await loadZonePlaces(lang);
    const zones = Intl.supportedValuesOf('timeZone');
    for (const lang of langs) {
      const dotted = zones.map((z) => [z, zonePlace(lang, z)]).filter(([, n]) => MIDDLE_DOT.test(n));
      expect(dotted, lang).toEqual([]);
    }
    expect(zonePlace('ja', 'America/Blanc-Sablon')).toBe('Blanc-Sablon');
    expect(zonePlace('zh-Hans', 'Antarctica/DumontDUrville')).not.toMatch(MIDDLE_DOT);
  });

  it('every zone has its own name in ko, ja and en', () => {
    const zones = Intl.supportedValuesOf('timeZone');
    for (const lang of ['ko', 'ja', 'en']) {
      const names = zones.map((z) => zonePlace(lang, z));
      expect(names.every((n) => n.trim() !== '' && !/^(GMT|UTC)[+−-]/.test(n)), lang).toBe(true);
      expect(new Set(names).size, lang).toBe(zones.length);
    }
  });

  it('the cities Chrome names only in English come from the tables made with full ICU data (scripts/gen-zone-places.mjs)', async () => {
    const zones = new Set(Intl.supportedValuesOf('timeZone'));
    for (const table of [ko, ja] as Record<string, string>[]) {
      expect(Object.keys(table).length).toBeGreaterThan(150);
      for (const [zone, place] of Object.entries(table)) {
        expect(zones.has(zone), zone).toBe(true);
        expect(place.trim(), zone).not.toBe('');
      }
    }
    expect((ko as Record<string, string>)['America/New_York']).toBe('뉴욕');
    expect((ja as Record<string, string>)['America/Los_Angeles']).toBe('ロサンゼルス');
    await loadZonePlaces('ja');
    expect(zonePlace('ja', 'America/Los_Angeles')).toBe('ロサンゼルス');
  });

  it('one form everywhere: the place with today’s offset', () => {
    const f = formats('ko');
    expect(f.zoneLabel('America/New_York', Date.UTC(2026, 0, 15))).toBe('뉴욕 (UTC−5)');
    expect(f.zoneLabel('Asia/Kolkata', Date.UTC(2026, 0, 15))).toBe('인도 (UTC+5:30)');
    expect(formats('ja').zoneLabel('Asia/Seoul')).toBe('韓国 (UTC+9)');
  });
});

describe('the time picker follows the account', () => {
  it('24 hours: 00–23 and the minute, nothing repeated beside them', () => {
    const onChange = vi.fn();
    const { container } = renderUi(<TimeFields value="07:05" f={formats('ko')} onChange={onChange} />);
    const hour = screen.getByRole('combobox', { name: '시' }) as HTMLSelectElement;
    expect(hour.options).toHaveLength(24);
    expect(hour.selectedOptions[0].textContent).toBe('07');
    expect(screen.queryByRole('combobox', { name: '오전/오후' })).toBeNull();
    expect(container.textContent).not.toContain('07:05');
    fireEvent.change(hour, { target: { value: '19' } });
    expect(onChange).toHaveBeenCalledWith('19:05');
  });

  it('12 hours in ko: 오전/오후 before 12, 1 … 11', () => {
    const onChange = vi.fn();
    const { container } = renderUi(<TimeFields value="19:05" f={formats('ko', 'H12')} onChange={onChange} />);
    const selects = Array.from(container.querySelectorAll('select'));
    expect(selects.map((s) => s.getAttribute('aria-label'))).toEqual(['오전/오후', '시', '분']);
    const period = selects[0];
    const hour = selects[1];
    expect(Array.from(period.options).map((o) => o.textContent)).toEqual(['오전', '오후']);
    expect(period.selectedOptions[0].textContent).toBe('오후');
    expect(Array.from(hour.options).map((o) => o.textContent)).toEqual(['12', '1', '2', '3', '4', '5', '6', '7', '8', '9', '10', '11']);
    expect(hour.selectedOptions[0].textContent).toBe('7');
    fireEvent.change(period, { target: { value: '0' } });
    expect(onChange).toHaveBeenLastCalledWith('07:05');
    fireEvent.change(hour, { target: { value: '0' } });
    expect(onChange).toHaveBeenLastCalledWith('12:05'); // 오후 12시: noon
  });

  it('12 hours in en: the period after the time', () => {
    const { container } = renderUi(<TimeFields value="00:30" f={formats('en', 'H12')} onChange={() => {}} />, { lang: 'en' });
    const selects = Array.from(container.querySelectorAll('select'));
    expect(selects.map((s) => s.getAttribute('aria-label'))).toEqual(['Hour', 'Minute', 'AM/PM']);
    expect(selects[0].selectedOptions[0].textContent).toBe('12');
    expect(selects[2].selectedOptions[0].textContent).toBe('AM');
  });
});
