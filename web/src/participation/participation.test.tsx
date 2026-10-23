// @vitest-environment jsdom
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import type { Alarm } from '../api';
import { alarm, backend, errorBody, group, GROUP_ID, renderApp, type BackendOptions } from '../test/backend';
import '../test/dom';
import { joinBody } from './participation';

const A2 = 'a2222222-2222-4222-8222-222222222222';

function setup(a: ReturnType<typeof alarm>, o: Partial<BackendOptions> = {}, path = '/schedules') {
  const b = backend({ alarms: [a], groups: [group('MEMBER')], plan: () => [], ...o });
  window.history.replaceState(null, '', path);
  renderApp({ fetcher: b.fetcher });
  return b;
}

describe('W4 participation (PUT /alarms/{id}/participation, D6 CAS)', () => {
  it('body: leaving echoes the rest; joining again starts from no consent and SELF scopes (never a web grant)', () => {
    const consenting = alarm(A2, { groupId: GROUP_ID, optedIn: true, allowRemoteDismiss: true, dismissScope: 'CONSENTED_GROUP', rev: '42' }) as unknown as Alarm;
    expect(joinBody(consenting, false)).toEqual({ optedIn: false, snoozeMinutes: 5, dismissScope: 'CONSENTED_GROUP', snoozeScope: 'SELF_DEVICES',
      allowRemoteDismiss: true, allowRemoteSnooze: false, baseRevision: '1' });
    const left = alarm(A2, { groupId: GROUP_ID, optedIn: false, allowRemoteDismiss: true, dismissScope: 'CONSENTED_GROUP' }) as unknown as Alarm;
    expect(joinBody(left, true)).toMatchObject({ optedIn: true, dismissScope: 'SELF_DEVICES', allowRemoteDismiss: false, allowRemoteSnooze: false });
    const untouched = { ...left, participation: null } as unknown as Alarm;
    expect(joinBody(untouched, true)).toEqual({ optedIn: true, snoozeMinutes: 5, dismissScope: 'SELF_DEVICES', snoozeScope: 'SELF_DEVICES',
      allowRemoteDismiss: false, allowRemoteSnooze: false, baseRevision: '0' });
  });

  it('leaving from the table with a consent on says the consent ended too (same words as the app)', async () => {
    const { seen } = setup(alarm(A2, { title: '가족 아침 식사', groupId: GROUP_ID, optedIn: true, allowRemoteDismiss: true }));
    await screen.findByRole('table');
    await act(async () => { fireEvent.click(screen.getByRole('switch', { name: '가족 아침 식사 내 참여' })); });
    const put = seen.find((r) => r.method === 'PUT')!;
    expect(put.path).toBe(`/alarms/${A2}/participation`);
    expect(put.body).toMatchObject({ optedIn: false, baseRevision: '1' });
    expect(put.headers['X-CSRF-Token']).toBe('csrf-1');
    expect(await screen.findByText('참여를 껐어요 · 원격 받기 허용도 철회했어요')).toBeTruthy();
    expect(screen.getByRole('switch', { name: '가족 아침 식사 내 참여' }).getAttribute('aria-checked')).toBe('false');
  });

  it('a 409 shows the server’s participation and says so; nothing is retried', async () => {
    const server = { alarmId: A2, userId: 'u', optedIn: true, revision: '7', snoozeMinutes: 5, dismissScope: 'SELF_DEVICES', snoozeScope: 'SELF_DEVICES',
      allowRemoteDismiss: false, allowRemoteSnooze: false, dismissConsentEpoch: '1', snoozeConsentEpoch: '1' };
    const { seen } = setup(alarm(A2, { title: '가족 아침 식사', groupId: GROUP_ID, optedIn: false }),
      { handle: (s) => (s.method === 'PUT' ? { status: 409, body: errorBody('REVISION_CONFLICT', { currentRevision: '7', participation: server }) } : undefined) });
    await screen.findByRole('table');
    await act(async () => { fireEvent.click(screen.getByRole('switch', { name: '가족 아침 식사 내 참여' })); });
    expect(await screen.findByText('다른 곳에서 참여가 먼저 바뀌었어요. 지금 상태를 확인하고 다시 바꿔 주세요.')).toBeTruthy();
    expect(screen.getByRole('switch', { name: '가족 아침 식사 내 참여' }).getAttribute('aria-checked')).toBe('true');
    expect(seen.filter((r) => r.method === 'PUT')).toHaveLength(1);
  });

  it('offline: no request', async () => {
    const { seen } = setup(alarm(A2, { title: '가족 아침 식사', groupId: GROUP_ID, optedIn: true }));
    await screen.findByRole('table');
    Object.defineProperty(navigator, 'onLine', { value: false, configurable: true });
    try {
      await act(async () => { fireEvent.click(screen.getByRole('switch', { name: '가족 아침 식사 내 참여' })); });
      expect(await screen.findByText('오프라인에서는 변경할 수 없어요. 연결 후 다시 시도하세요.')).toBeTruthy();
      expect(seen.some((r) => r.method === 'PUT')).toBe(false);
    } finally {
      Object.defineProperty(navigator, 'onLine', { value: true, configurable: true });
    }
  });
});

