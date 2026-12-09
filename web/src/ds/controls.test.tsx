// @vitest-environment jsdom
import { act, fireEvent, renderHook, screen, waitFor, within } from '@testing-library/react';
import { useState } from 'react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { renderUi } from '../test/dom';
import { Button, IconButton } from './Button';
import { Checkbox, Switch } from './Choice';
import { AlertDialog, Dialog } from './Dialog';
import { TextField } from './Field';
import { Bands, ToastRegion, TOAST_MS, useToasts } from './Feedback';
import { Avatar, GROUP_COLORS, groupColor, LimitRing, Orb } from './Identity';
import { GLASS_IDLE_MS, reducedMotion, REDUCED_CLASS, useGlassIdle } from './motion';
import { DayPicker, Segmented, Tabs, tabPanelProps } from './Segmented';
import { Select } from './Select';
import { StateBlock, Status } from './State';
import './testMatchers';
import { TimeField } from './TimeField';

/* Web v4 V1 (docs/web-v4-plan.md 2.2 C0–C2, C5–C8): keys, roles and states of the v4 components; motion reduced. */

afterEach(() => { vi.useRealTimers(); document.documentElement.classList.remove(REDUCED_CLASS, 'idle'); });

function Time({ start = '06:30', h12 = false }: { start?: string; h12?: boolean }) {
  const [v, setV] = useState(start);
  return <><TimeField label="Time" value={v} onChange={setV} h12={h12} /><output data-testid="v">{v}</output></>;
}
const value = () => screen.getByTestId('v').textContent;

describe('TimeField (spinbuttons)', () => {
  it('↑ ↓ one, PageUp PageDown three hours or ten minutes, Home End; values wrap; the ± buttons are out of the Tab order', () => {
    renderUi(<Time start="23:55" />);
    const [hour, minute] = screen.getAllByRole('spinbutton');
    expect(hour).toHaveAttribute('aria-valuenow', '23');
    expect(hour).toHaveAttribute('aria-label', '시');
    fireEvent.keyDown(hour, { key: 'ArrowUp' }); expect(value()).toBe('00:55');
    fireEvent.keyDown(hour, { key: 'ArrowDown' }); expect(value()).toBe('23:55');
    fireEvent.keyDown(hour, { key: 'PageUp' }); expect(value()).toBe('02:55');
    fireEvent.keyDown(minute, { key: 'PageUp' }); expect(value()).toBe('02:05');
    fireEvent.keyDown(minute, { key: 'PageDown' }); expect(value()).toBe('02:55');
    fireEvent.keyDown(minute, { key: 'Home' }); expect(value()).toBe('02:00');
    fireEvent.keyDown(hour, { key: 'End' }); expect(value()).toBe('23:00');
    const steps = screen.getByRole('group', { name: 'Time' }).querySelectorAll('.step');
    expect([...steps].every((s) => s.getAttribute('tabindex') === '-1' && s.getAttribute('aria-hidden') === 'true')).toBe(true);
    fireEvent.click(steps[2]); // minute +
    expect(value()).toBe('23:05');
  });

  it('typed digits set it; two within 1.2 s make one number, later ones start again; impossible ones are ignored', () => {
    vi.useFakeTimers({ toFake: ['Date'] });
    renderUi(<Time />);
    const [hour, minute] = screen.getAllByRole('spinbutton');
    fireEvent.keyDown(hour, { key: '0' }); fireEvent.keyDown(hour, { key: '7' });
    expect(value()).toBe('07:30');
    vi.advanceTimersByTime(1300);
    fireEvent.keyDown(hour, { key: '9' });
    expect(value()).toBe('09:30');
    fireEvent.keyDown(minute, { key: '4' }); fireEvent.keyDown(minute, { key: '5' });
    expect(value()).toBe('09:45');
    vi.advanceTimersByTime(1300);
    fireEvent.keyDown(hour, { key: '2' }); fireEvent.keyDown(hour, { key: '9' }); // 29 is no hour
    expect(value()).toBe('02:45');
  });

  it('12-hour: the hour reads 1–12 with AM or PM, the pair is a radio group; the value stays 24-hour', () => {
    renderUi(<Time start="00:15" h12 />);
    const hour = screen.getAllByRole('spinbutton')[0];
    expect(hour).toHaveAttribute('aria-valuenow', '12');
    expect(hour).toHaveAttribute('aria-valuemin', '1');
    expect(hour).toHaveAttribute('aria-valuetext', '12 오전');
    const pair = screen.getByRole('radiogroup');
    fireEvent.click(within(pair).getByRole('radio', { name: '오후' }));
    expect(value()).toBe('12:15');
    expect(within(pair).getByRole('radio', { name: '오후' })).toHaveAttribute('aria-checked', 'true');
    fireEvent.keyDown(hour, { key: '1' }); fireEvent.keyDown(hour, { key: '1' });
    expect(value()).toBe('23:15');
    fireEvent.keyDown(pair, { key: 'ArrowLeft' });
    expect(value()).toBe('11:15');
  });
});

