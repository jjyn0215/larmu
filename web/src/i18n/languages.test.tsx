// @vitest-environment jsdom
import { act, render, waitFor } from '@testing-library/react';
import { useEffect } from 'react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import resolveCases from '../../../ui-contract/i18n/resolve-cases.json';
import { platformTag, resourceQualifiers } from '../../../ui-contract/scripts/languages.mjs';
import { I18nProvider, useI18n } from './I18nProvider';
import { LANGS, LANGUAGE_IDS, LANGUAGES, language, pickLang, policyBase, regionTag, resolveLang, siteBase, type Lang } from './languages';
import { isLoaded, loadLang, setDictionaryForTest, setLoaderForTest, translate } from './strings';

/** docs/i18n-plan.md 2.1–2.4: one language list, one resolution table with the Android app, en key by key. */
const cases = resolveCases as unknown as {
  resolve: { available: Lang[]; cases: [string, Lang | null][] }[];
  pick: { available: Lang[]; cases: [string[], Lang][] }[];
  platform: [Lang, string, string][];
  qualifiers: { available: Lang[]; cases: [string, string, string][] }[];
};

describe('languages (ui-contract/i18n/languages.json)', () => {
  afterEach(() => { setDictionaryForTest('ja', null); setDictionaryForTest('fr', null); setDictionaryForTest('de', null); setLoaderForTest(null); vi.useRealTimers(); });

  it('the web knows every language of the list, offers the shipped ones: ko and en first', () => {
    expect(LANGUAGES.map((l) => l.id)).toEqual([...LANGUAGE_IDS]);
    expect(LANGS).toEqual(LANGUAGES.filter((l) => l.status === 'shipped').map((l) => l.id));
    expect(LANGS.slice(0, 2)).toEqual(['ko', 'en']);
  });

  it('resolves every case of resolve-cases.json as the app does', () => {
    for (const g of cases.resolve) for (const [tag, id] of g.cases) expect(resolveLang(tag, g.available), tag).toBe(id);
    for (const g of cases.pick) for (const [preferred, id] of g.cases) {
      if (g.available.join() === LANGS.join()) expect(pickLang(preferred), preferred.join()).toBe(id);
    }
    for (const [id, region, tag] of cases.platform) expect(platformTag(id, region)).toBe(tag);
    for (const g of cases.qualifiers) for (const [tag, lang, region] of g.cases) expect(resourceQualifiers(tag, g.available)).toEqual({ language: lang, region });
  });

  it('site paths: ko at the root, others under their ID; the policies are ko and en only', () => {
    expect(siteBase('ko')).toBe('');
    expect(siteBase('en')).toBe('/en');
    expect(siteBase('zh-Hant')).toBe('/zh-Hant');
    expect(policyBase('ko')).toBe('');
    expect(policyBase('en')).toBe('/en');
    expect(policyBase('ja')).toBe('/en');
    expect(regionTag('ko')).toBe('ko-KR');
    expect(regionTag('en')).toBe('en-US');
    expect(language('ja').month).toBe('long');
  });

  it('another language shows its translation and en for what it lacks, plurals by its own rule', () => {
    setDictionaryForTest('ja', { 'web.nav.schedules': 'スケジュール' });
    expect(translate('ja', 'web.nav.schedules')).toBe('スケジュール');
    expect(translate('ja', 'web.nav.groups')).toBe(translate('en', 'web.nav.groups'));
    expect(translate('ja', 'tg.kicker', { n: 1 })).toBe('1 groups'); // ja has no `one`: the base (other) text, en here
    setDictionaryForTest('fr', { 'tg.kicker': '{n} groupes', 'tg.kicker.one': '{n} groupe' });
    expect(translate('fr', 'tg.kicker', { n: 0 })).toBe('0 groupe'); // fr `one` is 0 and 1
    expect(translate('fr', 'tg.kicker', { n: 2 })).toBe('2 groupes');
  });

  it('the provider shows nothing until a language besides ko and en is loaded, then that language', async () => {
    expect(isLoaded('ko') && isLoaded('en')).toBe(true);
    expect(isLoaded('de')).toBe(false);
    function Probe() {
      const { t } = useI18n();
      return <p>{t('web.nav.schedules')}</p>;
    }
    const view = render(<I18nProvider lang="de"><Probe /></I18nProvider>);
    expect(view.container.textContent).toBe(''); // not English first
    await act(async () => { await loadLang('de'); });
    // Whatever this build has for de (a draft has no dictionary unless the dev server made one): its text, en where missing.
    await waitFor(() => expect(view.container.textContent).toBe(translate('de', 'web.nav.schedules')));
    expect(document.documentElement.lang).toBe('de');
    view.unmount();
  });

  it('a switch to a language not loaded yet keeps the shown one (no English flash, no remount) until it is here', async () => {
    let mounts = 0;
    let switchTo: (l: Lang) => void = () => {};
    function Probe() {
      const { t, lang, setLang } = useI18n();
      switchTo = setLang;
      useEffect(() => { mounts++; }, []);
      return <p data-lang={lang}>{t('web.nav.schedules')}</p>;
    }
    const view = render(<I18nProvider lang="ko"><Probe /></I18nProvider>);
    expect(view.container.textContent).toBe('일정');
    act(() => switchTo('es'));
    expect(view.container.textContent).toBe('일정'); // es is still on its way
    await act(async () => { await loadLang('es'); });
    await waitFor(() => expect(view.container.textContent).toBe(translate('es', 'web.nav.schedules')));
    expect(mounts).toBe(1);
    view.unmount();
    expect(document.documentElement.lang).toBe('es');
  });

  it('a chunk that fails to load shows English, not a blank page, and is tried again until it comes', async () => {
    vi.useFakeTimers();
    let calls = 0;
    setLoaderForTest(() => () => (++calls < 3 ? Promise.reject(new Error('offline')) : Promise.resolve({ default: { 'web.nav.schedules': 'Zeitpläne' } })));
    function Probe() {
      const { t } = useI18n();
      return <p>{t('web.nav.schedules')}</p>;
    }
    const view = render(<I18nProvider lang="de"><Probe /></I18nProvider>);
    await act(async () => { await Promise.resolve(); });
    expect(view.container.textContent).toBe('Schedules'); // English while it fails
    await act(async () => { await vi.advanceTimersByTimeAsync(1000); }); // second try fails too
    expect(calls).toBe(2);
    await act(async () => { await vi.advanceTimersByTimeAsync(2000); }); // third comes
    expect(calls).toBe(3);
    expect(view.container.textContent).toBe('Zeitpläne');
    view.unmount();
  });
});
