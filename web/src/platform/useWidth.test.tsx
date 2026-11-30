// @vitest-environment jsdom
import { act, render } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { useWidthAtLeast } from './useWidth';

/** A ResizeObserver the test drives: [fire] reports a new content width for what it observes. */
class FakeObserver {
  static last: FakeObserver | null = null;
  constructor(private readonly callback: (entries: { contentRect: { width: number } }[]) => void) { FakeObserver.last = this; }
  observe() {}
  disconnect() {}
  fire(width: number) { this.callback([{ contentRect: { width } }]); }
}

function Probe({ el, seen }: { el: Element | null; seen: (boolean | null)[] }) {
  seen.push(useWidthAtLeast(el, 980));
  return null;
}

const box = (width: number) => {
  const el = document.createElement('div');
  Object.defineProperty(el, 'clientWidth', { value: width, configurable: true });
  document.body.append(el);
  return el;
};

describe('useWidthAtLeast (web v2 step 3 review)', () => {
  beforeEach(() => { (globalThis as { ResizeObserver?: unknown }).ResizeObserver = FakeObserver; });
  afterEach(() => { delete (globalThis as { ResizeObserver?: unknown }).ResizeObserver; document.body.replaceChildren(); });

  it('answers on the first render — no frame with the fallback (a 1200px folded page never shows the drawer first)', () => {
    const seen: (boolean | null)[] = [];
    render(<Probe el={box(1128)} seen={seen} />);
    expect(seen[0]).toBe(true);
    const narrow: (boolean | null)[] = [];
    render(<Probe el={box(976)} seen={narrow} />);
    expect(narrow[0]).toBe(false);
  });

  it('follows the width across the threshold (979 / 980) and does not render again for a change on the same side', () => {
    const seen: (boolean | null)[] = [];
    render(<Probe el={box(1128)} seen={seen} />);
    const renders = seen.length;
    act(() => FakeObserver.last!.fire(1101.5));
    act(() => FakeObserver.last!.fire(1003));
    expect(seen.length).toBe(renders);
    act(() => FakeObserver.last!.fire(979.6));
    expect(seen.at(-1)).toBe(false);
    act(() => FakeObserver.last!.fire(980));
    expect(seen.at(-1)).toBe(true);
  });

  it('nothing to measure (no element, or no ResizeObserver): null, so the caller uses its media query', () => {
    const none: (boolean | null)[] = [];
    render(<Probe el={null} seen={none} />);
    expect(none.at(-1)).toBeNull();
    delete (globalThis as { ResizeObserver?: unknown }).ResizeObserver;
    const old: (boolean | null)[] = [];
    render(<Probe el={box(1128)} seen={old} />);
    expect(old.at(-1)).toBeNull();
  });
});
