// @vitest-environment jsdom
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { Seen } from '../api/testing';
import { dateIn } from '../schedules/format';
import { backend, errorBody, group, GROUP_ID, leftTo, member, renderApp, tokens, USER_ID, type BackendOptions } from '../test/backend';
import '../test/dom';
import { maskEmail } from './recentSignIn';

const MINA = '44444444-4444-4444-8444-444444444444';
const TAEO = '55555555-5555-4555-8555-555555555555';
const owners = { groups: [group('OWNER')], members: [member(USER_ID, '지민', 'OWNER'), member(MINA, '민아', 'ADMIN'), member(TAEO, '태오', 'MEMBER')] };

let saved: Blob[] = [];
let downloads: string[] = [];
beforeEach(() => {
  saved = [];
  Object.assign(URL, { createObjectURL: vi.fn((b: Blob) => { saved.push(b); return 'blob:x'; }), revokeObjectURL: vi.fn() });
  downloads = [];
  vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) { downloads.push(this.download); });
});
afterEach(() => { vi.useRealTimers(); vi.restoreAllMocks(); });

function setup(o: Partial<BackendOptions> = {}, source = tokens()) {
  const b = backend(o);
  window.history.replaceState(null, '', '/account');
  renderApp({ fetcher: b.fetcher, tokenSource: source });
  return { ...b, source };
}
const posts = (seen: Seen[]) => seen.filter((r) => r.method === 'POST').map((r) => r.path);
const confirmIdentity = async () => {
  const dialog = await screen.findByRole('alertdialog', { name: '본인 확인' });
  await act(async () => { fireEvent.click(within(dialog).getByRole('button', { name: /이 계정으로 확인/ })); });
};

describe('W5 account: formats', () => {
  it('the default time zone as everywhere else: the place in the UI language with the offset, not the IANA id', async () => {
    setup();
    const row = (await screen.findByText('기본 시간대')).closest('.prop')!;
    expect(row.querySelector('.pv')!.textContent).toBe('대한민국 (UTC+9)');
    expect(row.textContent).not.toContain('Asia/Seoul');
  });
});

describe('W5 account: recent sign-in (D8)', () => {
  it('the dialog shows the signed-in account (masked e-mail) and goes through Google → /sessions/reauth, never /sessions/web', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const { seen, source } = setup({ exportFile: '{\n  "exportVersion": 1\n}' });
    fireEvent.click(await screen.findByRole('button', { name: 'JSON으로 내보내기' }));
    const dialog = await screen.findByRole('alertdialog', { name: '본인 확인' });
    expect(dialog.textContent).toContain('jimin@example.com'.replace('jimin', 'ji•••'));
    expect(dialog.textContent).not.toContain('jimin@');
    await confirmIdentity();
    expect(source.calls).toBe(1);
    expect(seen.find((r) => r.path === '/sessions/reauth')!.body).toEqual({ idToken: 'id-token' });
    expect(await screen.findByText('내 정보를 모으는 중이에요')).toBeTruthy();
    await act(async () => { await vi.advanceTimersByTimeAsync(3_500); });
    expect(await screen.findByText('파일을 받았어요(링크 15분 유효)')).toBeTruthy();
    expect(await saved[0].text()).toBe('{\n  "exportVersion": 1\n}'); // the file exactly as the server sent it
    // Named with the date in the account's display zone (W6): one file per day is told apart.
    expect(downloads.at(-1)).toMatch(/^larmu-export-\d{4}-\d{2}-\d{2}\.json$/);
    expect(downloads.at(-1)).toBe(`larmu-export-${dateIn('Asia/Seoul', Date.now())}.json`);
    expect(posts(seen)).toEqual(['/sessions/reauth', '/account/export']);
    expect(seen.some((r) => r.path === '/sessions/web')).toBe(false);
  });

  it('another Google account or a cancelled popup: nothing is requested', async () => {
    const { seen } = setup({ handle: (s) => (s.path === '/sessions/reauth' ? { status: 403, body: errorBody('REAUTH_SUBJECT_MISMATCH') } : undefined) });
    fireEvent.click(await screen.findByRole('button', { name: 'JSON으로 내보내기' }));
    await confirmIdentity();
    expect(await screen.findByText('로그인한 계정과 다른 Google 계정이에요. 같은 계정으로 확인해 주세요.')).toBeTruthy();
    fireEvent.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: '취소' }));
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect(posts(seen)).toEqual(['/sessions/reauth']);
  });

  it('“다시 받기” after the sign-in window (401 REAUTH_REQUIRED) asks again, then downloads the same job', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    let stale = false;
    const { seen, source } = setup({ handle: (s) => (stale && s.path === '/account/export/job-1' ? (stale = false, { status: 401, body: errorBody('REAUTH_REQUIRED') }) : undefined) });
    fireEvent.click(await screen.findByRole('button', { name: 'JSON으로 내보내기' }));
    await confirmIdentity();
    await act(async () => { await vi.advanceTimersByTimeAsync(3_500); });
    await screen.findByText('파일을 받았어요(링크 15분 유효)');
    stale = true;
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '다시 받기' })); });
    await confirmIdentity();
    await waitFor(() => expect(saved).toHaveLength(2));
    expect(source.calls).toBe(2);
    expect(seen.filter((r) => r.path === '/account/export')).toHaveLength(1);
  });
});

