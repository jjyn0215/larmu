// @vitest-environment jsdom
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { tabbables } from '../a11y/focus';
import { backend, leftTo, pressSignOut, renderApp } from '../test/backend';
import { changeMedia, media } from '../test/dom';
import { NAV_DRAWER, NAV_STORAGE_KEY, NAV_WIDE, resetNavChoiceForTests } from './navLayout';

afterEach(() => resetNavChoiceForTests());

/*
 * Web v2 step 1 (design/web-v2 관리 레이아웃): a side nav that folds to icons (224 ↔ 72px) and remembers the choice, icons by
 * default from 1024 to 1199px, and from 1023px down a menu button in a top bar that opens a modal drawer.
 */
async function renderShell(path = '/schedules', lang: 'ko' | 'en' = 'ko') {
  window.history.replaceState(null, '', path);
  const { fetcher } = backend();
  const view = renderApp({ fetcher, lang, shell: { ringEnabled: false, notificationPermission: 'default' } });
  await screen.findByRole('heading', { level: 1 });
  return view;
}

const sideNav = () => screen.getByRole('navigation', { name: '관리 메뉴' });
const linkNames = (nav: HTMLElement) => within(nav).getAllByRole('link').map((a) => a.getAttribute('aria-label') ?? a.textContent);

describe('side nav: wide, folded to icons, remembered', () => {
  it('from 1200px it starts wide; the toggle folds it to icons and keeps names, the current page and the tab order', async () => {
    media.set(NAV_WIDE, true);
    await renderShell();
    const nav = sideNav();
    const fold = within(nav).getByRole('button', { name: '사이드바 접기' });
    expect(fold.getAttribute('aria-expanded')).toBe('true');
    expect(fold.getAttribute('aria-controls')).toBe(nav.id);
    expect(nav.dataset.mode).toBe('wide');
    const order = tabbables(nav).length;

    fold.focus(); // as from the keyboard: focus goes to the button that unfolds it (the brand, folded)
    fireEvent.click(fold);
    expect(nav.dataset.mode).toBe('rail');
    const unfold = within(nav).getByRole('button', { name: '사이드바 펼치기' });
    expect(unfold.getAttribute('aria-expanded')).toBe('false');
    expect(document.activeElement).toBe(unfold);
    expect(linkNames(nav)).toEqual(['일정', '그룹', '기기', '계정']);
    expect(within(nav).getByRole('link', { name: '일정' }).getAttribute('aria-current')).toBe('page');
    expect(tabbables(nav).length).toBe(order);
    expect(within(nav).getByRole('button', { name: '지민 계정 메뉴' })).toBeTruthy();
    expect(within(nav).getByRole('button', { name: '도움말' })).toBeTruthy();
    expect(JSON.parse(localStorage.getItem(NAV_STORAGE_KEY)!)).toEqual({ nav: 'rail' });
  });

  it('a reload keeps the choice', async () => {
    media.set(NAV_WIDE, true);
    localStorage.setItem(NAV_STORAGE_KEY, JSON.stringify({ nav: 'rail' }));
    await renderShell();
    expect(sideNav().dataset.mode).toBe('rail');
  });

  it('from 1024 to 1199px it starts as icons and opens on demand; an earlier choice wins', async () => {
    const view = await renderShell();
    expect(sideNav().dataset.mode).toBe('rail');
    fireEvent.click(within(sideNav()).getByRole('button', { name: '사이드바 펼치기' }));
    expect(sideNav().dataset.mode).toBe('wide');
    view.unmount();
    await renderShell();
    expect(sideNav().dataset.mode).toBe('wide');
  });

  it('a browser that refuses to store keeps the choice for this visit', async () => {
    media.set(NAV_WIDE, true);
    const set = vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => { throw new Error('quota'); });
    try {
      await renderShell();
      fireEvent.click(within(sideNav()).getByRole('button', { name: '사이드바 접기' }));
      expect(sideNav().dataset.mode).toBe('rail');
      fireEvent.click(within(sideNav()).getByRole('link', { name: '그룹' }));
      await screen.findByRole('heading', { level: 1, name: '그룹' });
      expect(sideNav().dataset.mode).toBe('rail');
    } finally {
      set.mockRestore();
    }
  });

  it('English names', async () => {
    media.set(NAV_WIDE, true);
    await renderShell('/schedules', 'en');
    const nav = screen.getByRole('navigation', { name: 'Admin menu' });
    fireEvent.click(within(nav).getByRole('button', { name: 'Collapse sidebar' }));
    expect(within(nav).getByRole('button', { name: 'Expand sidebar' })).toBeTruthy();
  });
});

