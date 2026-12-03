// @vitest-environment jsdom
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { ApiClient } from '../api';
import { NAV_WIDE, resetNavChoiceForTests } from '../layout/navLayout';
import { ToastProvider } from '../layout/Toaster';
import type { MissedRound } from '../ringing/ledger';
import { RingBands } from '../ringing/RingBands';
import { navigate } from '../router/router';
import { alarm, backend, errorBody, group, leftTo, renderApp, tokens, type BackendOptions } from '../test/backend';
import { media, renderUi } from '../test/dom';

/*
 * Web v2 step 6 (design/web-v2 문제 9·10, 오류·빈 상태): missed alarms in one band, every load failure saying why and what to
 * do next, an invite link that cannot be used saying what next, and nothing typed in the peek lost without asking.
 */
const A1 = 'a1111111-1111-4111-8111-111111111111';
const A2 = 'a2222222-2222-4222-8222-222222222222';

function open(path: string, o: Partial<BackendOptions> = {}) {
  const b = backend({ alarms: [alarm(A1, { title: '출근 준비', time: '07:00', days: 31 }), alarm(A2, { title: '운동', time: '06:00', days: 127 })],
    groups: [group('OWNER')], plan: () => [], ...o });
  window.history.replaceState(null, '', path);
  renderApp({ fetcher: b.fetcher, tokenSource: tokens() });
  return b;
}
const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 200)); });
afterEach(() => {
  resetNavChoiceForTests();
  Object.defineProperty(navigator, 'onLine', { value: true, configurable: true });
});

describe('missed alarms: one band, “보기” lists them, “닫기” acknowledges them (design 문제 9)', () => {
  const round = (id: string, title: string, label: string): MissedRound => ({
    occurrenceId: id, alarmId: A1, dueAt: 0, notified: true,
    item: { occurrenceId: id, alarmId: A1, title, localLabel: label } as unknown as MissedRound['item'],
  });
  it('two missed: “이 브라우저에서 놓친 알람 2개”; the list on “보기”; “닫기” acknowledges each one', async () => {
    const run = vi.fn(async () => ({ ok: true }) as never);
    renderUi(<RingBands api={new ApiClient()} view={{ ringing: [], snoozed: [], missed: [round('o1', '출근 준비', '07:00'), round('o2', '운동', '06:00')] }}
      audio={{ state: () => 'ok', subscribe: () => () => {} } as never} soundOutput={false} run={run} />);
    const band = screen.getByText('이 브라우저에서 놓친 알람 2개').closest('.wband') as HTMLElement;
    expect(screen.getAllByText(/놓친 알람/)).toHaveLength(1); // one band, not one per alarm
    const show = within(band).getByRole('button', { name: '보기' });
    expect(show.getAttribute('aria-expanded')).toBe('false');
    const list = document.getElementById(show.getAttribute('aria-controls')!)!;
    expect(list.hidden).toBe(true);
    fireEvent.click(show);
    expect(list.hidden).toBe(false);
    expect(within(band).getByRole('button', { name: '접기' }).getAttribute('aria-expanded')).toBe('true');
    expect(within(list).getAllByRole('listitem').map((li) => li.textContent)).toEqual(['07:00 출근 준비', '06:00 운동']);
    await act(async () => { fireEvent.click(within(band).getByRole('button', { name: '닫기' })); });
    expect(run.mock.calls.map((c) => (c as unknown as [{ kind: string; occurrenceId: string }])[0])).toEqual([
      { kind: 'ackMissed', occurrenceId: 'o1', cycle: 0 }, { kind: 'ackMissed', occurrenceId: 'o2', cycle: 0 }]);
  });
});

