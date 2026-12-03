// @vitest-environment jsdom
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { translate } from '../i18n/strings';
import { navigate } from '../router/router';
import { backend, renderApp } from '../test/backend';
import { media, renderUi } from '../test/dom';
import { StrictMode } from 'react';
import { BAND_RANK, Band, BandsProvider, BandStack } from './Bands';
import { RingStatus } from './RingStatus';
import { bannerState, type ShellStatus } from './shellStatus';

const status = (s: Partial<ShellStatus>): ShellStatus => ({ signedIn: true, ringEnabled: false, notificationPermission: 'default', ...s });

describe('this browser’s ringing (PRD 개정 7: “탭이 열려 있을 때만 보조로 울려요”; web polish 2026-12-03: only when it matters)', () => {
  it('state priority: phone or tablet browser > blocked notifications > on > off (signed out has no frame: web v3)', () => {
    expect(bannerState(status({ ringEnabled: true }), 'phone')).toBe('mobile');
    expect(bannerState(status({ signedIn: false, ringEnabled: true }), 'tablet')).toBe('tablet');
    expect(bannerState(status({ ringEnabled: true, notificationPermission: 'denied' }), null)).toBe('denied');
    expect(bannerState(status({ ringEnabled: true, notificationPermission: 'granted' }), null)).toBe('on');
    expect(bannerState(status({ ringEnabled: false, notificationPermission: 'denied' }), null)).toBe('off');
  });

  it('on: a backup alarm that needs the tab, the browser and the PC awake (PRD 11), in one short line, no button', () => {
    renderUi(<RingStatus state="on" onFix={() => {}} />);
    const note = screen.getByRole('note', { name: '이 브라우저의 울림' });
    expect(note.textContent).toBe(translate('ko', 'web.top.on'));
    for (const word of ['보조 알람', '탭', '브라우저', 'PC']) expect(note.textContent).toContain(word);
    expect(translate('en', 'web.top.on')).toMatch(/^Backup alarm.*tab, browser and PC/);
    expect(within(note).queryByRole('button')).toBeNull();
  });

  it('on is a status line, not a band: it stays with bands there, above them', async () => {
    renderUi(
      <BandsProvider>
        <RingStatus state="on" onFix={() => {}} />
        <BandStack />
        <Band rank={BAND_RANK.offline}><div className="note glass wband" role="status"><b>offline</b></div></Band>
      </BandsProvider>,
    );
    await waitFor(() => expect(document.querySelector('.band-slot:not([hidden])')?.textContent).toBe('offline'));
    const note = screen.getByRole('note', { name: '이 브라우저의 울림' });
    expect(note.closest('.bands')).toBeNull();
    expect(note.compareDocumentPosition(document.querySelector('.bands')!) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  it('blocked: a band with the way to fix it; off (the default), phone and tablet: nothing', () => {
    const onFix = vi.fn();
    const { rerender, container } = renderUi(<RingStatus state="denied" onFix={onFix} />);
    expect(screen.getByRole('note').textContent).toContain('알림이 차단돼 울리지 않아요');
    fireEvent.click(screen.getByRole('button', { name: '고치는 법' }));
    expect(onFix).toHaveBeenCalled();
    for (const state of ['off', 'mobile', 'tablet'] as const) {
      rerender(<RingStatus state={state} onFix={onFix} />);
      expect(container.textContent).toBe('');
    }
  });

  it('its words are short in ko and en (no sentence of explanation: that is the help’s)', () => {
    for (const key of ['web.top.on', 'web.top.denied'] as const) {
      for (const lang of ['ko', 'en'] as const) {
        const text = translate(lang, key);
        expect(text.length).toBeLessThanOrEqual(lang === 'ko' ? 32 : 64);
        expect(text).not.toMatch(/[.。]$/);
      }
    }
  });
});

describe('bands at the top of the page: one at a time (web polish 2026-12-03)', () => {
  const band = (text: string) => <div className="note glass wband" role="status"><b>{text}</b></div>;
  const shown = () => Array.from(document.querySelectorAll<HTMLElement>('.band-slot:not([hidden])')).map((s) => s.textContent);
  it('the most important shows; the others fold behind “{n}개 더 보기”', async () => {
    const { rerender } = renderUi(
      <BandsProvider>
        <BandStack />
        <Band rank={BAND_RANK.replaced}>{band('replaced')}</Band>
        <Band rank={BAND_RANK.snoozed}>{band('snoozed')}</Band>
        <Band rank={BAND_RANK.offline}>{band('offline')}</Band>
      </BandsProvider>,
    );
    await waitFor(() => expect(shown()).toEqual(['offline']));
    const more = screen.getByRole('button', { name: '2개 더 보기' });
    expect(more.getAttribute('aria-expanded')).toBe('false');
    fireEvent.click(more);
    expect(shown()).toEqual(['offline', 'snoozed', 'replaced']);
    fireEvent.click(screen.getByRole('button', { name: '접기' }));
    expect(shown()).toEqual(['offline']);

    rerender(<BandsProvider><BandStack /></BandsProvider>);
    await waitFor(() => expect(document.querySelector('.bands')).toBeNull());
    expect(screen.queryByRole('button', { name: /더 보기/ })).toBeNull();
  });

  it('[Codex fix2 H1] missed alarms show at once (PRD 11: 놓친 알람 즉시 표시), above offline, blocked notifications and the access check', async () => {
    renderUi(
      <BandsProvider>
        <BandStack />
        <RingStatus state="denied" onFix={() => {}} />
        <Band rank={BAND_RANK.offline}>{band('offline')}</Band>
        <Band rank={BAND_RANK.access}>{band('access')}</Band>
        <Band rank={BAND_RANK.missed}>{band('missed')}</Band>
      </BandsProvider>,
    );
    await waitFor(() => expect(shown()).toEqual(['missed']));
    fireEvent.click(screen.getByRole('button', { name: '3개 더 보기' }));
    expect(shown()[1]).toBe('access');
    expect(shown()[2]).toBe('offline');
    expect(shown()[3]).toContain('알림이 차단돼 울리지 않아요');
    expect(Object.entries(BAND_RANK).sort((a, b) => a[1] - b[1])[0][0]).toBe('missed');
  });

  it('[StrictMode] React’s development double call of refs and effects settles (it once rendered for ever)', async () => {
    renderUi(
      <StrictMode>
        <BandsProvider>
          <BandStack />
          <Band rank={BAND_RANK.offline}>{band('offline')}</Band>
          <Band rank={BAND_RANK.missed}>{band('missed')}</Band>
        </BandsProvider>
      </StrictMode>,
    );
    await waitFor(() => expect(shown()).toEqual(['missed']));
  });
});

async function renderShell(shell: Partial<ShellStatus> = {}, lang: 'ko' | 'en' = 'ko') {
  const { fetcher } = backend();
  const view = renderApp({ fetcher, lang, shell: { ringEnabled: false, notificationPermission: 'default', ...shell } });
  await screen.findByRole('navigation', { name: /^(관리 메뉴|Admin menu)$/ });
  return view;
}

describe('app shell: side nav, skip link, routes', () => {
  it('unknown paths go to schedules; landmarks and the current page are marked', async () => {
    window.history.replaceState(null, '', '/nowhere');
    await renderShell();
    expect(window.location.pathname).toBe('/schedules');
    const nav = screen.getByRole('navigation', { name: '관리 메뉴' });
    const links = within(nav).getAllByRole('link');
    expect(links.map((a) => a.textContent)).toEqual(['일정', '그룹', '기기', '계정']);
    expect(within(nav).getByRole('link', { name: '일정' }).getAttribute('aria-current')).toBe('page');
    expect(within(nav).getByRole('link', { name: '그룹' }).getAttribute('aria-current')).toBeNull();
    expect(screen.getByRole('main')).toBeTruthy();
    expect(await screen.findByRole('heading', { level: 1, name: '일정' })).toBeTruthy(); // its own chunk (W6)
    expect(document.title).toBe('일정 - Larmu');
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
    expect(document.title).toBe('Devices - Larmu');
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

  it('signed in with ringing off (the default): nothing about it on the page', async () => {
    window.history.replaceState(null, '', '/groups');
    await renderShell({ ringEnabled: false });
    expect(screen.queryByRole('note', { name: '이 브라우저의 울림' })).toBeNull();
  });

  it('a phone or tablet browser (touch only: coarse pointer, no hover) never rings, and the frame does not say it on every page', async () => {
    media.set('(pointer: coarse) and (hover: none)', true);
    window.history.replaceState(null, '', '/groups');
    await renderShell({ ringEnabled: true });
    expect(screen.queryByRole('note', { name: '이 브라우저의 울림' })).toBeNull();
  });

  it('[W6] a tablet (touch only, the shorter screen side 600px or more) likewise', async () => {
    media.set('(pointer: coarse) and (hover: none)', true);
    const size = { width: window.screen.width, height: window.screen.height };
    Object.defineProperty(window.screen, 'width', { value: 800, configurable: true });
    Object.defineProperty(window.screen, 'height', { value: 1280, configurable: true });
    try {
      window.history.replaceState(null, '', '/groups');
      await renderShell({ ringEnabled: true });
      expect(screen.queryByRole('note', { name: '이 브라우저의 울림' })).toBeNull();
    } finally {
      Object.defineProperty(window.screen, 'width', { value: size.width, configurable: true });
      Object.defineProperty(window.screen, 'height', { value: size.height, configurable: true });
    }
  });

  it('a touch PC whose primary pointer is a mouse or trackpad keeps the setting (W7 rule)', async () => {
    media.set('(pointer: coarse)', true); // a touch screen is there, but not the only way to point
    window.history.replaceState(null, '', '/groups');
    await renderShell({ ringEnabled: true, notificationPermission: 'granted' });
    expect((await screen.findByRole('note', { name: '이 브라우저의 울림' })).dataset.state).toBe('on');
  });
});
