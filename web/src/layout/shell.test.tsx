// @vitest-environment jsdom
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { translate } from '../i18n/strings';
import { navigate } from '../router/router';
import { backend, renderApp } from '../test/backend';
import { media, renderUi } from '../test/dom';
import { BANNER_COPY, RingBanner } from './RingBanner';
import { bannerState, type ShellStatus } from './shellStatus';

const status = (s: Partial<ShellStatus>): ShellStatus => ({ signedIn: true, ringEnabled: false, notificationPermission: 'default', ...s });

describe('ringing banner (PRD 개정 7: “탭이 열려 있을 때만 보조로 울려요”)', () => {
  it('state priority: phone or tablet browser > signed out > blocked notifications > on > off', () => {
    expect(bannerState(status({ ringEnabled: true }), 'phone')).toBe('mobile');
    expect(bannerState(status({ signedIn: false, ringEnabled: true }), 'tablet')).toBe('tablet');
    expect(bannerState(status({ signedIn: false, ringEnabled: true }), null)).toBe('signedOut');
    expect(bannerState(status({ ringEnabled: true, notificationPermission: 'denied' }), null)).toBe('denied');
    expect(bannerState(status({ ringEnabled: true, notificationPermission: 'granted' }), null)).toBe('on');
    expect(bannerState(status({ ringEnabled: false, notificationPermission: 'denied' }), null)).toBe('off');
  });

  it('on: the backup-alarm sentence and its limits, no button', () => {
    renderUi(<RingBanner state="on" onAction={() => {}} />);
    const note = screen.getByRole('note');
    expect(note.textContent).toContain('이 브라우저는 탭이 열려 있을 때만 보조로 울려요.');
    expect(note.textContent).toContain('휴대폰 알람을 함께 쓰세요');
    expect(within(note).queryByRole('button')).toBeNull();
  });

  it('off and blocked offer the way to the setting; phone and signed-out only explain', () => {
    const onAction = vi.fn();
    const { rerender } = renderUi(<RingBanner state="off" onAction={onAction} />);
    expect(screen.getByRole('note').textContent).toContain('이 브라우저에서 울리기가 꺼져 있어요.');
    fireEvent.click(screen.getByRole('button', { name: '켜기' }));
    expect(onAction).toHaveBeenCalledWith('off');

    rerender(<RingBanner state="denied" onAction={onAction} />);
    expect(screen.getByRole('note').textContent).toContain('알림이 차단돼 있어요.');
    fireEvent.click(screen.getByRole('button', { name: '고치는 법' }));
    expect(onAction).toHaveBeenLastCalledWith('denied');

    rerender(<RingBanner state="mobile" onAction={onAction} />);
    expect(screen.getByRole('note').textContent).toContain('휴대폰 브라우저에서는 울리지 않아요.');
    expect(screen.queryByRole('button')).toBeNull();

    rerender(<RingBanner state="tablet" onAction={onAction} />);
    expect(screen.getByRole('note').textContent).toBe(translate('ko', 'web.bannerTabletB') + translate('ko', 'web.bannerMobile'));
    expect(screen.queryByRole('button')).toBeNull();

    rerender(<RingBanner state="signedOut" onAction={onAction} />);
    expect(screen.getByRole('note').textContent).toContain('탭이 열려 있을 때만 보조로 울려요');
    expect(screen.queryByRole('button')).toBeNull();
  });

  it('every state has ko and en copy', () => {
    for (const copy of Object.values(BANNER_COPY)) {
      for (const lang of ['ko', 'en'] as const) {
        expect(translate(lang, copy.lead).trim()).not.toBe('');
        expect(translate(lang, copy.body).trim()).not.toBe('');
      }
    }
  });
});

async function renderShell(shell: Partial<ShellStatus> = {}, lang: 'ko' | 'en' = 'ko') {
  const { fetcher } = backend();
  const view = renderApp({ fetcher, lang, shell: { ringEnabled: false, notificationPermission: 'default', ...shell } });
  await screen.findByRole('navigation');
  return view;
}

