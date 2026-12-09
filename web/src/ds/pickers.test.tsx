// @vitest-environment jsdom
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { useState } from 'react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { renderUi } from '../test/dom';
import './testMatchers';
import { DatePicker } from './DatePicker';
import { Menu } from './Menu';
import { MIN_POPOVER, popoverSpot } from './Overlay';
import { matches, Select, ZoneCombobox, type Option } from './Select';
import { SoundPicker } from './SoundPicker';

/*
 * Web v4 V1 (docs/web-v4-plan.md 2.2 C3–C4): the pickers' keys as in design/web-v4/README “키보드”, the popover from 600 px and
 * the modal bottom sheet under it (U4: inert page, Tab kept inside, Escape and the scrim close it, focus back on the button).
 */
const width = (w: number) => { Object.defineProperty(window, 'innerWidth', { value: w, configurable: true }); };
afterEach(() => width(1024));

const GROUPS: Option[] = [
  { value: 'me', label: 'Personal' }, { value: 'g1', label: 'Home' }, { value: 'g2', label: 'Hikers', sub: '3' },
  { value: 'g3', label: 'Study' }, { value: 'g4', label: 'Holiday', disabled: true }, { value: 'g5', label: 'Hall' },
];

function Picker({ onChange = () => {}, start = 'g1' }: { onChange?: (v: string) => void; start?: string }) {
  const [v, setV] = useState(start);
  return (
    <>
      <button type="button">before</button>
      <Select label="Group" value={v} options={GROUPS} onChange={(x) => { setV(x); onChange(x); }} />
      <button type="button">after</button>
    </>
  );
}
const pickButton = () => screen.getByRole('button', { name: /^Group / });
const active = () => document.getElementById(screen.getByRole('listbox').getAttribute('aria-activedescendant')!)!;

describe('popover placement', () => {
  it('under its button when it fits, else above; neither: the roomier side, shortened; too little either way: pulled inside the window', () => {
    expect(popoverSpot({ top: 100, bottom: 144 }, 300, 900)).toEqual({ top: 148, height: 300, up: false });
    expect(popoverSpot({ top: 700, bottom: 744 }, 300, 900)).toEqual({ top: 396, height: 300, up: true });
    // a 400 px window, the button in the middle: 176 px below, 164 above
    expect(popoverSpot({ top: 176, bottom: 212 }, 500, 400)).toEqual({ top: 216, height: 176, up: false });
    expect(popoverSpot({ top: 200, bottom: 236 }, 500, 400)).toEqual({ top: 8, height: 188, up: true });
    // a 300 px window: neither side has MIN_POPOVER; inside the window over the button, as tall as it allows
    const pulled = popoverSpot({ top: 130, bottom: 166 }, 500, 300);
    expect(MIN_POPOVER).toBe(160);
    expect(pulled).toEqual({ top: 8, height: 284, up: false });
    expect(popoverSpot({ top: 130, bottom: 166 }, 200, 300)).toEqual({ top: 92, height: 200, up: false });
  });
});