describe('missed alarms: “닫기” is one press at a time and says when it could not (review 4)', () => {
  const round = (id: string): MissedRound => ({ occurrenceId: id, alarmId: A1, dueAt: 0, notified: true,
    item: { occurrenceId: id, alarmId: A1, title: '출근 준비', localLabel: '07:00' } as unknown as MissedRound['item'] });
  it('busy while it runs; a failure is told and the rest is not tried', async () => {
    let release!: (v: unknown) => void;
    const first = new Promise((r) => { release = r; });
    const run = vi.fn(async () => { await first; return { ok: false, reason: 'noLeader' } as never; });
    renderUi(<ToastProvider><RingBands api={new ApiClient()} view={{ ringing: [], snoozed: [], missed: [round('o1'), round('o2')] }}
      audio={{ state: () => 'ok', subscribe: () => () => {} } as never} soundOutput={false} run={run} /></ToastProvider>);
    const close = screen.getByRole('button', { name: '닫기' });
    fireEvent.click(close);
    expect((close as HTMLButtonElement).disabled).toBe(true);
    fireEvent.click(close);
    expect(run).toHaveBeenCalledTimes(1);
    await act(async () => { release(undefined); await first; });
    expect(await screen.findByText('이 브라우저의 울리는 탭이 답하지 않아요. 페이지를 새로 고친 뒤 다시 눌러 주세요.')).toBeTruthy();
    expect(run).toHaveBeenCalledTimes(1); // o2 not tried after o1 failed
    expect((screen.getByRole('button', { name: '닫기' }) as HTMLButtonElement).disabled).toBe(false);
  });
});

describe('load failures say why and what next (design 문제 10)', () => {
  it('a server error: “서버에 문제가 있어 …” with “다시 시도”, which loads again', async () => {
    let down = true;
    open('/schedules', { handle: (s) => (down && s.path === '/alarms' ? { status: 503, body: errorBody('UNAVAILABLE') } : undefined) });
    const problem = await screen.findByText('서버에 문제가 있어 불러오지 못했어요.');
    expect(problem.closest('[role="alert"]')).not.toBeNull();
    down = false;
    fireEvent.click(within(problem.closest('[role="alert"]') as HTMLElement).getByRole('button', { name: '다시 시도' }));
    expect(await screen.findByRole('table')).toBeTruthy();
  });

  it('no answer while online: “서버가 응답하지 않아 …”', async () => {
    open('/devices', { handle: (s) => (s.path === '/devices' ? 'offline' : undefined) });
    expect(await screen.findByText('서버가 응답하지 않아 불러오지 못했어요.')).toBeTruthy();
  });

  it('offline: the band at the top of the page, and the list says it could not load because of it', async () => {
    media.set(NAV_WIDE, true);
    Object.defineProperty(navigator, 'onLine', { value: false, configurable: true });
    open('/groups', { handle: (s) => (s.path === '/groups' ? 'offline' : undefined) });
    expect(await screen.findByText('인터넷에 연결되어 있지 않아 불러오지 못했어요.')).toBeTruthy();
    const band = screen.getByText('오프라인이에요.').closest('.wband')!;
    expect(band.getAttribute('role')).toBe('status');
    expect(band.textContent).toBe('오프라인이에요.'); // web-simple: the state, no explanation
    Object.defineProperty(navigator, 'onLine', { value: true, configurable: true });
    act(() => { window.dispatchEvent(new Event('online')); });
    expect(screen.queryByText('오프라인이에요.')).toBeNull();
  });

  it('too many requests (429): “요청이 많아요 …” with “다시 시도” (review 5)', async () => {
    open('/devices', { handle: (s) => (s.path === '/devices' ? { status: 429, body: errorBody('RATE_LIMITED') } : undefined) });
    const problem = await screen.findByText('요청이 많아요. 잠시 뒤 다시 시도해 주세요.');
    expect(within(problem.closest('[role="alert"]') as HTMLElement).getByRole('button', { name: '다시 시도' })).toBeTruthy();
  });

  it('not allowed (403): “볼 수 있는 권한이 없어요” and the way back to the schedules', async () => {
    media.set(NAV_WIDE, true);
    open('/groups?tab=members', { handle: (s) => (/^\/groups\/[^/]+$/.test(s.path) ? { status: 403, body: errorBody('FORBIDDEN') } : undefined) });
    const problem = await screen.findByText('볼 수 있는 권한이 없어요.');
    fireEvent.click(within(problem.closest('[role="alert"]') as HTMLElement).getByRole('button', { name: '일정으로 돌아가기' }));
    expect(window.location.pathname).toBe('/schedules');
  });

  it('Access asks to sign in again (a redirect instead of an answer): the reason, “새로 고침”, and a band', async () => {
    const b = backend({ alarms: [], groups: [], plan: () => [] });
    let expired = false;
    const fetcher: typeof fetch = async (input, init) => {
      if (expired && String(input).includes('/alarms')) {
        expect(init?.redirect).toBe('manual');
        return { type: 'opaqueredirect', status: 0, ok: false, headers: new Headers(), text: async () => '' } as unknown as Response;
      }
      return b.fetcher(input, init);
    };
    window.history.replaceState(null, '', '/groups');
    renderApp({ fetcher, tokenSource: tokens() });
    await screen.findByRole('heading', { level: 1, name: '그룹' });
    expired = true;
    act(() => navigate('/schedules'));
    expect(await screen.findByText('접속 확인이 만료됐어요. 새로 고쳐 다시 확인해 주세요.')).toBeTruthy();
    expect(screen.getAllByRole('button', { name: '새로 고침' }).length).toBeGreaterThan(0);
    const band = screen.getByText('접속 확인이 만료됐어요.').closest('.wband')!;
    expect(band.textContent).toBe('접속 확인이 만료됐어요.새로 고침');
  });
});