describe('up to 1023px: a top bar and a modal drawer', () => {
  it('the menu button opens the drawer; Esc closes it and focus goes back to the button', async () => {
    media.set(NAV_DRAWER, true);
    await renderShell();
    expect(screen.queryByRole('navigation')).toBeNull();
    const menu = screen.getByRole('button', { name: '메뉴 열기' });
    expect(menu.getAttribute('aria-expanded')).toBe('false');
    menu.focus();
    fireEvent.click(menu);
    const drawer = screen.getByRole('dialog', { name: '관리 메뉴' });
    expect(menu.getAttribute('aria-expanded')).toBe('true');
    expect(menu.getAttribute('aria-controls')).toBe(drawer.id);
    const nav = within(drawer).getByRole('navigation', { name: '관리 메뉴' });
    expect(linkNames(nav)).toEqual(['일정', '그룹', '기기', '계정']);
    expect(document.activeElement).toBe(within(nav).getByRole('link', { name: '일정' }));
    expect(screen.getByRole('main').closest('[inert]')).not.toBeNull();

    fireEvent.keyDown(document, { key: 'Escape' });
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(document.activeElement).toBe(menu);
    expect(screen.getByRole('main').closest('[inert]')).toBeNull();
  });

  it('the close button and the scrim close it too', async () => {
    media.set(NAV_DRAWER, true);
    await renderShell();
    const menu = screen.getByRole('button', { name: '메뉴 열기' });
    fireEvent.click(menu);
    fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: '메뉴 닫기' }));
    expect(screen.queryByRole('dialog')).toBeNull();
    fireEvent.click(menu);
    fireEvent.click(document.querySelector('.drawer-scrim')!);
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(document.activeElement).toBe(menu);
  });

  it('a link goes there: the drawer closes and the new page heading takes focus', async () => {
    media.set(NAV_DRAWER, true);
    await renderShell();
    fireEvent.click(screen.getByRole('button', { name: '메뉴 열기' }));
    fireEvent.click(within(screen.getByRole('dialog')).getByRole('link', { name: '기기' }));
    expect(window.location.pathname).toBe('/devices');
    expect(screen.queryByRole('dialog')).toBeNull();
    const heading = await screen.findByRole('heading', { level: 1, name: '기기' });
    await waitFor(() => expect(document.activeElement).toBe(heading));
  });

  it('widening the window closes the drawer and focus goes to the current link of the side nav', async () => {
    media.set(NAV_DRAWER, true);
    await renderShell('/groups');
    fireEvent.click(screen.getByRole('button', { name: '메뉴 열기' }));
    act(() => { changeMedia(NAV_DRAWER, false); changeMedia(NAV_WIDE, true); });
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(screen.queryByRole('button', { name: '메뉴 열기' })).toBeNull();
    expect(document.activeElement).toBe(within(sideNav()).getByRole('link', { name: '그룹' }));
  });

  it('whether the drawer is open is not remembered', async () => {
    media.set(NAV_DRAWER, true);
    const view = await renderShell();
    fireEvent.click(screen.getByRole('button', { name: '메뉴 열기' }));
    expect(localStorage.getItem(NAV_STORAGE_KEY)).toBeNull();
    view.unmount();
    await renderShell();
    expect(screen.queryByRole('dialog')).toBeNull();
  });
});

// ---------------- Gemini review 1 (2026-11-30) ----------------