describe('Segmented, Tabs, DayPicker', () => {
  it('segments: a radio group; ← → go round and choose at once, Home End; only the chosen one is in the Tab order', () => {
    function S() { const [v, setV] = useState<'a' | 'b' | 'c'>('a'); return <Segmented label="View" value={v} onChange={setV} options={[{ value: 'a', label: 'List' }, { value: 'b', label: 'Week' }, { value: 'c', label: 'Month' }]} />; }
    renderUi(<S />);
    const g = screen.getByRole('radiogroup', { name: 'View' });
    const radios = within(g).getAllByRole('radio');
    expect(radios.map((r) => r.getAttribute('tabindex'))).toEqual(['0', '-1', '-1']);
    fireEvent.keyDown(radios[0], { key: 'ArrowLeft' });
    expect(within(g).getByRole('radio', { name: 'Month' })).toHaveAttribute('aria-checked', 'true');
    fireEvent.keyDown(g, { key: 'ArrowRight' });
    expect(within(g).getByRole('radio', { name: 'List' })).toHaveAttribute('aria-checked', 'true');
    fireEvent.keyDown(g, { key: 'End' });
    expect(within(g).getByRole('radio', { name: 'Month' })).toHaveAttribute('aria-checked', 'true');
    expect(g.querySelector('.ind')).toHaveAttribute('aria-hidden', 'true');
  });

  it('tabs: a tab list tied to its panels; ← → Home End move and choose', () => {
    function T() {
      const [v, setV] = useState<'now' | 'members'>('now');
      return <><Tabs id="g" label="Group" value={v} onChange={setV} tabs={[{ value: 'now', label: 'Now' }, { value: 'members', label: 'Members' }]} /><div {...tabPanelProps('g', v)}>{v}</div></>;
    }
    renderUi(<T />);
    const list = screen.getByRole('tablist', { name: 'Group' });
    fireEvent.keyDown(list, { key: 'ArrowRight' });
    const members = screen.getByRole('tab', { name: 'Members' });
    expect(members).toHaveAttribute('aria-selected', 'true');
    expect(screen.getByRole('tabpanel', { name: 'Members' })).toHaveAttribute('id', members.getAttribute('aria-controls')!);
    fireEvent.keyDown(list, { key: 'Home' });
    expect(screen.getByRole('tab', { name: 'Now' })).toHaveAttribute('aria-selected', 'true');
  });

  it('days: seven toggles from Monday, the full name as each name', () => {
    function D() { const [v, setV] = useState([1, 5]); return <><DayPicker label="Days" value={v} onChange={setV} lang="en" /><output data-testid="v">{v.join(',')}</output></>; }
    renderUi(<D />);
    const days = within(screen.getByRole('group', { name: 'Days' })).getAllByRole('button');
    expect(days.map((d) => d.getAttribute('aria-label'))).toEqual(['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday']);
    expect(days[0]).toHaveAttribute('aria-pressed', 'true');
    fireEvent.click(days[2]);
    expect(value()).toBe('1,3,5');
    fireEvent.click(days[0]);
    expect(value()).toBe('3,5');
  });
});