describe('an invite link that cannot be used: why, and what next', () => {
  it('expired, revoked or used up (410): a heading, the reason, “ask for a new link”, and the way back', async () => {
    window.history.replaceState(null, '', '/invite#e2e-token-0123456789');
    const b = backend({ groups: [], handle: (s) => (s.path === '/invites/preview' ? { status: 410, body: errorBody('INVITE_GONE') } : undefined) });
    renderApp({ fetcher: b.fetcher, tokenSource: tokens() });
    const heading = await screen.findByRole('heading', { level: 2, name: '이 초대 링크를 쓸 수 없어요' });
    const box = heading.closest('section')!;
    // web-simple: the title, the one thing to do, and the way back.
    expect(box.textContent).toContain('초대한 사람에게 새 링크를 요청해 주세요.');
    fireEvent.click(within(box).getByRole('button', { name: '일정으로 돌아가기' }));
    expect(window.location.pathname).toBe('/schedules');
  });

  it('too many tries (429): the reason and “다시 시도”', async () => {
    let limited = true;
    window.history.replaceState(null, '', '/invite#e2e-token-0123456789');
    const b = backend({ groups: [], handle: (s) => (limited && s.path === '/invites/preview' ? { status: 429, body: errorBody('RATE_LIMITED') } : undefined) });
    renderApp({ fetcher: b.fetcher, tokenSource: tokens() });
    const box = (await screen.findByRole('heading', { level: 2, name: '이 초대 링크를 쓸 수 없어요' })).closest('section')!;
    limited = false;
    fireEvent.click(within(box).getByRole('button', { name: '다시 시도' }));
    expect(await screen.findByRole('heading', { level: 2, name: '우리 가족' })).toBeTruthy();
  });
});

