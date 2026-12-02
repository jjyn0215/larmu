// @vitest-environment jsdom
import { describe, expect, it } from 'vitest';
import { closeLanguageMenus } from './common';

/* The public site's language menu (three languages or more, review 2026-12-02): Escape and a click elsewhere close it. */
describe('language menu', () => {
  it('closes on a click outside and on Escape (focus back on its summary), not on a click inside', () => {
    // The markup site-pages.mjs writes (site.test.ts holds that side).
    document.body.innerHTML = '<header><details class="site-lang site-langs"><summary aria-label="언어, 한국어"><span lang="ko">한국어</span></summary><ul>' +
      '<li><span lang="ko" aria-current="true">한국어</span></li><li><a href="/en/" lang="en" data-lang="en">English</a></li></ul></details></header><main><p id="out">x</p></main>';
    closeLanguageMenus();
    const menu = document.querySelector<HTMLDetailsElement>('details.site-langs')!;
    expect(menu.querySelector('summary')!.getAttribute('aria-label')).toBe('언어, 한국어');
    menu.open = true;
    menu.querySelector('li')!.dispatchEvent(new MouseEvent('click', { bubbles: true }));
    expect(menu.open).toBe(true);
    document.getElementById('out')!.dispatchEvent(new MouseEvent('click', { bubbles: true }));
    expect(menu.open).toBe(false);
    menu.open = true;
    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    expect(menu.open).toBe(false);
    expect(document.activeElement).toBe(menu.querySelector('summary'));
  });
});