describe('controls', () => {
  it('switch, checkbox (indeterminate), a field with its help and error read with it', () => {
    function C() { const [on, setOn] = useState(false); return <Switch checked={on} onChange={setOn} label="Rings here" />; }
    renderUi(<><C /><Checkbox checked={false} indeterminate onChange={() => {}}>Some</Checkbox><TextField label="Name" help="Up to 40" error="Write a name" /></>);
    const sw = screen.getByRole('switch', { name: 'Rings here' });
    fireEvent.click(sw);
    expect(sw).toHaveAttribute('aria-checked', 'true');
    expect((screen.getByRole('checkbox', { name: 'Some' }) as HTMLInputElement).indeterminate).toBe(true);
    const input = screen.getByRole('textbox', { name: 'Name' });
    expect(input).toHaveAttribute('aria-invalid', 'true');
    const described = input.getAttribute('aria-describedby')!.split(' ').map((id) => document.getElementById(id)!.textContent);
    expect(described).toEqual(['Write a name', 'Up to 40']);
  });

  it('a loading button says busy and ignores presses; an icon button has its name and shows it as a tip on hover, gone on Escape', () => {
    const onClick = vi.fn();
    renderUi(<><Button loading onClick={onClick}>Save</Button><IconButton icon="sun" label="Theme" /></>);
    const save = screen.getByRole('button', { name: 'Save' });
    expect(save).toHaveAttribute('aria-busy', 'true');
    fireEvent.click(save);
    expect(onClick).not.toHaveBeenCalled();
    const icon = screen.getByRole('button', { name: 'Theme' });
    fireEvent.pointerEnter(icon, { pointerType: 'mouse' });
    const tip = document.querySelector('#tip-root .tip')!;
    expect(tip).toHaveTextContent('Theme');
    expect(tip).toHaveAttribute('aria-hidden', 'true'); // the button already has the name
    fireEvent.keyDown(document, { key: 'Escape' });
    expect(document.querySelector('#tip-root .tip')).toBeNull();
  });
});