describe('app shell: side nav, skip link, routes', () => {
  it('unknown paths go to schedules; landmarks and the current page are marked', async () => {
    window.history.replaceState(null, '', '/nowhere');
    await renderShell();
    expect(window.location.pathname).toBe('/schedules');
    const nav = screen.getByRole('navigation', { name: '관리 메뉴' });
    const links = within(nav).getAllByRole('link');
    expect(links.map((a) => a.textContent)).toEqual(['일정', '그룹', '기기', '계정·데이터']);
    expect(within(nav).getByRole('link', { name: '일정' }).getAttribute('aria-current')).toBe('page');
    expect(within(nav).getByRole('link', { name: '그룹' }).getAttribute('aria-current')).toBeNull();
    expect(screen.getByRole('main')).toBeTruthy();
    expect(await screen.findByRole('heading', { level: 1, name: '일정' })).toBeTruthy(); // its own chunk (W6)
    expect(document.title).toBe('일정 · Larmu');
  });

  it('the skip link is the first focusable element and moves focus to <main>', async () => {
    window.history.replaceState(null, '', '/schedules');
    const { container } = await renderShell();
    const first = container.querySelector<HTMLElement>('a[href], button');
    expect(first?.textContent).toBe('본문으로 건너뛰기');
    fireEvent.click(first!);
    expect(document.activeElement).toBe(screen.getByRole('main'));
  });

  it('a nav click changes page, title and moves focus to the new heading; Back does too', async () => {
    window.history.replaceState(null, '', '/schedules');
    await renderShell({}, 'en');
    fireEvent.click(screen.getByRole('link', { name: 'Devices' }));
    expect(window.location.pathname).toBe('/devices');
    // The page loads in its own chunk: its heading takes focus when it arrives.
    const heading = await screen.findByRole('heading', { level: 1, name: 'Devices' });
    await waitFor(() => expect(document.activeElement).toBe(heading));
    expect(document.title).toBe('Devices · Larmu');
    expect(screen.getByRole('link', { name: 'Devices' }).getAttribute('aria-current')).toBe('page');

    act(() => {
      window.history.replaceState(null, '', '/groups');
      window.dispatchEvent(new PopStateEvent('popstate'));
    });
    const groups = await screen.findByRole('heading', { level: 1, name: 'Groups' });
    await waitFor(() => expect(document.activeElement).toBe(groups));
  });

  it('query changes keep focus where it is', async () => {
    window.history.replaceState(null, '', '/devices');
    await renderShell();
    const link = screen.getByRole('link', { name: '그룹' });
    link.focus();
    act(() => navigate('/devices?x=1'));
    expect(document.activeElement).toBe(link);
  });

  it('signed in, the banner reflects the ringing setting and its button opens the devices page', async () => {
    window.history.replaceState(null, '', '/groups');
    await renderShell({ ringEnabled: false });
    expect(screen.getByRole('note').dataset.state).toBe('off');
    fireEvent.click(within(screen.getByRole('note')).getByRole('button', { name: '켜기' }));
    expect(window.location.pathname).toBe('/devices');
  });

  it('a phone or tablet browser (touch only: coarse pointer, no hover) gets the phone banner', async () => {
    media.set('(pointer: coarse) and (hover: none)', true);
    window.history.replaceState(null, '', '/groups');
    await renderShell({ ringEnabled: true });
    expect(screen.getByRole('note').dataset.state).toBe('mobile');
  });

  it('[W6] a tablet (touch only, the shorter screen side 600px or more) is called a tablet, not a phone', async () => {
    media.set('(pointer: coarse) and (hover: none)', true);
    const size = { width: window.screen.width, height: window.screen.height };
    Object.defineProperty(window.screen, 'width', { value: 800, configurable: true });
    Object.defineProperty(window.screen, 'height', { value: 1280, configurable: true });
    try {
      window.history.replaceState(null, '', '/groups');
      await renderShell({ ringEnabled: true });
      expect(screen.getByRole('note').dataset.state).toBe('tablet');
    } finally {
      Object.defineProperty(window.screen, 'width', { value: size.width, configurable: true });
      Object.defineProperty(window.screen, 'height', { value: size.height, configurable: true });
    }
  });

  it('a touch PC whose primary pointer is a mouse or trackpad keeps the setting (W7 rule)', async () => {
    media.set('(pointer: coarse)', true); // a touch screen is there, but not the only way to point
    window.history.replaceState(null, '', '/groups');
    await renderShell({ ringEnabled: true });
    expect(screen.getByRole('note').dataset.state).toBe('on');
  });
});