describe('W5 account: export edge (review L3)', () => {
  it('“다시 받기” still answered REAUTH_REQUIRED after confirming: says to confirm again', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    let stale = 0;
    setup({ handle: (s) => (stale > 0 && s.path === '/account/export/job-1' ? (stale--, { status: 401, body: errorBody('REAUTH_REQUIRED') }) : undefined) });
    fireEvent.click(await screen.findByRole('button', { name: 'JSON으로 내보내기' }));
    await confirmIdentity();
    await act(async () => { await vi.advanceTimersByTimeAsync(3_500); });
    await screen.findByText('파일을 받았어요(링크 15분 유효)');
    stale = 2;
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '다시 받기' })); });
    await confirmIdentity();
    expect(await screen.findByText('본인 확인이 끝나지 않았어요. 다시 확인해 주세요.')).toBeTruthy();
    expect(saved).toHaveLength(1);
  });
});

describe('W5 account deletion (D1 successors, FR-019)', () => {
  it('owner: preview once per flow, the shown successor is sent by name; then the four steps and sign-out', async () => {
    const { seen } = setup(owners);
    fireEvent.click(await screen.findByRole('button', { name: '계정 삭제' }));
    const select = await screen.findByRole('combobox', { name: '우리 가족' });
    expect((select as HTMLSelectElement).selectedOptions[0].textContent).toBe('자동 (민아)');
    expect(within(select).getAllByRole('option').map((o) => o.textContent)).toEqual(['자동 (민아)', '민아 (관리자)', '태오 (멤버)']);
    fireEvent.click(screen.getByRole('button', { name: 'Google로 다시 확인하고 삭제' }));
    await confirmIdentity();
    const post = await waitFor(() => { const p = seen.find((r) => r.path === '/account/deletion'); expect(p).toBeDefined(); return p!; });
    expect(post.body).toEqual({ confirm: true, successors: [{ groupId: GROUP_ID, userId: MINA }] });
    expect(post.headers['Idempotency-Key']).toBeDefined();
    expect(seen.filter((r) => r.path.endsWith('/succession-preview'))).toHaveLength(1);
    const status = await screen.findByRole('heading', { name: '계정 삭제 진행 상태' });
    const panel = status.closest('section')!;
    // Accounts being deleted cannot sign in: the progress is on this screen only (not the app's “웹에서 로그인해 …” line).
    expect(panel.textContent).toContain('이 화면을 닫아도 삭제는 계속돼요.'); // web-simple: one line
    expect(panel.textContent).not.toContain('웹에서 로그인해');
    expect(within(panel).getAllByRole('listitem').map((li) => li.textContent)).toEqual([
      '삭제 요청 접수지금', '로그인 세션, 기기, 그룹 접근 철회완료', '서버 데이터 삭제7일 안에 끝나요', '꺼져 있던 기기의 예약 정리연결되면 진행']);
    await waitFor(() => expect(seen.some((r) => r.path === '/account/deletion/del-1' && r.headers['X-Deletion-Token'] === 'st-1')).toBe(true));
    // The sessions are gone: another page's 401 asks nobody to sign in again, and the status is still there on return.
    fireEvent.click(screen.getByRole('link', { name: '기기' }));
    expect(await screen.findByText('불러오지 못했어요.')).toBeTruthy();
    expect(screen.queryByRole('dialog', { name: '다시 로그인해 주세요' })).toBeNull();
    fireEvent.click(screen.getByRole('link', { name: '계정' }));
    const again = (await screen.findByRole('heading', { name: '계정 삭제 진행 상태' })).closest('section')!;
    fireEvent.click(within(again).getByRole('button', { name: '로그아웃' }));
    await waitFor(() => expect(leftTo).toEqual(['/'])); // web-simple: then the landing
    expect(seen.some((r) => r.path === '/sessions/web')).toBe(false);
  });

  it('a chosen successor who left in the meantime: choose again (no request); the second press sends without a new sign-in', async () => {
    let left = false;
    const { seen, source } = setup({
      ...owners,
      handle: (s) => (left && s.path === `/groups/${GROUP_ID}` ? { body: { group: group('OWNER'), members: [member(USER_ID, '지민', 'OWNER'), member(MINA, '민아', 'ADMIN')] } } : undefined),
    });
    fireEvent.click(await screen.findByRole('button', { name: '계정 삭제' }));
    fireEvent.change(await screen.findByRole('combobox', { name: '우리 가족' }), { target: { value: TAEO } });
    left = true;
    fireEvent.click(screen.getByRole('button', { name: 'Google로 다시 확인하고 삭제' }));
    await confirmIdentity();
    expect(await screen.findByText('우리 가족: 고른 사람이 이제 넘겨받을 수 없어요. 다시 골라 주세요.')).toBeTruthy();
    expect(seen.some((r) => r.path === '/account/deletion')).toBe(false);
    const select = screen.getByRole('combobox', { name: '우리 가족' }) as HTMLSelectElement;
    expect(select.value).toBe('');
    expect(within(select).getAllByRole('option').map((o) => o.textContent)).toEqual(['자동 (민아)', '민아 (관리자)']);
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'Google로 다시 확인하고 삭제' })); });
    await waitFor(() => expect(seen.find((r) => r.path === '/account/deletion')?.body).toEqual({ confirm: true, successors: [{ groupId: GROUP_ID, userId: MINA }] }));
    expect(source.calls).toBe(1);
    // The members changed (태오 left), so the preview was asked once more (L1); it still names 민아, as shown.
    expect(seen.filter((r) => r.path.endsWith('/succession-preview'))).toHaveLength(2);
  });

  it('no owned group: the warning and the Google check still come first; no preview (Owner only), no successors', async () => {
    const { seen } = setup({ groups: [group('MEMBER')], members: [member(USER_ID, '지민', 'MEMBER'), member(MINA, '민아', 'OWNER')] });
    fireEvent.click(await screen.findByRole('button', { name: '계정 삭제' }));
    // Nothing to hand over, but what deletion does and that it cannot be undone are shown, and nothing is asked yet.
    const go = await screen.findByRole('button', { name: 'Google로 다시 확인하고 삭제' });
    const area = go.closest('section')!;
    const steps = area.querySelector('ol.del-steps') as HTMLElement;
    expect(within(steps).getAllByRole('heading', { level: 3 }).map((h) => h.textContent)).toEqual(['삭제하면']);
    expect(steps.textContent).toContain('삭제한 계정과 계정 데이터는 되돌릴 수 없어요.');
    expect(screen.queryByRole('alertdialog')).toBeNull();
    expect(seen.some((r) => r.path === '/account/deletion')).toBe(false);
    fireEvent.click(go);
    await confirmIdentity();
    await waitFor(() => expect(seen.find((r) => r.path === '/account/deletion')?.body).toEqual({ confirm: true, successors: [] }));
    expect(seen.some((r) => r.path.endsWith('/succession-preview'))).toBe(false);
  });

  it('no owned group, right after an export (sign-in still recent): “계정 삭제” alone sends nothing — the warning and its button first', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const { seen, source } = setup({ groups: [group('MEMBER')], members: [member(USER_ID, '지민', 'MEMBER'), member(MINA, '민아', 'OWNER')] });
    fireEvent.click(await screen.findByRole('button', { name: 'JSON으로 내보내기' }));
    await confirmIdentity();
    await act(async () => { await vi.advanceTimersByTimeAsync(3_500); });
    await screen.findByText('파일을 받았어요(링크 15분 유효)');
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '계정 삭제' })); });
    const go = await screen.findByRole('button', { name: 'Google로 다시 확인하고 삭제' });
    expect(go.closest('section')!.textContent).toContain('삭제한 계정과 계정 데이터는 되돌릴 수 없어요.');
    expect(seen.some((r) => r.path === '/account/deletion')).toBe(false);
    // Cancel leaves it as it was.
    fireEvent.click(screen.getByRole('button', { name: '취소' }));
    expect(await screen.findByRole('button', { name: '계정 삭제' })).toBeTruthy();
    expect(seen.some((r) => r.path === '/account/deletion')).toBe(false);
    // Pressed on purpose: the sign-in from the export is still recent, so no second Google check.
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '계정 삭제' })); });
    await act(async () => { fireEvent.click(await screen.findByRole('button', { name: 'Google로 다시 확인하고 삭제' })); });
    await waitFor(() => expect(seen.find((r) => r.path === '/account/deletion')?.body).toEqual({ confirm: true, successors: [] }));
    expect(source.calls).toBe(1);
  });

  it('[M1] no answer, but the server took it: the retry (same body and key, no new preview) gets 401 — “may have been accepted”, no re-login', async () => {
    let lost = true;
    const b = setup({ ...owners, handle: (s) => {
      if (lost && s.path === '/account/deletion') { lost = false; b.state.signedIn = false; return 'offline'; } // accepted, answer lost
      return undefined;
    } });
    fireEvent.click(await screen.findByRole('button', { name: '계정 삭제' }));
    fireEvent.change(await screen.findByRole('combobox', { name: '우리 가족' }), { target: { value: TAEO } });
    fireEvent.click(screen.getByRole('button', { name: 'Google로 다시 확인하고 삭제' }));
    await confirmIdentity();
    // No answer is not “not accepted”.
    expect(await screen.findByText('응답을 받지 못해 삭제가 접수됐는지 알 수 없어요. 같은 요청을 다시 보내 확인해요.')).toBeTruthy();
    expect(screen.queryByText('삭제 요청 접수 실패')).toBeNull();
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '다시 시도' })); });
    const maybe = await screen.findByRole('alertdialog', { name: '계정 삭제가 접수됐을 수 있어요' });
    expect(maybe.textContent).toContain('삭제가 접수됐을 수 있어요. 접수됐다면 이 계정의 로그인은 이미 끊겼어요.');
    expect(screen.queryByRole('dialog', { name: '다시 로그인해 주세요' })).toBeNull();
    const posts = b.seen.filter((r) => r.path === '/account/deletion');
    expect(posts).toHaveLength(2);
    expect(posts[1].headers['Idempotency-Key']).toBe(posts[0].headers['Idempotency-Key']);
    expect(posts[1].body).toEqual(posts[0].body);
    expect(posts[0].body).toEqual({ confirm: true, successors: [{ groupId: GROUP_ID, userId: TAEO }] });
    expect(b.seen.filter((r) => r.path.endsWith('/succession-preview'))).toHaveLength(1);
    expect(b.source.calls).toBe(1);
    fireEvent.click(within(maybe).getByRole('button', { name: '로그아웃' }));
    await waitFor(() => expect(leftTo).toEqual(['/'])); // web-simple: the dialog said it; then the landing
  });

  it('[R1] leaving the page while a deletion is unanswered: another page’s 401 says it may have been accepted (not a silent failure)', async () => {
    let lost = true;
    const b = setup({ groups: [], handle: (s) => {
      if (lost && s.path === '/account/deletion') { lost = false; b.state.signedIn = false; return 'offline'; }
      return undefined;
    } });
    fireEvent.click(await screen.findByRole('button', { name: '계정 삭제' }));
    fireEvent.click(await screen.findByRole('button', { name: 'Google로 다시 확인하고 삭제' }));
    await confirmIdentity();
    await screen.findByText('응답을 받지 못해 삭제가 접수됐는지 알 수 없어요. 같은 요청을 다시 보내 확인해요.');
    fireEvent.click(screen.getByRole('link', { name: '기기' }));
    const maybe = await screen.findByRole('alertdialog', { name: '계정 삭제가 접수됐을 수 있어요' });
    expect(screen.queryByRole('dialog', { name: '다시 로그인해 주세요' })).toBeNull();
    fireEvent.click(within(maybe).getByRole('button', { name: '로그아웃' }));
    await waitFor(() => expect(leftTo).toEqual(['/']));
    expect(b.source.calls).toBe(1);
  });

  it('[M1] no answer and the server did not take it: the retry repeats the same write and is accepted', async () => {
    let down = true;
    const { seen } = setup({ groups: [], handle: (s) => (down && s.path === '/account/deletion' ? 'offline' : undefined) });
    fireEvent.click(await screen.findByRole('button', { name: '계정 삭제' }));
    fireEvent.click(await screen.findByRole('button', { name: 'Google로 다시 확인하고 삭제' }));
    await confirmIdentity();
    expect(await screen.findByText('응답을 받지 못해 삭제가 접수됐는지 알 수 없어요. 같은 요청을 다시 보내 확인해요.')).toBeTruthy();
    down = false;
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '다시 시도' })); });
    await screen.findByRole('heading', { name: '계정 삭제 진행 상태' });
    const keys = seen.filter((r) => r.path === '/account/deletion').map((r) => r.headers['Idempotency-Key']);
    expect(keys).toHaveLength(2);
    expect(keys[0]).toBe(keys[1]);
  });

  it('[L1] the preview is kept on this page: cancel and start again does not ask again; a membership change does', async () => {
    let joined = false;
    const { seen } = setup({ ...owners, handle: (s) => (joined && s.path === `/groups/${GROUP_ID}`
      ? { body: { group: group('OWNER'), members: [...owners.members, member('66666666-6666-4666-8666-666666666666', '하늘', 'MEMBER')] } } : undefined) });
    const previews = () => seen.filter((r) => r.path.endsWith('/succession-preview')).length;
    fireEvent.click(await screen.findByRole('button', { name: '계정 삭제' }));
    await screen.findByRole('combobox', { name: '우리 가족' });
    fireEvent.click(screen.getByRole('button', { name: '취소' }));
    fireEvent.click(await screen.findByRole('button', { name: '계정 삭제' }));
    await screen.findByRole('combobox', { name: '우리 가족' });
    expect(previews()).toBe(1);
    fireEvent.click(screen.getByRole('button', { name: '취소' }));
    joined = true;
    fireEvent.click(await screen.findByRole('button', { name: '계정 삭제' }));
    await waitFor(() => expect(previews()).toBe(2));
  });
});

