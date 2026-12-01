// @vitest-environment jsdom
import { act, fireEvent, screen, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { backend, renderApp } from '../test/backend';
import '../test/dom';
import { applyScheme, readScheme } from './scheme';

/*
 * Light or dark (user decision 2026-12-01): the system's by default; the account page pins it for this browser
 * (localStorage `larmu.scheme`, never the server) through `data-scheme` on <html>.
 */
describe('theme choice', () => {
  it('the account page: 시스템 by default; 어둡게 and 밝게 pin it in this browser, 시스템 lets the system decide again', async () => {
    window.history.replaceState(null, '', '/account');
    const b = backend();
    renderApp({ fetcher: b.fetcher });
    const group = await screen.findByRole('radiogroup', { name: '화면 테마' });
    expect(within(group).getByRole('radio', { name: '시스템' }).getAttribute('aria-checked')).toBe('true');
    expect(document.documentElement.hasAttribute('data-scheme')).toBe(false);

    act(() => { fireEvent.click(within(group).getByRole('radio', { name: '어둡게' })); });
    expect(document.documentElement.getAttribute('data-scheme')).toBe('dark');
    expect(localStorage.getItem('larmu.scheme')).toBe('dark');
    act(() => { fireEvent.click(within(group).getByRole('radio', { name: '밝게' })); });
    expect(document.documentElement.getAttribute('data-scheme')).toBe('light');
    act(() => { fireEvent.click(within(group).getByRole('radio', { name: '시스템' })); });
    expect(document.documentElement.hasAttribute('data-scheme')).toBe(false);
    expect(localStorage.getItem('larmu.scheme')).toBeNull();
    expect(b.seen.some((r) => r.method !== 'GET' && /profile|settings|preferences/.test(r.path))).toBe(false); // nothing to the server
  });

  it('another tab’s choice follows here (the storage event); a stored value that is not a scheme is the system’s', async () => {
    window.history.replaceState(null, '', '/account');
    renderApp({ fetcher: backend().fetcher });
    const group = await screen.findByRole('radiogroup', { name: '화면 테마' });
    localStorage.setItem('larmu.scheme', 'dark');
    act(() => { window.dispatchEvent(new StorageEvent('storage', { key: 'larmu.scheme' })); });
    expect(within(group).getByRole('radio', { name: '어둡게' }).getAttribute('aria-checked')).toBe('true');
    expect(document.documentElement.getAttribute('data-scheme')).toBe('dark');
    localStorage.setItem('larmu.scheme', 'sepia');
    expect(readScheme()).toBe('system');
    applyScheme('system');
    expect(document.documentElement.hasAttribute('data-scheme')).toBe(false);
  });
});