describe('Select (listbox)', () => {
  it('closed: ↓ opens it on the chosen option, focus in the list; the button says it is expanded', () => {
    renderUi(<Picker />);
    const b = pickButton();
    expect(screen.getByRole('button', { name: 'Group Home' })).toBe(b); // the label, then the value
    expect(b).toHaveAttribute('aria-haspopup', 'listbox');
    expect(b).toHaveAttribute('aria-expanded', 'false');
    b.focus();
    fireEvent.keyDown(b, { key: 'ArrowDown' });
    const list = screen.getByRole('listbox', { name: 'Group' });
    expect(b).toHaveAttribute('aria-expanded', 'true');
    expect(b).toHaveAttribute('aria-controls', list.id);
    expect(document.activeElement).toBe(list);
    expect(active()).toHaveTextContent('Home');
    expect(within(list).getByRole('option', { name: /Home/ })).toHaveAttribute('aria-selected', 'true');
    expect(list.closest('.pop')).not.toBeNull(); // 1024 wide: a popover
  });

  it('open: ↑ ↓ move past disabled ones and stop at the ends, Home End, PageUp PageDown, a letter goes to the next match', () => {
    renderUi(<Picker />);
    fireEvent.click(pickButton());
    const list = screen.getByRole('listbox');
    const key = (k: string) => fireEvent.keyDown(list, { key: k });
    key('ArrowDown'); expect(active()).toHaveTextContent('Hikers');
    key('ArrowDown'); key('ArrowDown'); expect(active()).toHaveTextContent('Hall'); // Holiday is disabled
    key('ArrowDown'); expect(active()).toHaveTextContent('Hall');
    key('Home'); expect(active()).toHaveTextContent('Personal');
    key('End'); expect(active()).toHaveTextContent('Hall');
    key('PageUp'); expect(active()).toHaveTextContent('Personal');
    key('PageDown'); expect(active()).toHaveTextContent('Hall');
    key('h'); expect(active()).toHaveTextContent('Home'); // next starting with h after Hall: round to Home
    key('h'); expect(active()).toHaveTextContent('Hikers');
  });

  it('Enter or Space choose and close, focus back on the button; Escape closes without choosing', () => {
    const onChange = vi.fn();
    renderUi(<Picker onChange={onChange} />);
    fireEvent.click(pickButton());
    fireEvent.keyDown(screen.getByRole('listbox'), { key: 'ArrowDown' });
    fireEvent.keyDown(screen.getByRole('listbox'), { key: 'Enter' });
    expect(onChange).toHaveBeenCalledWith('g2');
    expect(screen.queryByRole('listbox')).toBeNull();
    expect(document.activeElement).toBe(pickButton());
    expect(pickButton()).toHaveTextContent('Hikers');
    expect(screen.getByRole('button', { name: 'Group Hikers' })).toBe(pickButton()); // closed, its name still says what it holds
    fireEvent.keyDown(pickButton(), { key: 'ArrowUp' });
    fireEvent.keyDown(screen.getByRole('listbox'), { key: 'ArrowDown' });
    fireEvent.keyDown(screen.getByRole('listbox'), { key: 'Escape' });
    expect(screen.queryByRole('listbox')).toBeNull();
    expect(document.activeElement).toBe(pickButton());
    expect(onChange).toHaveBeenCalledTimes(1);
    fireEvent.click(pickButton());
    fireEvent.keyDown(screen.getByRole('listbox'), { key: ' ' });
    expect(screen.queryByRole('listbox')).toBeNull();
    expect(onChange).toHaveBeenCalledTimes(1); // the same option again is no change
  });

  it('popover: Tab closes it and goes on from the button; a press outside closes it and leaves focus there; a disabled option is not chosen', () => {
    const onChange = vi.fn();
    renderUi(<Picker onChange={onChange} />);
    fireEvent.click(pickButton());
    fireEvent.click(screen.getByRole('option', { name: /Holiday/ }));
    expect(onChange).not.toHaveBeenCalled();
    fireEvent.keyDown(screen.getByRole('listbox'), { key: 'Tab' });
    expect(screen.queryByRole('listbox')).toBeNull();
    expect(document.activeElement).toBe(pickButton()); // the browser's Tab then moves on from here
    fireEvent.click(pickButton());
    const after = screen.getByRole('button', { name: 'after' });
    fireEvent.pointerDown(after);
    after.focus();
    expect(screen.queryByRole('listbox')).toBeNull();
    expect(document.activeElement).toBe(after);
  });

  it('under 600 px: a modal bottom sheet — titled dialog, page inert, Tab and Shift+Tab kept inside, Escape, the scrim and close give focus back', () => {
    width(390);
    const { container } = renderUi(<Picker />);
    fireEvent.click(pickButton());
    const sheet = screen.getByRole('dialog', { name: 'Group' });
    expect(sheet).toHaveAttribute('aria-modal', 'true');
    expect(sheet).toHaveClass('bsheet');
    const list = within(sheet).getByRole('listbox');
    expect(document.activeElement).toBe(list);
    expect(container.closest('[inert]')).not.toBeNull(); // the page behind
    const close = within(sheet).getByRole('button', { name: '닫기' });
    fireEvent.keyDown(list, { key: 'Tab' });
    expect(document.activeElement).toBe(close);
    fireEvent.keyDown(close, { key: 'Tab', shiftKey: true });
    expect(document.activeElement).toBe(list);
    fireEvent.keyDown(list, { key: 'Escape' });
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(document.activeElement).toBe(pickButton());
    expect(container.closest('[inert]')).toBeNull();
    fireEvent.click(pickButton());
    fireEvent.click(document.querySelector('.sheet-layer > .scrim')!);
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(document.activeElement).toBe(pickButton());
    fireEvent.click(pickButton());
    fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: '닫기' }));
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(document.activeElement).toBe(pickButton());
  });

  it('a new width that changes popover for sheet closes it, focus back on the button', () => {
    renderUi(<Picker />);
    fireEvent.click(pickButton());
    expect(screen.getByRole('listbox').closest('.pop')).not.toBeNull();
    width(390);
    act(() => { window.dispatchEvent(new Event('resize')); });
    expect(screen.queryByRole('listbox')).toBeNull();
    expect(document.activeElement).toBe(pickButton());
  });
});

const ZONES: Option[] = [
  { value: 'Asia/Seoul', label: '서울', sub: 'UTC+9', keywords: 'seoul korea' }, { value: 'Asia/Tokyo', label: '도쿄', sub: 'UTC+9', keywords: 'tokyo japan' },
  { value: 'Asia/Kolkata', label: '뉴델리', sub: 'UTC+5:30', keywords: 'new delhi india' }, { value: 'Europe/London', label: '런던', sub: 'UTC+0', keywords: 'london' },
];