describe('W4 consent in the peek: read-only, turn off only (D9)', () => {
  it('scopes read-only; an allowed consent has “turn off” → consents/revoke; one not allowed says to turn it on in the app', async () => {
    const { seen } = setup(alarm(A2, { title: '가족 아침 식사', groupId: GROUP_ID, optedIn: true, allowRemoteDismiss: true, dismissScope: 'CONSENTED_GROUP' }),
      {}, `/schedules?peek=${A2}`);
    const peek = await screen.findByRole('region', { name: '일정 사이드 피크' });
    expect(peek.textContent).toContain('해제 범위그룹 전체(동의한 멤버)');
    expect(peek.textContent).toContain('스누즈 범위내 기기만');
    expect(peek.textContent).toContain('받지 않음 · 켜기는 앱에서');
    expect(within(peek).queryByRole('button', { name: '원격 스누즈 받기 허용 끄기' })).toBeNull();
    await act(async () => { fireEvent.click(within(peek).getByRole('button', { name: '원격 해제 받기 허용 끄기' })); });
    const post = seen.find((r) => r.path.endsWith('/consents/revoke'))!;
    expect(post.body).toEqual({ type: 'DISMISS' });
    expect(post.headers['Idempotency-Key']).toBeDefined();
    expect(await screen.findByText('원격 해제 받기를 껐어요 · 대기 중이던 원격 해제도 무효예요 · 내 기기에 알려요')).toBeTruthy();
    await waitFor(() => expect(within(screen.getByRole('region', { name: '일정 사이드 피크' })).queryByRole('button', { name: '원격 해제 받기 허용 끄기' })).toBeNull());
    expect(seen.some((r) => r.method === 'PUT')).toBe(false);
  });
});

describe('[M2] paused group alarm in the peek', () => {
  it('the participation switch stays usable while the alarm is paused', async () => {
    setup(alarm(A2, { title: '가족 아침 식사', groupId: GROUP_ID, optedIn: true, enabled: false }), {}, `/schedules?peek=${A2}`);
    const peek = await screen.findByRole('region', { name: '일정 사이드 피크' });
    expect((within(peek).getByRole('switch', { name: '가족 아침 식사 내 참여' }) as HTMLButtonElement).disabled).toBe(false);
  });

  it('the table follows the same rule: leaving a paused alarm sends the PUT', async () => {
    const { seen } = setup(alarm(A2, { title: '가족 아침 식사', groupId: GROUP_ID, optedIn: true, enabled: false }));
    await screen.findByRole('table');
    await act(async () => { fireEvent.click(screen.getByRole('switch', { name: '가족 아침 식사 내 참여' })); });
    expect(seen.find((r) => r.method === 'PUT')!.body).toMatchObject({ optedIn: false });
  });
});
