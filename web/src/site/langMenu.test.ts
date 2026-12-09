// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { startLanguagePickers } from './b2ui';

/** What site-pages.mjs langSwitch writes for the Korean landing of ko, en and ja (site.test.ts holds that side). */
const CHECK = '<svg class="ic ok-ic" viewBox="0 0 24 24" width="16" height="16" aria-hidden="true" focusable="false"><path d="M5 12.5l4.5 4.5L19 7.5"/></svg>';
const option = (i: number, id: string, href: string, name: string) =>
  `<li class="opt" role="option" id="lang-o${i}" lang="${id}" aria-selected="${i === 0}" data-href="${href}" data-lang="${id}"><span>${name}</span>${CHECK}</li>`;
const PICKER = '<div class="lp-lang site-langs" data-lang-picker><button type="button" class="pick" aria-haspopup="listbox" aria-expanded="false" ' +
  'aria-controls="lang-lb" aria-label="언어, 한국어" data-title="언어" data-close="닫기"><span class="pv" lang="ko">한국어</span></button>' +
  '<ul class="listbox" id="lang-lb" role="listbox" tabindex="-1" aria-label="언어" hidden>' + option(0, 'ko', '/', '한국어') + option(1, 'en', '/en/', 'English') +
  option(2, 'ja', '/ja/', '日本語') + '</ul></div>';

/*
 * The public site's language picker (three languages or more; B2's select, design/landing-v4): a button that opens a listbox —
 * a popover from 600 px up, a bottom sheet under that — with B2's keys; choosing goes to that language's page and remembers it.
 */