describe('review 1: the drawer keeps focus and state right', () => {
  it('the current page link: the drawer closes and the page heading takes focus (not the body)', async () => {
    media.set(NAV_DRAWER, true);
    await renderShell('/schedules');
    fireEvent.click(screen.getByRole('button', { name: '메뉴 열기' }));
    fireEvent.click(within(screen.getByRole('dialog')).getByRole('link', { name: '일정' }));
    expect(screen.queryByRole('dialog')).toBeNull();
    await waitFor(() => expect(document.activeElement).toBe(screen.getByRole('heading', { level: 1, name: '일정' })));
  });

  it('a click with a modifier key or another button opens elsewhere: the drawer stays as it is', async () => {
    media.set(NAV_DRAWER, true);
    await renderShell('/schedules');
    fireEvent.click(screen.getByRole('button', { name: '메뉴 열기' }));
    const link = () => within(screen.getByRole('dialog')).getByRole('link', { name: '기기' });
    for (const init of [{ ctrlKey: true }, { metaKey: true }, { shiftKey: true }, { altKey: true }, { button: 1 }]) {
      fireEvent.click(link(), init);
      expect(screen.getByRole('dialog')).toBeTruthy();
      expect(window.location.pathname).toBe('/schedules');
    }
  });

  it('signed out with the drawer open: the drawer goes with the signed-in frame, and the landing is next (never the sign-in page)', async () => {
    media.set(NAV_DRAWER, true);
    await renderShell('/schedules');
    fireEvent.click(screen.getByRole('button', { name: '메뉴 열기' }));
    await pressSignOut(screen.getByRole("dialog"));
    await waitFor(() => expect(leftTo).toEqual(['/']));
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(screen.queryByRole('button', { name: 'Google로 계속하기' })).toBeNull();
  });

  it('Back while the drawer is open: it closes and the new page heading takes focus', async () => {
    media.set(NAV_DRAWER, true);
    await renderShell('/schedules');
    fireEvent.click(screen.getByRole('button', { name: '메뉴 열기' }));
    act(() => {
      window.history.replaceState(null, '', '/groups');
      window.dispatchEvent(new PopStateEvent('popstate'));
    });
    expect(screen.queryByRole('dialog')).toBeNull();
    const heading = await screen.findByRole('heading', { level: 1, name: '그룹' });
    await waitFor(() => expect(document.activeElement).toBe(heading));
  });

  it('a page without a nav entry (the invite page): focus still goes into the drawer, and to the side nav when widened', async () => {
    media.set(NAV_DRAWER, true);
    window.location.hash = '';
    await renderShell('/invite');
    fireEvent.click(screen.getByRole('button', { name: '메뉴 열기' }));
    const drawer = screen.getByRole('dialog');
    expect(drawer.contains(document.activeElement)).toBe(true);
    act(() => { changeMedia(NAV_DRAWER, false); });
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(sideNav().contains(document.activeElement)).toBe(true);
  });

  it('opened by a click that gave the button no focus while the heading had it: closing goes back to the menu button', async () => {
    media.set(NAV_DRAWER, true);
    await renderShell('/schedules');
    const heading = screen.getByRole('heading', { level: 1 });
    heading.focus();
    const menu = screen.getByRole('button', { name: '메뉴 열기' });
    fireEvent.click(menu); // Safari: a click does not focus the button
    fireEvent.keyDown(document, { key: 'Escape' });
    expect(document.activeElement).toBe(menu);
  });
});

