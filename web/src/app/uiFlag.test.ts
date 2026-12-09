// @vitest-environment jsdom
import { describe, expect, it } from 'vitest';
import { NAV_STORAGE_KEY } from '../layout/navLayout';
import '../test/dom'; // jsdom's localStorage (Node's own hides it), cleared after each test
import { decideUiV4, safeStorage, UI_STORAGE_KEY, uiParam } from './uiFlag';

describe('web v4 flag (docs/web-v4-plan.md 3.1)', () => {
  it('reads ?ui=v4 and ?ui=v3 only', () => {
    expect(uiParam('?ui=v4')).toBe(true);
    expect(uiParam('?mock=1&ui=v3')).toBe(false);
    expect(uiParam('?ui=v5')).toBeNull();
    expect(uiParam('')).toBeNull();
  });

  it('keeps its choice in the web UI setting beside the nav fold, without touching it', () => {
    expect(UI_STORAGE_KEY).toBe(NAV_STORAGE_KEY);
    localStorage.setItem(UI_STORAGE_KEY, JSON.stringify({ nav: 'rail' }));
    expect(decideUiV4('?ui=v4', localStorage, false)).toBe(true);
    expect(JSON.parse(localStorage.getItem(UI_STORAGE_KEY)!)).toEqual({ nav: 'rail', v4: true });
    expect(decideUiV4('', localStorage, false)).toBe(true); // the next visit, no address choice
    expect(decideUiV4('?ui=v3', localStorage, true)).toBe(false); // off even where the build turns it on (V8 way back)
    expect(JSON.parse(localStorage.getItem(UI_STORAGE_KEY)!)).toEqual({ nav: 'rail', v4: false });
    expect(decideUiV4('', localStorage, true)).toBe(false);
  });

  it('without a choice the build decides; a broken setting is no choice and is not rewritten', () => {
    expect(decideUiV4('', localStorage, false)).toBe(false);
    expect(decideUiV4('', localStorage, true)).toBe(true);
    expect(localStorage.getItem(UI_STORAGE_KEY)).toBeNull();
    localStorage.setItem(UI_STORAGE_KEY, '[1');
    expect(decideUiV4('', localStorage, true)).toBe(true);
    expect(localStorage.getItem(UI_STORAGE_KEY)).toBe('[1');
    localStorage.setItem(UI_STORAGE_KEY, JSON.stringify({ v4: 'yes' }));
    expect(decideUiV4('', localStorage, false)).toBe(false);
  });

  it('storage refused or missing: the address still decides this page', () => {
    const refusing = { getItem: () => { throw new Error('denied'); }, setItem: () => { throw new Error('denied'); } } as unknown as Storage;
    expect(decideUiV4('?ui=v4', refusing, false)).toBe(true);
    expect(decideUiV4('', refusing, false)).toBe(false);
    expect(decideUiV4('?ui=v4', undefined, false)).toBe(true);
    expect(safeStorage()).toBe(localStorage);
  });
});

describe('uiV4() (app/config.ts)', () => {
  it('asks once for the page: a later change of the address or the setting does not switch shells', async () => {
    const { uiV4 } = await import('./config');
    const first = uiV4();
    expect(first).toBe(false); // jsdom has no ?ui= and this build no VITE_WEB_V4
    localStorage.setItem(UI_STORAGE_KEY, JSON.stringify({ v4: true }));
    expect(uiV4()).toBe(first);
  });
});
