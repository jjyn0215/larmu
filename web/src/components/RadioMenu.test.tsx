// @vitest-environment jsdom
import { fireEvent, screen } from '@testing-library/react';
import { useState } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { renderUi } from '../test/dom';
import { RoleMenu, type GroupRole } from './RadioMenu';

function Harness({ onSelect }: { onSelect?: (r: GroupRole) => void }) {
  const [role, setRole] = useState<GroupRole>('admin');
  return (
    <>
      <RoleMenu memberName="Mina" role={role} onSelect={(r) => { onSelect?.(r); setRole(r); }} />
      <button type="button">after</button>
    </>
  );
}

const button = () => screen.getByRole('button', { name: 'Mina’s role: Admin — change' });
const items = () => screen.getAllByRole('menuitemradio');

describe('RoleMenu (menu button + menuitemradio)', () => {
  it('button announces a menu; opening shows the roles with descriptions and the checked one focused', () => {
    renderUi(<Harness />, { lang: 'en' });
    expect(button().getAttribute('aria-haspopup')).toBe('menu');
    expect(button().getAttribute('aria-expanded')).toBe('false');
    fireEvent.click(button());
    expect(button().getAttribute('aria-expanded')).toBe('true');
    const menu = screen.getByRole('menu', { name: 'Mina’s role' });
    expect(button().getAttribute('aria-controls')).toBe(menu.id);
    expect(items().map((i) => [i.querySelector('.rm-t')!.textContent, i.getAttribute('aria-checked')])).toEqual([
      ['Owner', 'false'], ['Admin', 'true'], ['Member', 'false'],
    ]);
    const admin = items()[1];
    expect(document.activeElement).toBe(admin);
    expect(document.getElementById(admin.getAttribute('aria-describedby')!)?.textContent).toBe('Creates, edits and deletes group alarms');
    expect(menu.textContent).toContain('Remote dismiss and snooze are each member’s own choice, whatever the role.');
  });

  it('arrows wrap, Home/End jump, Esc closes back to the button', () => {
    renderUi(<Harness />, { lang: 'en' });
    fireEvent.click(button());
    const menu = screen.getByRole('menu');
    fireEvent.keyDown(menu, { key: 'ArrowDown' });
    expect(document.activeElement).toBe(items()[2]);
    fireEvent.keyDown(menu, { key: 'ArrowDown' });
    expect(document.activeElement).toBe(items()[0]);
    fireEvent.keyDown(menu, { key: 'ArrowUp' });
    expect(document.activeElement).toBe(items()[2]);
    fireEvent.keyDown(menu, { key: 'Home' });
    expect(document.activeElement).toBe(items()[0]);
    fireEvent.keyDown(menu, { key: 'End' });
    expect(document.activeElement).toBe(items()[2]);
    fireEvent.keyDown(menu, { key: 'Escape' });
    expect(screen.queryByRole('menu')).toBeNull();
    expect(document.activeElement).toBe(button());
  });

  it('↑ on the button opens at the last item; ↓ at the checked one', () => {
    renderUi(<Harness />, { lang: 'en' });
    fireEvent.keyDown(button(), { key: 'ArrowUp' });
    expect(document.activeElement).toBe(items()[2]);
    fireEvent.keyDown(screen.getByRole('menu'), { key: 'Escape' });
    fireEvent.keyDown(button(), { key: 'ArrowDown' });
    expect(document.activeElement).toBe(items()[1]);
  });

  it('choosing closes the menu, returns focus to the button, then reports the choice', () => {
    const onSelect = vi.fn(() => expect(document.activeElement?.getAttribute('aria-haspopup')).toBe('menu'));
    renderUi(<Harness onSelect={onSelect} />, { lang: 'en' });
    fireEvent.click(button());
    fireEvent.click(items()[2]);
    expect(onSelect).toHaveBeenCalledWith('member');
    expect(screen.queryByRole('menu')).toBeNull();
    expect(screen.getByRole('button', { name: 'Mina’s role: Member — change' })).toBe(document.activeElement);
  });

  it('a click outside or Tab closes it without choosing', () => {
    const onSelect = vi.fn();
    renderUi(<Harness onSelect={onSelect} />, { lang: 'ko' });
    const ko = () => screen.getByRole('button', { name: 'Mina 역할: 관리자 — 바꾸기' });
    fireEvent.click(ko());
    fireEvent.pointerDown(screen.getByRole('button', { name: 'after' }));
    expect(screen.queryByRole('menu')).toBeNull();
    fireEvent.click(ko());
    fireEvent.keyDown(screen.getByRole('menu'), { key: 'Tab' });
    expect(screen.queryByRole('menu')).toBeNull();
    expect(onSelect).not.toHaveBeenCalled();
  });
});