describe('review 1: the web UI setting', () => {
  it('a broken or non-object value is replaced, not a reason to stop saving', async () => {
    media.set(NAV_WIDE, true);
    for (const broken of ['{nav', '["rail"]', '7']) {
      localStorage.setItem(NAV_STORAGE_KEY, broken);
      const view = await renderShell();
      expect(sideNav().dataset.mode).toBe('wide');
      fireEvent.click(within(sideNav()).getByRole('button', { name: '사이드바 접기' }));
      expect(JSON.parse(localStorage.getItem(NAV_STORAGE_KEY)!)).toEqual({ nav: 'rail' });
      view.unmount();
      localStorage.clear();
    }
  });

  it('a browser that refuses even to read it: the default, and the choice kept for the visit', async () => {
    media.set(NAV_WIDE, true);
    const get = vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => { throw new Error('denied'); });
    const set = vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => { throw new Error('denied'); });
    try {
      await renderShell();
      expect(sideNav().dataset.mode).toBe('wide');
      fireEvent.click(within(sideNav()).getByRole('button', { name: '사이드바 접기' }));
      expect(sideNav().dataset.mode).toBe('rail');
    } finally {
      get.mockRestore(); set.mockRestore();
    }
  });

  it('a choice made in another tab applies here', async () => {
    media.set(NAV_WIDE, true);
    await renderShell();
    act(() => {
      localStorage.setItem(NAV_STORAGE_KEY, JSON.stringify({ nav: 'rail' }));
      window.dispatchEvent(new StorageEvent('storage', { key: NAV_STORAGE_KEY }));
    });
    expect(sideNav().dataset.mode).toBe('rail');
  });
});

