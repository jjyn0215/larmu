// @vitest-environment jsdom
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, describe, expect, it } from 'vitest';
import '../ds/testMatchers';
import { backend, errorBody, profile, renderApp, USER_ID } from '../test/backend';
import '../test/dom';

/*
 * Web v4 V2 (docs/web-v4-plan.md 3.2): with the flag on, the v4 frame (the width decides sidebar, rail or tab bar), the old
 * pages still shown in it as they were ([data-v3]), and the account screen — the account's language and time format changed
 * here (U7, PRD 개정 16), every device following.
 */
afterEach(() => { document.documentElement.classList.remove('v4'); });

function setup(path: string, o: Parameters<typeof backend>[0] = {}) {
  const b = backend(o);
  window.history.replaceState(null, '', path);
  renderApp({ fetcher: b.fetcher, v4: true });
  return b;
}

describe('v4 frame', () => {
  it('the nav with the page shown marked, the main panel, the v4 root; signing out from the account menu', async () => {
    setup('/account');
    const h1 = await screen.findByRole('heading', { level: 1, name: '계정' });
    expect(document.documentElement).toHaveClass('v4');
    const side = document.querySelector<HTMLElement>('.side')!;
    const [nav, tabs] = screen.getAllByRole('navigation', { name: '관리 메뉴' });
    expect(side.contains(nav)).toBe(true);
    expect(tabs).toHaveClass('tabbar'); // the same nav under 600 px (CSS shows one)
    expect(within(nav).getAllByRole('link').map((a) => a.textContent)).toEqual(['일정', '그룹', '기기', '계정']);
    expect(within(nav).getByRole('link', { name: '계정' })).toHaveAttribute('aria-current', 'page');
    expect(h1.closest('main')).toHaveAttribute('id', 'main');
    fireEvent.click(within(side).getByRole('button', { name: '지민 계정 메뉴' }));
    expect(screen.getByRole('menuitem', { name: '로그아웃' })).toBeInTheDocument();
  });

  it('a page not moved yet shows in the main panel as it was, under the old stylesheets; a link moves focus to the new heading', async () => {
    setup('/schedules');
    const h1 = await screen.findByRole('heading', { level: 1, name: '일정' });
    expect(h1.closest('[data-v3]')).toHaveClass('v3-page');
    expect(h1.closest('main')).toHaveAttribute('id', 'main');
    fireEvent.click(within(document.querySelector<HTMLElement>('.side')!).getByRole('link', { name: '계정' }));
    const account = await screen.findByRole('heading', { level: 1, name: '계정' });
    await waitFor(() => expect(document.activeElement).toBe(account));
    expect(account.closest('[data-v3]')).toBeNull(); // the v4 screen
  });
});

describe('v4 account (U7)', () => {
  it('the language: the account’s, changed for every device (PATCH /account/preferences with the revision), and this page follows', async () => {
    let lang = 'ko';
    const b = setup('/account', {
      handle: (s) => {
        if (s.path === '/account/preferences' && s.method === 'PATCH') { lang = (s.body as { uiLanguage: string }).uiLanguage; return { body: { ...profile(), uiLanguage: lang, profileRevision: '2' } }; }
        if (s.path === '/account/profile') return { body: { ...profile(), uiLanguage: lang, profileRevision: lang === 'ko' ? '1' : '2' } };
        return undefined;
      },
    });
    const pick = await screen.findByRole('button', { name: '언어 한국어' });
    fireEvent.click(pick);
    fireEvent.click(screen.getByRole('option', { name: /English/ }));
    const sent = await waitFor(() => { const r = b.seen.find((x) => x.path === '/account/preferences'); expect(r).toBeDefined(); return r!; });
    expect(sent.method).toBe('PATCH');
    expect(sent.body).toEqual({ uiLanguage: 'en', baseRevision: '1' });
    expect(sent.headers['Idempotency-Key']).toBeDefined();
    expect(await screen.findByRole('heading', { level: 1, name: 'Account' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Language English' })).toBeInTheDocument();
    expect(screen.getByText('Applies on all your devices')).toBeInTheDocument();
  });

  it('the time format: 24 or 12 hours for the account; a refused change says so and the value stays', async () => {
    let refuse = false;
    let cycle = 'H23';
    const b = setup('/account', {
      handle: (s) => {
        if (s.path === '/account/preferences' && s.method === 'PATCH') {
          if (refuse) return { status: 409, body: errorBody('PROFILE_REVISION_CONFLICT') };
          cycle = (s.body as { hourCycle: string }).hourCycle;
          return { body: { ...profile(), hourCycle: cycle, profileRevision: '2' } };
        }
        if (s.path === '/account/profile') return { body: { ...profile(), hourCycle: cycle, profileRevision: cycle === 'H23' ? '1' : '2' } };
        return undefined;
      },
    });
    const group = await screen.findByRole('radiogroup', { name: '시간 형식' });
    fireEvent.click(within(group).getByRole('radio', { name: '12시간' }));
    await waitFor(() => expect(within(group).getByRole('radio', { name: '12시간' })).toHaveAttribute('aria-checked', 'true'));
    expect(b.seen.find((x) => x.path === '/account/preferences')?.body).toEqual({ hourCycle: 'H12', baseRevision: '1' });
    refuse = true;
    await act(async () => { fireEvent.click(within(group).getByRole('radio', { name: '24시간' })); });
    expect(await screen.findByText('바꾸지 못했어요. 다시 시도해 주세요.')).toBeInTheDocument();
    expect(within(group).getByRole('radio', { name: '12시간' })).toHaveAttribute('aria-checked', 'true');
    expect(USER_ID).toBeTruthy();
  });
});
