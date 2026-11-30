// @vitest-environment jsdom
import { act, fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import '../test/dom';
import { Link } from './Link';
import { navigate, setLeaveGuard, useLocation, useSearchParam } from './router';

function Where() {
  const loc = useLocation();
  const [peek, setPeek] = useSearchParam('peek');
  return (
    <>
      <p data-testid="where">{loc.pathname}{loc.search} {loc.action}</p>
      <p data-testid="peek">{peek ?? 'none'}</p>
      <button type="button" onClick={() => setPeek('a1')}>open</button>
      <button type="button" onClick={() => setPeek(null)}>close</button>
      <Link to="/groups">groups</Link>
    </>
  );
}

const where = () => screen.getByTestId('where').textContent;

describe('router (History API store)', () => {
  it('navigate pushes or replaces and every subscriber sees it', () => {
    render(<Where />);
    act(() => navigate('/devices'));
    expect(where()).toBe('/devices PUSH');
    const length = window.history.length;
    act(() => navigate('/account', { replace: true }));
    expect(where()).toBe('/account REPLACE');
    expect(window.history.length).toBe(length);
  });

  it('back/forward (popstate) updates the location', () => {
    render(<Where />);
    act(() => navigate('/devices'));
    act(() => {
      window.history.replaceState(null, '', '/groups');
      window.dispatchEvent(new PopStateEvent('popstate'));
    });
    expect(where()).toBe('/groups POP');
  });

  it('query state: ?peek=id is set, read and removed without touching the path', () => {
    render(<Where />);
    act(() => navigate('/schedules?view=table'));
    act(() => screen.getByRole('button', { name: 'open' }).click());
    expect(screen.getByTestId('peek').textContent).toBe('a1');
    expect(where()).toBe('/schedules?view=table&peek=a1 PUSH');
    act(() => screen.getByRole('button', { name: 'close' }).click());
    expect(screen.getByTestId('peek').textContent).toBe('none');
    expect(where()).toBe('/schedules?view=table PUSH');
  });

  it('a link is a real anchor; plain click navigates in place, modified click is left to the browser', () => {
    render(<Where />);
    const link = screen.getByRole('link', { name: 'groups' });
    expect(link.getAttribute('href')).toBe('/groups');
    const spy = vi.spyOn(window.history, 'pushState');
    fireEvent.click(link, { ctrlKey: true });
    expect(spy).not.toHaveBeenCalled();
    fireEvent.click(link);
    expect(spy).toHaveBeenCalledTimes(1);
    expect(where()).toBe('/groups PUSH');
    spy.mockRestore();
  });
});

describe('same URL again', () => {
  it('navigate to the URL already shown replaces instead of adding an entry', () => {
    render(<Where />);
    act(() => navigate('/devices'));
    const length = window.history.length;
    act(() => navigate('/devices'));
    expect(window.history.length).toBe(length);
    expect(where()).toBe('/devices REPLACE');
    act(() => navigate('/devices?peek=a1'));
    expect(window.history.length).toBe(length + 1);
  });

  it('clicking the link of the current page does not push', () => {
    render(<Where />);
    act(() => navigate('/groups'));
    const push = vi.spyOn(window.history, 'pushState');
    fireEvent.click(screen.getByRole('link', { name: 'groups' }));
    expect(push).not.toHaveBeenCalled();
    expect(where()).toBe('/groups REPLACE');
    push.mockRestore();
  });
});

describe('leave guard and history direction (web v2 step 6 review)', () => {
  const popped = () => new Promise<void>((resolve) => window.addEventListener('popstate', () => setTimeout(resolve, 0), { once: true }));

  it('Forward held: the address goes back by the same step (history order kept), and going on moves forward again', async () => {
    render(<Where />);
    act(() => navigate('/schedules'));
    act(() => navigate('/schedules?peek=a1'));
    act(() => navigate('/groups'));
    await act(async () => { const p = popped(); window.history.back(); await p; });
    expect(where()).toBe('/schedules?peek=a1 POP');
    const length = window.history.length;
    const asked: (() => void)[] = [];
    const off = setLeaveGuard({ blocks: (to) => to.pathname !== '/schedules', ask: (go) => asked.push(go) });
    // Forward: held — the address is put back one step, no entry added, nothing told to the page.
    await act(async () => { const p = popped(); window.history.forward(); await p; await new Promise((r) => setTimeout(r, 20)); });
    expect(asked).toHaveLength(1);
    expect(window.location.pathname + window.location.search).toBe('/schedules?peek=a1');
    expect(where()).toBe('/schedules?peek=a1 POP');
    expect(window.history.length).toBe(length);
    // Kept editing, then Forward again: still there, asked again.
    await act(async () => { const p = popped(); window.history.forward(); await p; await new Promise((r) => setTimeout(r, 20)); });
    expect(asked).toHaveLength(2);
    // Going on: forward to /groups; Back is the peek's entry once, then the schedules — no duplicate.
    await act(async () => { const p = popped(); asked[1](); await p; });
    expect(where()).toBe('/groups POP');
    off();
    await act(async () => { const p = popped(); window.history.back(); await p; });
    expect(where()).toBe('/schedules?peek=a1 POP');
    await act(async () => { const p = popped(); window.history.back(); await p; });
    expect(where()).toBe('/schedules POP');
  });

  it('Back held the same way; an entry the router did not number falls back to putting the address back', async () => {
    render(<Where />);
    act(() => navigate('/schedules?peek=a1'));
    const asked: (() => void)[] = [];
    const off = setLeaveGuard({ blocks: (to) => new URLSearchParams(to.search).get('peek') !== 'a1', ask: (go) => asked.push(go) });
    await act(async () => { const p = popped(); window.history.back(); await p; await new Promise((r) => setTimeout(r, 20)); });
    expect(asked).toHaveLength(1);
    expect(window.location.search).toBe('?peek=a1');
    // Not numbered (another script's entry): put back as before.
    act(() => { window.history.pushState(null, '', '/elsewhere'); window.dispatchEvent(new PopStateEvent('popstate')); });
    expect(asked).toHaveLength(2);
    expect(window.location.search).toBe('?peek=a1');
    off();
  });
});