describe('the peek keeps what was typed: leaving with changes asks first (step 3 carried over)', () => {
  async function editPeek() {
    media.set(NAV_WIDE, true);
    open('/schedules');
    await screen.findByRole('table');
    fireEvent.click(screen.getByRole('button', { name: '출근 준비 사이드 피크로 열기' }));
    const peek = await screen.findByRole('region', { name: '일정 사이드 피크' });
    fireEvent.change(within(peek).getByRole('textbox', { name: '이름' }), { target: { value: '일찍 출근' } });
    return peek;
  }

  it('closing with changes: “계속 편집” keeps the peek and the text; “변경 버리기” closes it', async () => {
    const peek = await editPeek();
    fireEvent.click(within(peek).getByRole('button', { name: /닫기/ }));
    const ask = screen.getByRole('alertdialog', { name: '저장하지 않은 변경이 있어요' });
    expect(ask.textContent).toBe('저장하지 않은 변경이 있어요계속 편집변경 버리기'); // the title and the two choices
    fireEvent.click(within(ask).getByRole('button', { name: '계속 편집' }));
    await settle();
    expect(screen.getByRole('region', { name: '일정 사이드 피크' })).toBe(peek);
    expect((within(peek).getByRole('textbox', { name: '이름' }) as HTMLInputElement).value).toBe('일찍 출근');
    expect(new URLSearchParams(window.location.search).get('peek')).toBe(A1);
    fireEvent.keyDown(within(peek).getByRole('textbox', { name: '이름' }), { key: 'Escape' });
    fireEvent.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: '변경 버리기' }));
    await waitFor(() => expect(screen.queryByRole('region', { name: '일정 사이드 피크' })).toBeNull());
    expect(new URLSearchParams(window.location.search).get('peek')).toBeNull();
  });

  it('another alarm, another page, or Back with changes: asked first; “계속 편집” stays put', async () => {
    const peek = await editPeek();
    fireEvent.click(screen.getByRole('button', { name: '운동 사이드 피크로 열기' }));
    expect(screen.getByRole('alertdialog', { name: '저장하지 않은 변경이 있어요' })).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: '계속 편집' }));
    await settle();
    expect(new URLSearchParams(window.location.search).get('peek')).toBe(A1);
    // A link in the nav.
    fireEvent.click(screen.getByRole('link', { name: '기기' }));
    expect(screen.getByRole('alertdialog', { name: '저장하지 않은 변경이 있어요' })).toBeTruthy();
    expect(window.location.pathname).toBe('/schedules');
    fireEvent.click(screen.getByRole('button', { name: '계속 편집' }));
    await settle();
    // Back (the browser's own): the address comes back and the question is asked.
    act(() => { window.history.pushState(null, '', '/groups'); window.dispatchEvent(new PopStateEvent('popstate')); });
    expect(screen.getByRole('alertdialog', { name: '저장하지 않은 변경이 있어요' })).toBeTruthy();
    expect(window.location.pathname + window.location.search).toBe(`/schedules?peek=${A1}`);
    fireEvent.click(screen.getByRole('button', { name: '변경 버리기' }));
    await waitFor(() => expect(screen.queryByRole('region', { name: '일정 사이드 피크' })).toBeNull());
    expect(peek.isConnected).toBe(false);
  });

  it('closing the page with changes asks the browser to confirm (beforeunload); without changes it does not', async () => {
    await editPeek();
    const leave = new Event('beforeunload', { cancelable: true });
    window.dispatchEvent(leave);
    expect(leave.defaultPrevented).toBe(true);
    fireEvent.click(within(screen.getByRole('region', { name: '일정 사이드 피크' })).getByRole('button', { name: /닫기/ }));
    fireEvent.click(screen.getByRole('button', { name: '변경 버리기' }));
    await waitFor(() => expect(screen.queryByRole('region', { name: '일정 사이드 피크' })).toBeNull());
    const again = new Event('beforeunload', { cancelable: true });
    window.dispatchEvent(again);
    expect(again.defaultPrevented).toBe(false);
  });

  it('saved while it was deleted elsewhere (404): the peek closes without asking — nothing is left to save (review 1)', async () => {
    media.set(NAV_WIDE, true);
    let gone = false;
    const b = backend({ alarms: [alarm(A1, { title: '출근 준비', time: '07:00', days: 31 }), alarm(A2, { title: '운동', time: '06:00', days: 127 })],
      groups: [group('OWNER')], plan: () => [],
      handle: (s) => {
        if (s.method === 'PATCH') { gone = true; return { status: 404, body: errorBody('NOT_FOUND') }; }
        if (gone && s.path === '/alarms' && s.method === 'GET') return { body: { alarms: [alarm(A2, { title: '운동', time: '06:00', days: 127 })] } };
        return undefined;
      } });
    window.history.replaceState(null, '', '/schedules');
    renderApp({ fetcher: b.fetcher, tokenSource: tokens() });
    await screen.findByRole('table');
    fireEvent.click(screen.getByRole('button', { name: '출근 준비 사이드 피크로 열기' }));
    const peek = await screen.findByRole('region', { name: '일정 사이드 피크' });
    fireEvent.change(within(peek).getByRole('textbox', { name: '이름' }), { target: { value: '일찍 출근' } });
    await act(async () => { fireEvent.click(within(peek).getByRole('button', { name: '저장' })); });
    await waitFor(() => expect(screen.queryByRole('region', { name: '일정 사이드 피크' })).toBeNull());
    await settle();
    expect(screen.queryByRole('alertdialog')).toBeNull();
    expect(new URLSearchParams(window.location.search).get('peek')).toBeNull();
  });

  it('signed out with changes: nothing is held any more — no question, no beforeunload (review c)', async () => {
    await editPeek();
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '로그아웃' })); });
    await waitFor(() => expect(leftTo).toEqual(['/']));
    const leave = new Event('beforeunload', { cancelable: true });
    window.dispatchEvent(leave);
    expect(leave.defaultPrevented).toBe(false);
    act(() => navigate('/groups'));
    expect(screen.queryByRole('alertdialog')).toBeNull();
    expect(window.location.pathname).toBe('/groups');
  });

  it('the session replaced in another browser with changes: the guard goes with the page (review c)', async () => {
    media.set(NAV_WIDE, true);
    // Saving meets the server's answer that this browser's session was replaced by a sign-in elsewhere (S1-d) — and so does
    // everything asked after it, the cookie's own answer too.
    let replaced = false;
    open('/schedules', { handle: (s) => {
      if (s.method === 'PATCH') replaced = true;
      return replaced ? { status: 401, body: { ...errorBody('SESSION_REVOKED'), reason: 'REPLACED_BY_NEW_WEB_SESSION' } } : undefined;
    } });
    await screen.findByRole('table');
    fireEvent.click(screen.getByRole('button', { name: '출근 준비 사이드 피크로 열기' }));
    const peek = await screen.findByRole('region', { name: '일정 사이드 피크' });
    fireEvent.change(within(peek).getByRole('textbox', { name: '이름' }), { target: { value: '일찍 출근' } });
    await act(async () => { fireEvent.click(within(peek).getByRole('button', { name: '저장' })); });
    expect(await screen.findByRole('alertdialog', { name: '다른 브라우저에서 로그인해 로그아웃됐어요' })).toBeTruthy();
    const leave = new Event('beforeunload', { cancelable: true });
    window.dispatchEvent(leave);
    expect(leave.defaultPrevented).toBe(false);
    act(() => navigate('/groups'));
    expect(screen.queryByRole('alertdialog', { name: '저장하지 않은 변경이 있어요' })).toBeNull(); // only the “signed out” dialog
  });

  it('another alarm after “변경 버리기”, then closed: back over the one entry the peek made, no extra one (review 5)', async () => {
    media.set(NAV_WIDE, true);
    open('/schedules');
    await screen.findByRole('table');
    const before = (window.history.state as { larmuIndex?: number } | null)?.larmuIndex;
    expect(typeof before).toBe('number');
    fireEvent.click(screen.getByRole('button', { name: '출근 준비 사이드 피크로 열기' }));
    const peek = await screen.findByRole('region', { name: '일정 사이드 피크' });
    fireEvent.change(within(peek).getByRole('textbox', { name: '이름' }), { target: { value: '일찍 출근' } });
    fireEvent.click(screen.getByRole('button', { name: '운동 사이드 피크로 열기' }));
    fireEvent.click(screen.getByRole('button', { name: '변경 버리기' }));
    await waitFor(() => expect(new URLSearchParams(window.location.search).get('peek')).toBe(A2));
    await settle();
    fireEvent.click(within(screen.getByRole('region', { name: '일정 사이드 피크' })).getByRole('button', { name: /닫기/ }));
    await waitFor(() => expect(screen.queryByRole('region', { name: '일정 사이드 피크' })).toBeNull());
    expect((window.history.state as { larmuIndex?: number } | null)?.larmuIndex).toBe(before); // went back, not replaced
  });

  it('a peek without changes closes at once', async () => {
    media.set(NAV_WIDE, true);
    open('/schedules');
    await screen.findByRole('table');
    fireEvent.click(screen.getByRole('button', { name: '출근 준비 사이드 피크로 열기' }));
    const peek = await screen.findByRole('region', { name: '일정 사이드 피크' });
    fireEvent.click(within(peek).getByRole('button', { name: /닫기/ }));
    expect(screen.queryByRole('alertdialog')).toBeNull();
    await waitFor(() => expect(screen.queryByRole('region', { name: '일정 사이드 피크' })).toBeNull());
  });
});
