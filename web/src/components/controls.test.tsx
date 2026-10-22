// @vitest-environment jsdom
import { fireEvent, render, screen, within } from '@testing-library/react';
import { useState } from 'react';
import { describe, expect, it } from 'vitest';
import '../test/dom';
import { Badge } from './Badge';
import { Button, IconButton } from './Button';
import { Switch } from './Switch';
import { Table, type Column } from './Table';

describe('Switch', () => {
  function Harness({ disabled }: { disabled?: boolean }) {
    const [on, setOn] = useState(false);
    return <Switch checked={on} onChange={setOn} label="Morning run on" disabled={disabled} />;
  }

  it('role switch with a name and aria-checked that follows clicks (Enter/Space are native button keys)', () => {
    render(<Harness />);
    const sw = screen.getByRole('switch', { name: 'Morning run on' });
    expect(sw.tagName).toBe('BUTTON');
    expect(sw.getAttribute('type')).toBe('button');
    expect(sw.getAttribute('aria-checked')).toBe('false');
    fireEvent.click(sw);
    expect(sw.getAttribute('aria-checked')).toBe('true');
    fireEvent.click(sw);
    expect(sw.getAttribute('aria-checked')).toBe('false');
  });

  it('disabled does not change', () => {
    render(<Harness disabled />);
    const sw = screen.getByRole('switch');
    fireEvent.click(sw);
    expect(sw.getAttribute('aria-checked')).toBe('false');
  });

  it('can be named by visible text', () => {
    render(<><span id="lbl">Share responses</span><Switch checked onChange={() => {}} labelledBy="lbl" /></>);
    expect(screen.getByRole('switch', { name: 'Share responses' }).getAttribute('aria-checked')).toBe('true');
  });
});

describe('Badge', () => {
  it('text carries the state; the dot or icon is hidden from screen readers', () => {
    render(<><Badge tone="warn">Waiting to sync</Badge><Badge tone="ok" icon="check">Applied</Badge><Badge>Personal</Badge></>);
    const warn = screen.getByText('Waiting to sync').parentElement!;
    expect(warn.className).toBe('badge b-warn');
    expect(warn.querySelector('.dot')?.getAttribute('aria-hidden')).toBe('true');
    expect(screen.getByText('Applied').parentElement!.querySelector('svg')?.getAttribute('aria-hidden')).toBe('true');
    expect(screen.getByText('Personal').parentElement!.querySelector('.dot')).toBeNull();
  });

  it('live badges are status messages', () => {
    render(<Badge tone="danger" live>Not applied</Badge>);
    expect(screen.getByRole('status').textContent).toBe('Not applied');
  });
});

describe('Buttons', () => {
  it('default to type=button; icon buttons need and expose a name', () => {
    render(<><Button>Save</Button><IconButton icon="close" label="Close" /></>);
    expect(screen.getByRole('button', { name: 'Save' }).getAttribute('type')).toBe('button');
    const close = screen.getByRole('button', { name: 'Close' });
    expect(close.querySelector('svg')?.getAttribute('aria-hidden')).toBe('true');
  });
});

interface Row { id: string; time: string; name: string; on: boolean }
const rows: Row[] = [
  { id: 'a', time: '07:00', name: 'Morning run', on: true },
  { id: 'b', time: '09:30', name: 'Lie-in', on: false },
];
const columns: Column<Row>[] = [
  { key: 'time', header: 'Time', cell: (r) => r.time },
  { key: 'name', header: 'Name', rowHeader: true, cell: (r) => r.name },
  { key: 'open', header: 'Open', hideHeader: true, align: 'end', cell: (r) => <button type="button">Open {r.name}</button> },
];

describe('Table', () => {
  it('captioned table with column headers, row headers, and stack labels', () => {
    render(<Table caption="Schedules" columns={columns} rows={rows} rowKey={(r) => r.id} selectedKey="b" isDim={(r) => !r.on} />);
    const table = screen.getByRole('table', { name: 'Schedules' });
    const headers = within(table).getAllByRole('columnheader');
    expect(headers.map((h) => [h.textContent, h.getAttribute('scope')])).toEqual([['Time', 'col'], ['Name', 'col'], ['Open', 'col']]);
    expect(headers[2].querySelector('.sr-only')).not.toBeNull();
    const rowHeader = within(table).getByRole('rowheader', { name: 'Lie-in' });
    expect(rowHeader.getAttribute('scope')).toBe('row');
    const [, first, second] = within(table).getAllByRole('row');
    expect(first.getAttribute('aria-current')).toBeNull();
    expect(second.getAttribute('aria-current')).toBe('true');
    expect(second.className).toBe('sel dim');
    expect(within(first).getAllByRole('cell')[0].dataset.label).toBe('Time');
    expect(within(first).getAllByRole('cell')[1].dataset.label).toBeUndefined();
  });

  it('shows the empty message in one row', () => {
    render(<Table caption="Schedules" columns={columns} rows={[]} rowKey={(r) => r.id} empty="No schedules yet" />);
    const cell = screen.getByRole('cell', { name: 'No schedules yet' });
    expect(cell.getAttribute('colspan')).toBe('3');
  });
});
