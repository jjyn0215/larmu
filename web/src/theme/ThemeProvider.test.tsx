// @vitest-environment jsdom
import { act, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { media } from '../test/dom';
import { SkyScope, ThemeProvider, useTheme } from './ThemeProvider';

const html = () => document.documentElement;
const at = (hour: number) => () => new Date(2026, 9, 23, hour, 0, 0);

function Controls() {
  const { mode, setMode, blur, setBlur } = useTheme();
  return (
    <>
      <button type="button" onClick={() => setMode(mode === 'dark' ? 'sky' : 'dark')}>mode</button>
      <button type="button" onClick={() => setBlur(blur === 'off' ? 'auto' : 'off')}>blur</button>
    </>
  );
}

describe('theme host attributes (data-sky / data-theme / data-noblur)', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('puts the clock stage and its theme on <html>', () => {
    vi.stubGlobal('CSS', { supports: () => true });
    render(<ThemeProvider now={at(10)}><p /></ThemeProvider>);
    expect(html().dataset.sky).toBe('day');
    expect(html().dataset.theme).toBe('light');
    expect(html().dataset.noblur).toBeUndefined();
    expect(html().style.getPropertyValue('--sky-dur')).toBe('0ms');
  });

  it('always dark: night sky and dark ink in the morning, saved and switchable', () => {
    vi.stubGlobal('CSS', { supports: () => true });
    render(<ThemeProvider now={at(10)}><Controls /></ThemeProvider>);
    act(() => screen.getByRole('button', { name: 'mode' }).click());
    expect(html().dataset.sky).toBe('night');
    expect(html().dataset.theme).toBe('dark');
    expect(localStorage.getItem('larmu.theme')).toBe('dark');
    // The painted stage moved day → night: two stages clockwise (design motion.js MO.sky), not the 420ms theme-only case.
    expect(html().style.getPropertyValue('--sky-dur')).toBe('1550ms');
  });

  it('solid glass when blur is off, unsupported, or reduced transparency is asked', () => {
    vi.stubGlobal('CSS', { supports: () => true });
    const { unmount } = render(<ThemeProvider now={at(5)}><Controls /></ThemeProvider>);
    expect(html().dataset.sky).toBe('dawn');
    expect(html().dataset.noblur).toBeUndefined();
    act(() => screen.getByRole('button', { name: 'blur' }).click());
    expect(html().dataset.noblur).toBe('1');
    expect(localStorage.getItem('larmu.blur')).toBe('off');
    unmount();
    localStorage.clear();

    vi.stubGlobal('CSS', { supports: () => false });
    const second = render(<ThemeProvider now={at(5)}><p /></ThemeProvider>);
    expect(html().dataset.noblur).toBe('1');
    second.unmount();

    vi.stubGlobal('CSS', { supports: () => true });
    media.set('(prefers-reduced-transparency: reduce)', true);
    render(<ThemeProvider now={at(5)}><p /></ThemeProvider>);
    expect(html().dataset.noblur).toBe('1');
  });

  it('moves to the next stage when the clock crosses a boundary', () => {
    vi.useFakeTimers();
    try {
      vi.setSystemTime(new Date(2026, 9, 23, 16, 59, 50));
      render(<ThemeProvider><p /></ThemeProvider>);
      expect(html().dataset.sky).toBe('day');
      act(() => { vi.advanceTimersByTime(11_000); });
      expect(html().dataset.sky).toBe('dusk');
      expect(html().dataset.theme).toBe('dark');
      expect(html().style.getPropertyValue('--sky-dur')).toBe('1100ms');
    } finally {
      vi.useRealTimers();
    }
  });

  it('a sky scope wears another stage for one part of the page', () => {
    render(<ThemeProvider phase="dawn"><SkyScope phase="day"><p>inside</p></SkyScope></ThemeProvider>);
    const scope = screen.getByText('inside').parentElement!;
    expect(scope.dataset.sky).toBe('day');
    expect(scope.dataset.theme).toBe('light');
    expect(html().dataset.sky).toBe('dawn');
  });
});
