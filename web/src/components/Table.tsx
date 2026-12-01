import { useEffect, useId, useRef, useState, type Key, type ReactNode } from 'react';

export interface Column<R> {
  key: string;
  /** Header text; also the label shown before each value when the table turns into cards (≤768px). */
  header: string;
  /** After the header text, not in the narrow card's label (an “ⓘ”). */
  headerAddon?: ReactNode;
  /** Header only for screen readers (e.g. the “open” button column). */
  hideHeader?: boolean;
  align?: 'start' | 'end';
  /** This column names the row (`th scope="row"`), e.g. the alarm name. */
  rowHeader?: boolean;
  cell(row: R): ReactNode;
  className?: string;
}

export interface TableProps<R> {
  /** What the table lists; visually hidden unless `showCaption`. */
  caption: string;
  showCaption?: boolean;
  columns: readonly Column<R>[];
  rows: readonly R[];
  rowKey(row: R): Key;
  /** Row open in the side peek (highlighted, aria-current). */
  selectedKey?: Key | null;
  /** Rows shown dimmed (off, not joined); their text still says why. */
  isDim?(row: R): boolean;
  /** Shown in a single row when there are no rows. */
  empty?: ReactNode;
  /** Keep the grid at narrow widths (scroll sideways) instead of stacking each row as a card. */
  noStack?: boolean;
  className?: string;
}

/**
 * Data table (web.css `.tbl`): caption, column headers with scope, optional row header. At ≤768px each row becomes a
 * card with “header: value” lines (CSS), so explicit table roles are set to keep the semantics when display changes.
 * The wrapper scrolls sideways when the grid is wider than the page and then becomes a focusable named region so the
 * keyboard can scroll it.
 */
export function Table<R>({ caption, showCaption, columns, rows, rowKey, selectedKey, isDim, empty, noStack, className }: TableProps<R>) {
  const captionId = useId();
  const wrap = useRef<HTMLDivElement>(null);
  const [overflows, setOverflows] = useState(false);

  useEffect(() => {
    const el = wrap.current;
    if (!el || typeof ResizeObserver === 'undefined') return;
    const check = () => setOverflows(el.scrollWidth > el.clientWidth + 1);
    const observer = new ResizeObserver(check);
    observer.observe(el);
    if (el.firstElementChild) observer.observe(el.firstElementChild);
    check();
    return () => observer.disconnect();
  }, []);

  return (
    <div ref={wrap} className="tbl-wrap" {...(overflows ? { tabIndex: 0, role: 'region', 'aria-labelledby': captionId } : {})}>
      <table role="table" className={['tbl', !noStack && 'tbl-stack', className].filter(Boolean).join(' ')}>
        <caption id={captionId} className={showCaption ? 'tbl-caption' : 'sr-only'}>{caption}</caption>
        <thead role="rowgroup">
          <tr role="row">
            {columns.map((c) => (
              <th key={c.key} role="columnheader" scope="col" className={c.align === 'end' ? 'end' : undefined}>
                {c.hideHeader ? <span className="sr-only">{c.header}</span> : c.header}{c.headerAddon ?? null}
              </th>
            ))}
          </tr>
        </thead>
        <tbody role="rowgroup">
          {rows.length === 0 && empty ? (
            <tr role="row" className="tbl-empty"><td role="cell" colSpan={columns.length}>{empty}</td></tr>
          ) : null}
          {rows.map((row) => {
            const key = rowKey(row);
            const selected = selectedKey != null && key === selectedKey;
            return (
              <tr key={key} role="row" className={[selected && 'sel', isDim?.(row) && 'dim'].filter(Boolean).join(' ') || undefined}
                aria-current={selected ? 'true' : undefined}>
                {columns.map((c) => {
                  const cls = [c.align === 'end' && 'end', c.className].filter(Boolean).join(' ') || undefined;
                  const label = c.hideHeader ? undefined : c.header;
                  return c.rowHeader
                    ? <th key={c.key} role="rowheader" scope="row" className={cls} data-label={label}>{c.cell(row)}</th>
                    : <td key={c.key} role="cell" className={cls} data-label={label}>{c.cell(row)}</td>;
                })}
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}