describe('dialogs, toasts, bands, states', () => {
  it('dialog: modal and named; Escape and the scrim close it; focus back to what opened it; alert dialog: cancel first', async () => {
    function D() {
      const [open, setOpen] = useState(false);
      const [alert, setAlert] = useState(false);
      return (
        <>
          <button type="button" onClick={() => setOpen(true)}>Open</button>
          <button type="button" onClick={() => setAlert(true)}>Leave</button>
          <Dialog open={open} onClose={() => setOpen(false)} title="Change zone?" description="Alarms keep their time." actions={<button type="button">OK</button>} />
          <AlertDialog open={alert} title="Leave group?" confirmLabel="Leave" cancelLabel="Cancel" danger onConfirm={() => setAlert(false)} onCancel={() => setAlert(false)} />
        </>
      );
    }
    renderUi(<D />);
    const opener = screen.getByRole('button', { name: 'Open' });
    opener.focus();
    fireEvent.click(opener);
    const dlg = screen.getByRole('dialog', { name: 'Change zone?' });
    expect(dlg).toHaveAttribute('aria-modal', 'true');
    expect(dlg).toHaveAttribute('aria-describedby', screen.getByText('Alarms keep their time.').id);
    expect(dlg.contains(document.activeElement)).toBe(true);
    fireEvent.keyDown(document, { key: 'Escape' });
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
    expect(document.activeElement).toBe(opener);
    const leave = screen.getByRole('button', { name: 'Leave' });
    leave.focus();
    fireEvent.click(leave);
    const alert = screen.getByRole('alertdialog', { name: 'Leave group?' });
    expect(document.activeElement).toBe(within(alert).getByRole('button', { name: 'Cancel' }));
    expect(within(alert).getAllByRole('button').map((b) => b.textContent)).toEqual(['Cancel', 'Leave']);
    expect(within(alert).getByRole('button', { name: 'Leave' })).toHaveClass('danger');
    fireEvent.click(document.querySelector('.dlg-layer > .scrim')!);
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect(document.activeElement).toBe(leave);
  });

  it('toast: in a polite live region, one action and a close button; it goes after --dur-toast, not while hovered', () => {
    vi.useFakeTimers();
    const undo = vi.fn();
    const { result } = renderHook(() => useToasts());
    const view = renderUi(<ToastRegion items={result.current.items} onDismiss={result.current.dismiss} />);
    act(() => { result.current.show('Deleted', { label: 'Undo', run: undo }); });
    view.rerender(<ToastRegion items={result.current.items} onDismiss={result.current.dismiss} />);
    const region = document.querySelector('.toast-region')!;
    expect(region).toHaveAttribute('aria-live', 'polite');
    const toast = region.querySelector('.toast') as HTMLElement;
    fireEvent.pointerEnter(toast);
    act(() => { vi.advanceTimersByTime(TOAST_MS + 100); });
    view.rerender(<ToastRegion items={result.current.items} onDismiss={result.current.dismiss} />);
    expect(result.current.items).toHaveLength(1);
    fireEvent.pointerLeave(toast);
    act(() => { vi.advanceTimersByTime(TOAST_MS + 100); });
    expect(result.current.items).toHaveLength(0);
    act(() => { result.current.show('Deleted', { label: 'Undo', run: undo }); });
    view.rerender(<ToastRegion items={result.current.items} onDismiss={result.current.dismiss} />);
    fireEvent.click(screen.getByRole('button', { name: 'Undo' }));
    expect(undo).toHaveBeenCalled();
    expect(result.current.items).toHaveLength(0);
    expect(TOAST_MS).toBe(6000);
  });

  it('toast: focus inside holds it even when the pointer leaves, the pointer holds it when focus leaves; it goes only when neither is there', () => {
    vi.useFakeTimers();
    const { result } = renderHook(() => useToasts());
    const view = renderUi(<ToastRegion items={result.current.items} onDismiss={result.current.dismiss} />);
    const again = () => view.rerender(<ToastRegion items={result.current.items} onDismiss={result.current.dismiss} />);
    const wait = () => { act(() => { vi.advanceTimersByTime(TOAST_MS + 100); }); again(); };
    act(() => { result.current.show('Deleted', { label: 'Undo', run: () => {} }); });
    again();
    const toast = document.querySelector('.toast') as HTMLElement;
    const undo = screen.getByRole('button', { name: 'Undo' });
    // focus in, the pointer passes over and leaves: still held
    fireEvent.focus(undo);
    fireEvent.pointerEnter(toast);
    fireEvent.pointerLeave(toast);
    wait();
    expect(result.current.items).toHaveLength(1);
    // the pointer comes back, focus leaves the toast: still held by the pointer
    fireEvent.pointerEnter(toast);
    fireEvent.blur(undo, { relatedTarget: document.body });
    wait();
    expect(result.current.items).toHaveLength(1);
    // focus moving inside it (undo → close) is no leaving
    fireEvent.focus(undo);
    fireEvent.blur(undo, { relatedTarget: screen.getByRole('button', { name: '닫기' }) });
    fireEvent.pointerLeave(toast);
    wait();
    expect(result.current.items).toHaveLength(1);
    // neither: the time runs again and it goes
    fireEvent.blur(screen.getByRole('button', { name: '닫기' }), { relatedTarget: document.body });
    wait();
    expect(result.current.items).toHaveLength(0);
  });

  it('bands: one at a time (the first), in a status region or an alert when urgent; states and status with words', () => {
    renderUi(<><Bands items={[{ id: 'a', tone: 'req', icon: 'alert', text: 'Allow notifications', urgent: true }, { id: 'b', tone: 'aux', icon: 'bell', text: 'One missed' }]} />
      <StateBlock kind="error" title="Couldn’t load" onRetry={() => {}} /><StateBlock kind="loading" /><Status tone="ok">Rings</Status></>);
    expect(screen.getAllByRole('alert')[0]).toHaveTextContent('Allow notifications');
    expect(screen.queryByText('One missed')).toBeNull();
    expect(document.querySelector('.band-wrap')).toHaveAttribute('data-open', 'true');
    expect(screen.getByRole('button', { name: '다시 시도' })).toBeInTheDocument();
    expect(screen.getByRole('status')).toHaveAttribute('aria-busy', 'true');
    expect(screen.getByText('Rings').closest('.status')?.querySelector('svg')).not.toBeNull(); // an icon and words, not colour alone
  });
});

