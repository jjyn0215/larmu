// @vitest-environment jsdom
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { tabbables } from '../a11y/focus';
import { backend, renderApp } from '../test/backend';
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

    fold.focus(); // as from the keyboard: the same button stays focused with its new name
    fireEvent.click(fold);
    expect(nav.dataset.mode).toBe('rail');
    const unfold = within(nav).getByRole('button', { name: '사이드바 펼치기' });
    expect(unfold.getAttribute('aria-expanded')).toBe('false');
    expect(document.activeElement).toBe(unfold);
    expect(linkNames(nav)).toEqual(['일정', '그룹', '기기', '계정·데이터']);
    expect(within(nav).getByRole('link', { name: '일정' }).getAttribute('aria-current')).toBe('page');
    expect(tabbables(nav).length).toBe(order);
    expect(within(nav).getByRole('button', { name: '로그아웃' })).toBeTruthy();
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
    expect(linkNames(nav)).toEqual(['일정', '그룹', '기기', '계정·데이터']);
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