describe('ZoneCombobox', () => {
  it('finds by name, English name and UTC; every word must match', () => {
    expect(matches(ZONES, 'tok').map((i) => ZONES[i].label)).toEqual(['도쿄']);
    expect(matches(ZONES, 'utc+5:30')).toEqual([2]);
    expect(matches(ZONES, 'utc+9 korea')).toEqual([0]);
    expect(matches(ZONES, '  ')).toEqual([0, 1, 2, 3]);
  });

  it('opens with focus in its search field; typing filters, ↓ and Enter choose, nothing found is said; Escape closes', () => {
    const onChange = vi.fn();
    function Z() { const [v, setV] = useState('Asia/Seoul'); return <ZoneCombobox label="Time zone" value={v} options={ZONES} onChange={(x) => { setV(x); onChange(x); }} searchLabel="City, country or UTC" emptyText="No matching time zone." />; }
    renderUi(<Z />);
    const b = screen.getByRole('button', { name: 'Time zone 서울 UTC+9' });
    expect(b).toHaveTextContent('서울');
    fireEvent.click(b);
    const input = screen.getByRole('combobox', { name: 'City, country or UTC' });
    expect(document.activeElement).toBe(input);
    fireEvent.change(input, { target: { value: 'japan' } });
    expect(within(screen.getByRole('listbox')).getAllByRole('option').map((o) => o.textContent)).toEqual(['도쿄UTC+9']);
    expect(input.getAttribute('aria-activedescendant')).toBe(screen.getByRole('option').id);
    fireEvent.keyDown(input, { key: 'Enter' });
    expect(onChange).toHaveBeenCalledWith('Asia/Tokyo');
    expect(document.activeElement).toBe(b);
    fireEvent.click(b);
    const again = screen.getByRole('combobox');
    fireEvent.change(again, { target: { value: 'nowhere' } });
    expect(screen.getByRole('status')).toHaveTextContent('No matching time zone.');
    fireEvent.change(again, { target: { value: '' } });
    fireEvent.keyDown(again, { key: 'ArrowDown' });
    fireEvent.keyDown(again, { key: 'ArrowDown' });
    fireEvent.keyDown(again, { key: 'Escape' });
    expect(screen.queryByRole('combobox')).toBeNull();
    expect(onChange).toHaveBeenCalledTimes(1);
  });
});

describe('Menu', () => {
  const items = (run: (n: string) => void) => [
    { label: 'Edit', onSelect: () => run('edit') }, { label: 'Copy link', onSelect: () => run('copy') },
    { label: 'Leave group', danger: true, separated: true, onSelect: () => run('leave') },
  ];
  it('↓ opens on the first item, ↑ on the last; ↑ ↓ go round, Home End, a letter; Enter runs it, closes, focus back', async () => {
    const run = vi.fn();
    renderUi(<Menu label="More" items={items(run)} />);
    const b = screen.getByRole('button', { name: 'More' });
    expect(b).toHaveAttribute('aria-haspopup', 'menu');
    fireEvent.keyDown(b, { key: 'ArrowUp' });
    const menu = screen.getByRole('menu', { name: 'More' });
    await waitFor(() => expect(document.activeElement).toHaveTextContent('Leave group'));
    expect(within(menu).getByRole('separator')).toBeInTheDocument();
    fireEvent.keyDown(menu, { key: 'ArrowDown' });
    expect(document.activeElement).toHaveTextContent('Edit');
    fireEvent.keyDown(menu, { key: 'ArrowUp' });
    expect(document.activeElement).toHaveTextContent('Leave group');
    fireEvent.keyDown(menu, { key: 'Home' });
    expect(document.activeElement).toHaveTextContent('Edit');
    fireEvent.keyDown(menu, { key: 'End' });
    expect(document.activeElement).toHaveTextContent('Leave group');
    fireEvent.keyDown(menu, { key: 'c' });
    expect(document.activeElement).toHaveTextContent('Copy link');
    fireEvent.click(document.activeElement!);
    expect(run).toHaveBeenCalledWith('copy');
    expect(screen.queryByRole('menu')).toBeNull();
    expect(document.activeElement).toBe(b);
    fireEvent.keyDown(b, { key: 'ArrowDown' });
    await waitFor(() => expect(document.activeElement).toHaveTextContent('Edit'));
    fireEvent.keyDown(screen.getByRole('menu'), { key: 'Escape' });
    expect(screen.queryByRole('menu')).toBeNull();
    expect(document.activeElement).toBe(b);
  });
});

