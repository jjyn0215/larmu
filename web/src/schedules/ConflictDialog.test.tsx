// @vitest-environment jsdom
import { fireEvent, screen, within } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import fixture from '../../../shared/fixtures/merge.json';
import { alarm } from '../test/backend';
import { renderUi } from '../test/dom';
import { ConflictDialog, type Conflict } from './ConflictDialog';
import type { Content } from './content';
import { makeFormats } from './format';
import { translate } from '../i18n/strings';

const A = 'a1111111-1111-4111-8111-111111111111';
const DEFAULTS: Content = { title: 'Wake', localTime: '07:00', weekdays: 127, zoneId: 'Asia/Seoul', startDate: '2026-10-20', endDate: null, enabled: true };

describe('[H1] 409 dialog with an invalid default combination (merge.json invalid-default-needs-a-choice)', () => {
  const c = (fixture as unknown as { cases: { name: string; base: Record<string, string>; mine: Record<string, string>; latest: Record<string, string> }[] }).cases
    .find((x) => x.name === 'invalid-default-needs-a-choice')!;
  const base: Content = { ...DEFAULTS, endDate: c.base.endDate };
  const mine: Content = { ...base, startDate: c.mine.startDate };
  const latestContent: Content = { ...base, endDate: c.latest.endDate };
  const latest = alarm(A, { rev: '43' }) as unknown as Conflict['latest'];
  latest.definition.schedule = { ...latest.definition.schedule, localTime: '07:00', weekdays: 127, startDate: latestContent.startDate, endDate: latestContent.endDate, enabled: true };
  latest.definition.title = 'Wake';
  const conflict: Conflict = { alarmId: A, base, baseRevision: '42', mine, latest };
  const f = makeFormats((k, p) => translate('ko', k, p), 'ko', { formatLocale: 'ko-KR', displayZoneId: 'Asia/Seoul', hourCycle: 'H23' });

  it('asks for both fields, cannot save the default, saves once a valid pick is made; “edit again” hands back nothing new', () => {
    const onApply = vi.fn();
    const onReedit = vi.fn();
    renderUi(<ConflictDialog conflict={conflict} f={f} online saving={false} onApply={onApply} onKeepLatest={() => {}} onReedit={onReedit} />);
    const dialog = screen.getByRole('alertdialog');
    expect(within(dialog).getByRole('radiogroup', { name: '반복' })).toBeTruthy();
    const start = within(dialog).getByRole('radiogroup', { name: '시작일' });
    expect(within(dialog).getByRole('alert').textContent).toBe('이 조합으로는 저장할 수 없어요. 다르게 골라 주세요.');
    const apply = within(dialog).getAllByRole('button').find((b) => b.textContent?.startsWith('고른 대로 저장'))!;
    expect((apply as HTMLButtonElement).disabled).toBe(true);
    fireEvent.click(within(start).getByRole('radio', { name: /님 변경|최신 변경/ }));
    expect(within(dialog).queryByRole('alert')).toBeNull();
    fireEvent.click(apply);
    expect(onApply).toHaveBeenCalledWith({ ...base, endDate: c.latest.endDate });
    fireEvent.click(within(dialog).getByRole('button', { name: '다시 편집' }));
    expect(onReedit).toHaveBeenCalledWith();
  });
});