describe('review 1: names shown beside the folded icons', () => {
  it('Esc hides them until focus moves; the unfold button, the help and the account menu have one too', async () => {
    media.set(NAV_WIDE, true);
    localStorage.setItem(NAV_STORAGE_KEY, JSON.stringify({ nav: 'rail' }));
    await renderShell();
    const nav = sideNav();
    within(nav).getByRole('link', { name: '그룹' }).focus();
    fireEvent.keyDown(within(nav).getByRole('link', { name: '그룹' }), { key: 'Escape' });
    expect(nav.dataset.tips).toBe('hidden');
    fireEvent.keyDown(within(nav).getByRole('link', { name: '그룹' }), { key: 'Tab' });
    act(() => within(nav).getByRole('link', { name: '기기' }).focus());
    expect(nav.dataset.tips).toBeUndefined();
    const tipOf = (name: string) => {
      const tip = within(nav).getByRole('button', { name }).parentElement!.querySelector<HTMLElement>('.nav-tip');
      return tip?.dataset.tip ?? tip?.textContent;
    };
    expect(tipOf('사이드바 펼치기')).toBe('사이드바 펼치기');
    expect(tipOf('도움말')).toBe('도움말');
    expect(tipOf('지민 계정 메뉴')).toBe('지민');
  });

  it('WCAG 1.4.13: Esc with focus outside the nav hides them; onto the name keeps it hidden, another item brings it back', async () => {
    media.set(NAV_WIDE, true);
    localStorage.setItem(NAV_STORAGE_KEY, JSON.stringify({ nav: 'rail' }));
    await renderShell();
    const nav = sideNav();
    const groups = within(nav).getByRole('link', { name: '그룹' });
    fireEvent.pointerOver(groups); // hovered, focus in the page
    const h1 = screen.getByRole('heading', { level: 1 });
    act(() => h1.focus());
    expect(nav.contains(document.activeElement)).toBe(false);
    fireEvent.keyDown(document.activeElement!, { key: 'Escape' });
    expect(nav.dataset.tips).toBe('hidden');
    fireEvent.pointerOver(groups.parentElement!.querySelector('.nav-tip')!); // onto the name: the same item
    expect(nav.dataset.tips).toBe('hidden');
    fireEvent.pointerOver(within(nav).getByRole('link', { name: '기기' }));
    expect(nav.dataset.tips).toBeUndefined();
    // Stopped by another handler (a menu closing on Esc) on the way: still hidden, the listener is in the capture phase.
    const stop = (e: KeyboardEvent) => e.stopPropagation();
    h1.addEventListener('keydown', stop);
    fireEvent.keyDown(h1, { key: 'Escape' });
    h1.removeEventListener('keydown', stop);
    expect(nav.dataset.tips).toBe('hidden');
    // Out of the nav and back onto the same item: shown again.
    fireEvent.pointerLeave(nav);
    fireEvent.pointerOver(within(nav).getByRole('link', { name: '기기' }));
    expect(nav.dataset.tips).toBeUndefined();
  });

  it('review: wide, the fold button has its name too, and Esc anywhere in the page hides it', async () => {
    media.set(NAV_WIDE, true);
    await renderShell();
    const nav = sideNav();
    expect(nav.dataset.mode).toBe('wide');
    const tip = within(nav).getByRole('button', { name: '사이드바 접기' }).parentElement!.querySelector<HTMLElement>('.nav-tip');
    expect(tip?.textContent).toBe('사이드바 접기');
    expect(tip?.classList.contains('tip-fold')).toBe(true);
    // The wide nav scrolls (review of 527a337): the name is fixed to the window where the button is, placed on mount.
    expect(tip?.style.getPropertyValue('--tip-x')).toMatch(/px$/);
    expect(tip?.style.getPropertyValue('--tip-y')).toMatch(/px$/);
    const h1 = screen.getByRole('heading', { level: 1 });
    act(() => h1.focus());
    fireEvent.keyDown(h1, { key: 'Escape' });
    expect(nav.dataset.tips).toBe('hidden');
    fireEvent.pointerOver(within(nav).getByRole('button', { name: '사이드바 접기' }));
    expect(nav.dataset.tips).toBeUndefined();
  });

  it('sign-out is one step further, in the account menu: Esc closes it back to its button (web polish 2026-12-03)', async () => {
    media.set(NAV_WIDE, true);
    await renderShell();
    const nav = sideNav();
    expect(within(nav).queryByRole('button', { name: '로그아웃' })).toBeNull();
    const me = within(nav).getByRole('button', { name: '지민 계정 메뉴' });
    expect(me.getAttribute('aria-haspopup')).toBe('menu');
    me.focus();
    fireEvent.keyDown(me, { key: 'ArrowDown' });
    const item = await within(nav).findByRole('menuitem', { name: '로그아웃' });
    await waitFor(() => expect(document.activeElement).toBe(item));
    expect(me.getAttribute('aria-expanded')).toBe('true');
    fireEvent.keyDown(item, { key: 'Escape' });
    expect(within(nav).queryByRole('menu')).toBeNull();
    expect(document.activeElement).toBe(me);
  });

  it('WCAG 1.4.13: Esc that closes the account menu or the help gives focus back without showing the name again; Tab or the pointer does', async () => {
    media.set(NAV_WIDE, true);
    localStorage.setItem(NAV_STORAGE_KEY, JSON.stringify({ nav: 'rail' }));
    await renderShell();
    const nav = sideNav();
    const me = within(nav).getByRole('button', { name: '지민 계정 메뉴' });
    act(() => me.focus());
    fireEvent.keyDown(me, { key: 'ArrowDown' });
    const item = await within(nav).findByRole('menuitem', { name: '로그아웃' });
    await waitFor(() => expect(document.activeElement).toBe(item));
    fireEvent.keyDown(item, { key: 'Escape' });
    expect(document.activeElement).toBe(me);
    expect(nav.dataset.tips).toBe('hidden');
    // Tab on to the next one: names again.
    fireEvent.keyDown(me, { key: 'Tab', shiftKey: true });
    act(() => within(nav).getByRole('button', { name: '도움말' }).focus());
    expect(nav.dataset.tips).toBeUndefined();

    // The help, opened from the nav and closed with Esc, gives focus back to its button: still hidden.
    const helpButton = within(nav).getByRole('button', { name: '도움말' });
    fireEvent.pointerDown(helpButton);
    fireEvent.click(helpButton);
    const dialog = await screen.findByRole('dialog');
    fireEvent.keyDown(dialog, { key: 'Escape' });
    await waitFor(() => expect(document.activeElement).toBe(helpButton));
    expect(nav.dataset.tips).toBe('hidden');
    // A click on the page, then focus into the nav: names again.
    fireEvent.pointerDown(document.body);
    act(() => within(nav).getByRole('link', { name: '그룹' }).focus());
    expect(nav.dataset.tips).toBeUndefined();
  });
});
