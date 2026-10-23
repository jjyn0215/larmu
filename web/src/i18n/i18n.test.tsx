// @vitest-environment jsdom
import { act, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { renderUi } from '../test/dom';
import { I18nProvider, initialLang, useI18n } from './I18nProvider';
import { format, hasKey, pickLang, translate, type StringKey } from './strings';

describe('i18n loader (ui-contract/i18n/strings.json)', () => {
  it('picks .ko or .en of the same key', () => {
    expect(translate('ko', 'web.nav.schedules')).toBe('일정');
    expect(translate('en', 'web.nav.schedules')).toBe('Schedules');
    expect(translate('en', 'appName')).toBe('Larmu');
    expect(hasKey('web.bannerB')).toBe(true);
    expect(hasKey('no.such.key')).toBe(false);
  });

  it('fills {name} placeholders, all occurrences, in either order', () => {
    expect(translate('ko', 'role.title', { name: '민아' })).toBe('민아님의 역할');
    expect(translate('en', 'mem.changeRole', { name: 'Mina', role: 'Admin' })).toBe('Mina’s role: Admin — change');
    expect(format('{a}-{b}-{a}', { a: 1, b: 'x' })).toBe('1-x-1');
  });

  it('inserts values literally and leaves a missing argument visible', () => {
    expect(format('{name}', { name: '$& $1 {x}' })).toBe('$& $1 {x}');
    expect(translate('en', 'role.title')).toBe('{name}’s role');
    expect(translate('en', 'role.title', { other: 'x' })).toBe('{name}’s role');
  });

  it('a key missing from the contract shows the key itself and warns once (development)', () => {
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => {});
    const key = 'role.superuser' as StringKey;
    expect(translate('ko', key)).toBe('role.superuser');
    expect(translate('en', key, { name: 'x' })).toBe('role.superuser');
    expect(warn).toHaveBeenCalledTimes(1);
    expect(warn.mock.calls[0][0]).toContain('role.superuser');
    warn.mockRestore();
  });

  it('plural keys: `.one` by the language’s rule when {n} is a number (README rule 8)', () => {
    expect(translate('en', 'grp.hidden', { n: 1 })).toBe('1 member doesn’t share their status');
    expect(translate('en', 'grp.hidden', { n: 2 })).toBe('2 members don’t share their status');
    expect(translate('ko', 'grp.hidden', { n: 1 })).toBe('1명은 현황을 공개하지 않아요');
    expect(translate('en', 'grp.hidden', { n: '1' })).toBe('1 members don’t share their status');
  });

  it('chooses the first supported browser language by primary subtag, English otherwise', () => {
    expect(pickLang(['ko-KR', 'en-US'])).toBe('ko');
    expect(pickLang(['en-GB', 'ko'])).toBe('en');
    expect(pickLang(['fr-FR', 'ko'])).toBe('ko');
    expect(pickLang(['fr-FR'])).toBe('en');
    expect(pickLang(undefined)).toBe('en');
  });

  it('a saved choice wins over the browser list', () => {
    localStorage.setItem('larmu.lang', 'ko');
    expect(initialLang()).toBe('ko');
    localStorage.setItem('larmu.lang', 'xx');
    expect(initialLang()).toBe(pickLang(navigator.languages));
  });

  it('provider sets <html lang>, translates, and switching language saves it', () => {
    function Probe() {
      const { t, lang, setLang } = useI18n();
      return <button type="button" onClick={() => setLang(lang === 'ko' ? 'en' : 'ko')}>{t('web.nav.groups')}</button>;
    }
    render(<I18nProvider lang="ko"><Probe /></I18nProvider>);
    expect(document.documentElement.lang).toBe('ko');
    const button = screen.getByRole('button', { name: '그룹' });
    act(() => button.click());
    expect(screen.getByRole('button', { name: 'Groups' })).toBeTruthy();
    expect(document.documentElement.lang).toBe('en');
    expect(localStorage.getItem('larmu.lang')).toBe('en');
  });

  it('renderUi helper wraps components in both providers', () => {
    function Probe() {
      return <p>{useI18n().t('web.menu')}</p>;
    }
    renderUi(<Probe />, { lang: 'en' });
    expect(screen.getByText('Admin menu')).toBeTruthy();
  });
});