describe('language picker', () => {
  let stop = () => {};
  const go = vi.fn();
  const width = (w: number) => Object.defineProperty(window, 'innerWidth', { configurable: true, value: w });
  const key = (el: Element, k: string) => el.dispatchEvent(new KeyboardEvent('keydown', { key: k, bubbles: true, cancelable: true }));
  const saved = new Map<string, string>();
  const storage = { getItem: (k: string) => saved.get(k) ?? null, setItem: (k: string, v: string) => void saved.set(k, v), clear: () => saved.clear() };
  Object.defineProperty(window, 'localStorage', { configurable: true, value: storage });
  beforeEach(() => {
    document.body.innerHTML = `<header>${PICKER}</header><main><p id="out">x</p></main>`;
    saved.clear();
    go.mockReset();
    width(1280);
    stop = startLanguagePickers(document, { go });
  });
  afterEach(() => { stop(); document.getElementById('pop-root')?.remove(); });
  const trigger = () => document.querySelector<HTMLButtonElement>('button.pick')!;
  const list = () => document.getElementById('lang-lb')!;

  it('the button names the switch and the language; the list is closed until asked', () => {
    expect(trigger().getAttribute('aria-label')).toBe('언어, 한국어');
    expect(trigger().getAttribute('aria-haspopup')).toBe('listbox');
    expect(trigger().getAttribute('aria-expanded')).toBe('false');
    expect(list().hidden).toBe(true);
    expect([...list().querySelectorAll('[role="option"]')].map((o) => [o.textContent, o.getAttribute('aria-selected')])).toEqual([['한국어', 'true'], ['English', 'false'], ['日本語', 'false']]);
  });

  it('wide: opens as a popover on the listbox, the current language active; ↓ and Enter go to English and remember it', () => {
    trigger().click();
    expect(trigger().getAttribute('aria-expanded')).toBe('true');
    expect(list().closest('#pop-root .pop')).not.toBeNull();
    expect(document.activeElement).toBe(list());
    expect(list().getAttribute('aria-activedescendant')).toBe('lang-o0');
    key(list(), 'ArrowDown');
    expect(list().getAttribute('aria-activedescendant')).toBe('lang-o1');
    key(list(), 'Enter');
    expect(go).toHaveBeenCalledWith('/en/');
    expect(saved.get('larmu.lang')).toBe('en');
    expect(trigger().getAttribute('aria-expanded')).toBe('false');
  });

  it('Escape closes it with focus back on the button; End, Home and a letter move; the current language only closes', () => {
    key(trigger(), 'ArrowDown');
    expect(trigger().getAttribute('aria-expanded')).toBe('true');
    key(list(), 'End');
    expect(list().getAttribute('aria-activedescendant')).toBe('lang-o2');
    key(list(), 'Home');
    expect(list().getAttribute('aria-activedescendant')).toBe('lang-o0');
    key(list(), 'e');
    expect(list().getAttribute('aria-activedescendant')).toBe('lang-o1');
    key(list(), 'Escape');
    expect(trigger().getAttribute('aria-expanded')).toBe('false');
    expect(document.activeElement).toBe(trigger());
    expect(list().hidden).toBe(true);
    expect(list().closest('[data-lang-picker]')).not.toBeNull(); // back in its place
    trigger().click();
    list().querySelector<HTMLElement>('#lang-o0')!.click();
    expect(go).not.toHaveBeenCalled();
    expect(trigger().getAttribute('aria-expanded')).toBe('false');
  });

  it('a click outside closes it; a click on a language chooses it', () => {
    trigger().click();
    document.getElementById('out')!.click();
    expect(trigger().getAttribute('aria-expanded')).toBe('false');
    trigger().click();
    list().querySelector<HTMLElement>('#lang-o2')!.click();
    expect(go).toHaveBeenCalledWith('/ja/');
    expect(saved.get('larmu.lang')).toBe('ja');
  });

  it('under 600 px: a modal bottom sheet — its title and close button, the page behind inert, Tab kept inside it', () => {
    width(390);
    trigger().click();
    const sheet = document.querySelector('#pop-root .bsheet')!;
    expect(sheet.getAttribute('role')).toBe('dialog');
    expect(sheet.getAttribute('aria-modal')).toBe('true');
    expect(document.getElementById(sheet.getAttribute('aria-labelledby')!)!.textContent).toBe('언어');
    expect(sheet.querySelector('.bs-b')!.contains(list())).toBe(true);
    const close = sheet.querySelector<HTMLButtonElement>('.bs-h button')!;
    expect(close.getAttribute('aria-label')).toBe('닫기');
    // Everything behind it is out of reach; the sheet's own root is not.
    expect(document.querySelector('header')!.hasAttribute('inert')).toBe(true);
    expect(document.querySelector('main')!.hasAttribute('inert')).toBe(true);
    expect(document.querySelector('main')!.getAttribute('aria-hidden')).toBe('true');
    expect(document.getElementById('pop-root')!.hasAttribute('inert')).toBe(false);
    // Tab and Shift+Tab go between the list and the close button; the sheet stays open.
    key(list(), 'Tab');
    expect(document.activeElement).toBe(close);
    expect(trigger().getAttribute('aria-expanded')).toBe('true');
    close.dispatchEvent(new KeyboardEvent('keydown', { key: 'Tab', shiftKey: true, bubbles: true, cancelable: true }));
    expect(document.activeElement).toBe(list());
    key(list(), 'Tab');
    key(close, 'Escape');
    expect(trigger().getAttribute('aria-expanded')).toBe('false');
    expect(document.activeElement).toBe(trigger());
    expect(document.querySelector('main')!.hasAttribute('inert')).toBe(false);
    expect(document.querySelector('main')!.hasAttribute('aria-hidden')).toBe(false);
    expect(document.querySelector('header')!.hasAttribute('inert')).toBe(false);
    trigger().click();
    document.querySelector<HTMLButtonElement>('#pop-root .bs-h button')!.click();
    expect(trigger().getAttribute('aria-expanded')).toBe('false');
    expect(document.activeElement).toBe(trigger());
    expect(document.getElementById('pop-root')!.innerHTML).toBe('');
  });

  it('a new width closes the sheet with focus back on the language button and the page given back; a new height alone does not', () => {
    width(390);
    trigger().click();
    Object.defineProperty(window, 'innerHeight', { configurable: true, value: 500 });
    window.dispatchEvent(new Event('resize'));
    expect(trigger().getAttribute('aria-expanded')).toBe('true');
    width(800);
    window.dispatchEvent(new Event('resize'));
    expect(trigger().getAttribute('aria-expanded')).toBe('false');
    expect(document.activeElement).toBe(trigger());
    expect(document.querySelector('main')!.hasAttribute('inert')).toBe(false);
  });

  it('a page part already inert stays inert after the sheet closes', () => {
    width(390);
    document.querySelector('main')!.setAttribute('inert', '');
    trigger().click();
    key(list(), 'Escape');
    expect(document.querySelector('main')!.hasAttribute('inert')).toBe(true);
    expect(document.querySelector('header')!.hasAttribute('inert')).toBe(false);
  });

  it('wide: Tab closes the popover (B2) — the page is never inert for it', () => {
    trigger().click();
    expect(document.querySelector('main')!.hasAttribute('inert')).toBe(false);
    key(list(), 'Tab');
    expect(trigger().getAttribute('aria-expanded')).toBe('false');
    expect(document.activeElement).toBe(trigger());
  });
});