describe('SoundPicker', () => {
  it('a radio group with previews: the choice is kept at once, ↓ moves it, a preview toggles, Tab stays inside, Done closes', async () => {
    const onChange = vi.fn();
    const preview = vi.fn(async () => true);
    const stop = vi.fn();
    function S() { const [v, setV] = useState('bell'); return <SoundPicker label="Sound" value={v} onChange={(x) => { setV(x); onChange(x); }} options={[{ value: 'bell', label: 'Bell' }, { value: 'dawn', label: 'Dawn' }]} preview={preview} stop={stop} />; }
    renderUi(<S />);
    const b = screen.getByRole('button', { name: 'Sound Bell' });
    expect(b).toHaveAttribute('aria-haspopup', 'dialog');
    fireEvent.click(b);
    const pop = screen.getByRole('dialog', { name: 'Sound' });
    const group = within(pop).getByRole('radiogroup', { name: 'Sound' });
    expect(document.activeElement).toBe(within(group).getByRole('radio', { name: 'Bell' }));
    fireEvent.keyDown(document.activeElement!, { key: 'ArrowDown' });
    expect(onChange).toHaveBeenCalledWith('dawn');
    await waitFor(() => expect(document.activeElement).toBe(within(group).getByRole('radio', { name: 'Dawn' })));
    const play = within(pop).getByRole('button', { name: 'Dawn 미리 듣기' });
    fireEvent.click(play);
    expect(preview).toHaveBeenCalledWith('dawn');
    expect(play).toHaveAttribute('aria-pressed', 'true');
    fireEvent.click(play);
    expect(play).toHaveAttribute('aria-pressed', 'false');
    const done = within(pop).getByRole('button', { name: '완료' });
    done.focus();
    fireEvent.keyDown(done, { key: 'Tab' });
    expect(pop.contains(document.activeElement)).toBe(true); // kept inside (the popover too)
    fireEvent.click(done);
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(document.activeElement).toBe(b);
    expect(stop).toHaveBeenCalled();
  });
});

describe('DatePicker', () => {
  function D({ onChange = () => {} }: { onChange?: (v: string) => void }) {
    const [v, setV] = useState('2026-12-12');
    return <DatePicker label="Date" value={v} onChange={(x) => { setV(x); onChange(x); }} min="2026-12-10" today="2026-12-10" />;
  }
  const focused = () => document.activeElement as HTMLElement;
  it('opens on the chosen day; ← → a day, ↑ ↓ a week, PageUp PageDown a month, Home End the week; past days are not chosen; Enter chooses', async () => {
    const onChange = vi.fn();
    renderUi(<D onChange={onChange} />);
    const b = screen.getByRole('button', { name: /^Date 12/ });
    fireEvent.click(b);
    const grid = screen.getByRole('grid');
    await waitFor(() => expect(focused()).toHaveAttribute('aria-selected', 'true'));
    expect(focused()).toHaveTextContent('12');
    const key = async (k: string, day: string) => { fireEvent.keyDown(focused(), { key: k }); await waitFor(() => expect(focused()).toHaveTextContent(new RegExp(`^${day}$`))); };
    await key('ArrowRight', '13');
    await key('ArrowDown', '20');
    await key('ArrowUp', '13');
    await key('Home', '7'); // Monday 7 December 2026
    await key('End', '13');
    await key('PageDown', '13'); // January
    expect(screen.getByRole('heading', { level: 3 })).toHaveTextContent(/2027/);
    await key('PageUp', '13');
    await key('Home', '7');
    expect(focused()).toHaveAttribute('aria-disabled', 'true');
    fireEvent.click(focused());
    expect(onChange).not.toHaveBeenCalled();
    await key('ArrowRight', '8');
    await key('ArrowRight', '9');
    await key('ArrowRight', '10');
    expect(focused()).toHaveAttribute('aria-current', 'date');
    fireEvent.click(focused());
    expect(onChange).toHaveBeenCalledWith('2026-12-10');
    expect(screen.queryByRole('grid')).toBeNull();
    expect(document.activeElement).toBe(b);
    expect(grid.isConnected).toBe(false);
  });

  it('Escape closes without choosing; the month buttons move the view', async () => {
    renderUi(<D />);
    fireEvent.click(screen.getByRole('button', { name: /^Date / }));
    fireEvent.click(screen.getByRole('button', { name: '다음 달' }));
    expect(screen.getByRole('heading', { level: 3 })).toHaveTextContent(/2027/);
    fireEvent.click(screen.getByRole('button', { name: '이전 달' }));
    expect(screen.getByRole('heading', { level: 3 })).toHaveTextContent(/2026/);
    fireEvent.keyDown(screen.getByRole('grid'), { key: 'Escape' });
    expect(screen.queryByRole('grid')).toBeNull();
    expect(document.activeElement).toBe(screen.getByRole('button', { name: /^Date / }));
  });
});