describe('W5 account page', () => {
  it('operator and contact as published (user decision 2026-12-01); profile is read-only', async () => {
    setup();
    // Web v2 step 4: help and policies — the operator and contact rows, and links to the public support and policy pages.
    const support = (await screen.findByRole('heading', { name: '도움말과 정책' })).closest('section')!;
    expect(support.textContent).toContain('Larmu');
    expect(within(support).getByRole('link', { name: 'jjyn0215@gmail.com' }).getAttribute('href')).toBe('mailto:jjyn0215@gmail.com');
    expect(within(support).queryByText('출시 전 입력')).toBeNull();
    expect(within(support).getByRole('link', { name: '지원' }).getAttribute('href')).toBe('/support/');
    expect(within(support).getByRole('link', { name: '개인정보처리방침' }).getAttribute('href')).toBe('/privacy/');
    expect(within(support).getByRole('link', { name: '이용약관' }).getAttribute('href')).toBe('/terms/');
    expect(screen.queryByText('읽기 전용')).toBeNull(); // copy-diet §2: no badge says it twice; the values are plain rows
    expect(support.textContent!.match(/[\w.]+@[\w.]+/g)).toEqual(['jjyn0215@gmail.com']); // only the published contact, never the signed-in account's
    expect(screen.getByText('jimin@example.com')).toBeTruthy();
    expect(maskEmail('jimin@example.com')).toBe('ji•••@example.com');
    expect(maskEmail('김@example.com')).toBe('김•••@example.com');
  });

  it('an English screen links to the English public pages, whatever language the profile has (review 3)', async () => {
    const b = backend({});
    window.history.replaceState(null, '', '/account');
    renderApp({ fetcher: b.fetcher, tokenSource: tokens(), lang: 'en' }); // the profile's uiLanguage is 'ko'
    const help = (await screen.findByRole('heading', { name: 'Help & policies' })).closest('section')!;
    expect(within(help).getByRole('link', { name: 'Support' }).getAttribute('href')).toBe('/en/support/');
    expect(within(help).getByRole('link', { name: 'Privacy' }).getAttribute('href')).toBe('/en/privacy/');
    expect(within(help).getByRole('link', { name: 'Terms' }).getAttribute('href')).toBe('/en/terms/');
  });
});