describe('identity', () => {
  it('group colours by the stored number (0–5, from the ID when there is none) through the tokens; personal is a ring', () => {
    expect(GROUP_COLORS).toEqual(['coral', 'violet', 'teal', 'amber', 'rose', 'blue']);
    expect(groupColor(3, 'x')).toBe('amber');
    expect(groupColor(null, '00000000-0000-4000-8000-00000000abcd')).toBe('violet'); // tokens.json orb.examples: index 1
    expect(groupColor(9, '00000000-0000-4000-8000-00000000ABCD')).toBe('violet');
    const { container } = renderUi(<><Orb color={5} groupId="g" /><Orb personal /><Avatar name="정하늘" color={2} groupId="g" /><LimitRing used={3} max={3} label="Web sign-ins" /></>);
    const [orb, me] = container.querySelectorAll<HTMLElement>('.orb');
    expect(orb.style.getPropertyValue('--orb')).toBe('var(--b2-group-blue)');
    expect(orb.style.getPropertyValue('--orb-hi')).toBe('var(--b2-group-blue-hi)');
    expect(me).toHaveClass('o-me');
    const av = container.querySelector<HTMLElement>('.av')!;
    expect(av).toHaveTextContent('정');
    expect(av.style.getPropertyValue('--orb')).toBe('var(--b2-group-teal)');
    expect(screen.getByRole('img', { name: 'Web sign-ins 3/3' })).toHaveClass('full');
  });
});

describe('motion', () => {
  it('reduced motion: the system setting or .reduce-motion on <html>; a closing layer leaves no copy then', async () => {
    expect(reducedMotion()).toBe(false);
    document.documentElement.classList.add(REDUCED_CLASS);
    expect(reducedMotion()).toBe(true);
    // jsdom has no animations: give every element one exit animation so the copy would be kept.
    const proto = HTMLElement.prototype as unknown as { getAnimations?: unknown };
    const had = proto.getAnimations;
    proto.getAnimations = () => [{ effect: { getComputedTiming: () => ({ endTime: 180 }) } }];
    const run = async (reduced: boolean) => {
      document.documentElement.classList.toggle(REDUCED_CLASS, reduced);
      const view = renderUi(<Select label="G" value="a" options={[{ value: 'a', label: 'A' }, { value: 'b', label: 'B' }]} onChange={() => {}} />);
      fireEvent.click(screen.getByRole('button', { name: 'G A' }));
      fireEvent.keyDown(screen.getByRole('listbox'), { key: 'Escape' });
      await Promise.resolve();
      const ghost = document.querySelector('#pop-root .exit-ghost');
      view.unmount();
      document.querySelectorAll('#pop-root .exit-ghost').forEach((g) => g.remove());
      return ghost;
    };
    try {
      expect(await run(true)).toBeNull();
      const ghost = await run(false);
      expect(ghost).toHaveAttribute('data-state', 'closing');
      expect(ghost).toHaveAttribute('aria-hidden', 'true');
    } finally {
      if (had) proto.getAnimations = had; else delete proto.getAnimations;
    }
  });

  it('glass blurs only when still: .idle on <html> after the idle time, gone on input', () => {
    vi.useFakeTimers();
    renderHook(() => useGlassIdle());
    const root = document.documentElement;
    expect(root).not.toHaveClass('idle');
    act(() => { vi.advanceTimersByTime(GLASS_IDLE_MS); });
    expect(root).toHaveClass('idle');
    fireEvent.keyDown(window, { key: 'a' });
    expect(root).not.toHaveClass('idle');
    act(() => { vi.advanceTimersByTime(GLASS_IDLE_MS); });
    expect(root).toHaveClass('idle');
  });
});
