// @vitest-environment jsdom
import { fireEvent, screen, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { GROUPS_ONE_COLUMN } from '../groups/GroupsPage';
import { backend, defaultDevices, group, member, renderApp, tokens, USER_ID, type BackendOptions } from '../test/backend';
import { media } from '../test/dom';

/*
 * Web v2 step 4 (design/web-v2 그룹·기기·계정): the group's list beside it or behind “switch group”, inviting before the members,
 * an empty list of alarm devices with its next step, deletion's numbered steps in its own area.
 */
const G2 = '66666666-6666-4666-8666-666666666666';
const MINA = '44444444-4444-4444-8444-444444444444';
const MEMBERS = [member(USER_ID, '지민', 'OWNER'), member(MINA, '민아', 'ADMIN')];

function open(path: string, o: Partial<BackendOptions> = {}) {
  const b = backend({ groups: [group('OWNER'), group('MEMBER', '새벽 스터디', { groupId: G2 })], members: MEMBERS, ...o });
  window.history.replaceState(null, '', path);
  renderApp({ fetcher: b.fetcher, tokenSource: tokens() });
  return b;
}

describe('groups', () => {
  it('narrow: “switch group” by the name opens the list; a choice closes it, keeps focus on the button and shows that group', async () => {
    media.set(GROUPS_ONE_COLUMN, true);
    open('/groups');
    const button = await screen.findByRole('button', { name: '그룹 바꾸기' });
    expect(screen.queryByRole('navigation', { name: '그룹' })).toBeNull();
    expect(button.getAttribute('aria-expanded')).toBe('false');
    fireEvent.click(button);
    const list = screen.getByRole('navigation', { name: '그룹' });
    expect(button.getAttribute('aria-expanded')).toBe('true');
    expect(button.getAttribute('aria-controls')).toBe(list.id);
    button.focus();
    fireEvent.click(within(list).getByRole('button', { name: /새벽 스터디/ }));
    expect(screen.queryByRole('navigation', { name: '그룹' })).toBeNull();
    expect(document.activeElement).toBe(button);
    expect(new URLSearchParams(window.location.search).get('g')).toBe(G2);
    expect(screen.getByRole('heading', { level: 2, name: '새벽 스터디' })).toBeTruthy();
  });

  it('wide: the list sits beside the group, no switch button', async () => {
    open('/groups');
    expect(await screen.findByRole('navigation', { name: '그룹' })).toBeTruthy();
    expect(screen.queryByRole('button', { name: '그룹 바꾸기' })).toBeNull();
  });

  it('members & roles: inviting comes first, its button on the heading’s line; the members after it', async () => {
    open('/groups?tab=members');
    const heading = await screen.findByRole('heading', { name: '초대 링크' });
    const table = await screen.findByRole('table', { name: '멤버와 권한' });
    expect(heading.compareDocumentPosition(table) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(heading.closest('.sec-head')!.contains(screen.getByRole('button', { name: '초대 링크 만들기' }))).toBe(true);
  });
});

describe('devices', () => {
  it('no alarm device yet: the reason and where to get the app, in the alarm devices group', async () => {
    open('/devices', { deviceList: [defaultDevices()[0]!] });
    const empty = await screen.findByText('알람 받는 기기가 아직 없어요. Android 앱에 같은 Google 계정으로 로그인하면 여기에 보여요.');
    const group = empty.closest('section')!;
    expect(within(group).getByRole('heading', { name: '알람 받는 기기' })).toBeTruthy();
    expect(within(group).getByRole('link', { name: '참여 방법 보기' }).getAttribute('href')).toBe('/support/');
    expect(screen.getByRole('table', { name: '웹 브라우저' })).toBeTruthy();
  });
});

describe('account deletion', () => {
  it('its own area after everything else; once started, numbered steps: my groups, then what it does and that it is final', async () => {
    open('/account', { groups: [group('OWNER')] });
    const start = await screen.findByRole('button', { name: '계정 삭제' });
    const area = start.closest('section')!;
    expect(area.classList.contains('danger-zone')).toBe(true);
    expect(area.compareDocumentPosition(screen.getByRole('heading', { name: '도움·정책' })) & Node.DOCUMENT_POSITION_PRECEDING).toBeTruthy();
    fireEvent.click(start);
    await screen.findByRole('combobox', { name: '우리 가족' });
    const steps = area.querySelector('ol.del-steps')!;
    expect(within(steps as HTMLElement).getAllByRole('heading', { level: 3 }).map((h) => h.textContent)).toEqual(['내가 소유한 그룹', '삭제하면']);
    expect(steps.textContent).toContain('삭제한 계정과 계정 데이터는 되돌릴 수 없어요.');
    expect(steps.compareDocumentPosition(within(area).getByRole('button', { name: 'Google로 다시 확인하고 삭제' })) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });
});
