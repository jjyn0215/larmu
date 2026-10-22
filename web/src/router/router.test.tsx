// @vitest-environment jsdom
import { act, fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import '../test/dom';
import { Link } from './Link';
import { navigate, useLocation, useSearchParam } from './router';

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
