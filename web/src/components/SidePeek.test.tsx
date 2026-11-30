// @vitest-environment jsdom
import { act, fireEvent, screen, waitFor } from '@testing-library/react';
import { useState } from 'react';
import { describe, expect, it } from 'vitest';
import { tabbables } from '../a11y/focus';
import { media, renderUi } from '../test/dom';
import { Button } from './Button';
import { Dialog } from './Dialog';
import { RoleMenu, type GroupRole } from './RadioMenu';
import { PEEK_MODAL, PEEK_SHEET, PEEK_SIDE_MIN, PeekProp, SidePeek, peekMode } from './SidePeek';
import { Switch } from './Switch';

function Harness() {
  const [open, setOpen] = useState(false);
  const [on, setOn] = useState(true);
  const [confirm, setConfirm] = useState(false);
  const [role, setRole] = useState<GroupRole>('member');
  return (
    <div id="page">
      <Button onClick={() => setOpen(true)}>open row</Button>
      <Button>other</Button>
      {open ? (
        <SidePeek label="Schedule side peek" title="Family breakfast" meta="Family · rev 42" onClose={() => setOpen(false)}>
          <PeekProp icon="users" label="my participation">
            <Switch checked={on} onChange={setOn} label="Family breakfast my participation" />
          </PeekProp>
          <Button onClick={() => setConfirm(true)}>save</Button>
          <RoleMenu memberName="Mina" role={role} onSelect={setRole} />
          <Dialog open={confirm} onClose={() => setConfirm(false)} role="alertdialog" title="Keep the latest?"
            actions={<Button onClick={() => setConfirm(false)}>keep</Button>} />
        </SidePeek>
      ) : null}
    </div>
  );
}

const escape = () => fireEvent.keyDown(document.activeElement ?? document.body, { key: 'Escape' });

const openPeek = () => {
  const opener = screen.getByRole('button', { name: 'open row' });
  opener.focus();
  act(() => opener.click());
  return opener;
};

describe('SidePeek (non-modal region beside the table)', () => {
  it('is a named region with a labelled close button, and focus moves to its title', () => {
    renderUi(<Harness />, { lang: 'en' });
    openPeek();
    const region = screen.getByRole('region', { name: 'Schedule side peek' });
    expect(region.getAttribute('aria-modal')).toBeNull();
    expect(screen.getByRole('button', { name: 'Close side peek' })).toBeTruthy();
    expect(document.activeElement).toBe(screen.getByRole('heading', { level: 2, name: 'Family breakfast' }));
    // Non-modal: the rest of the page stays usable.
    expect(screen.getByRole('button', { name: 'other' }).closest('[inert]')).toBeNull();
  });

  it('Esc inside closes it and returns focus to the opener', () => {
    renderUi(<Harness />, { lang: 'en' });
    const opener = openPeek();
    fireEvent.keyDown(screen.getByRole('switch'), { key: 'Escape' });
    expect(screen.queryByRole('region', { name: 'Schedule side peek' })).toBeNull();
    expect(document.activeElement).toBe(opener);
  });

  it('the close button closes it', () => {
    renderUi(<Harness />, { lang: 'ko' });
    const opener = openPeek();
    fireEvent.click(screen.getByRole('button', { name: '사이드 피크 닫기' }));
    expect(screen.queryByRole('region')).toBeNull();
    expect(document.activeElement).toBe(opener);
  });

  it('closing does not pull focus back if the user moved elsewhere', () => {
    renderUi(<Harness />, { lang: 'en' });
    openPeek();
    const other = screen.getByRole('button', { name: 'other' });
    other.focus();
    fireEvent.click(screen.getByRole('button', { name: 'Close side peek' }));
    // The click moved focus into the peek first in a real browser; here focus stayed on “other”.
    expect(document.activeElement).toBe(other);
  });

  it('≤599px: a full-screen modal dialog with the page behind inert', () => {
    media.set(PEEK_SHEET, true);
    renderUi(<Harness />, { lang: 'en' });
    const opener = openPeek();
    const sheet = screen.getByRole('dialog', { name: 'Family breakfast' });
    expect(sheet.getAttribute('aria-modal')).toBe('true');
    expect(opener.closest('[inert]')).not.toBeNull();
    expect(document.activeElement).toBe(screen.getByRole('heading', { level: 2 }));
    fireEvent.keyDown(document.activeElement!, { key: 'Escape' });
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(opener.closest('[inert]')).toBeNull();
    expect(document.activeElement).toBe(opener);
  });
});

describe('SidePeek between 769 and 1099px (modal drawer: nothing focusable hides under it)', () => {
  it('is a modal dialog; everything Tab can reach is inside the drawer', () => {
    media.set(PEEK_MODAL, true);
    renderUi(<Harness />, { lang: 'en' });
    const opener = openPeek();
    const drawer = screen.getByRole('dialog', { name: 'Family breakfast' });
    expect(drawer.getAttribute('aria-modal')).toBe('true');
    expect(drawer.dataset.mode).toBe('drawer');
    expect(opener.closest('[inert]')).not.toBeNull();
    const reachable = tabbables(document.body).filter((el) => !el.closest('[inert]'));
    expect(reachable.length).toBeGreaterThan(0);
    expect(reachable.every((el) => drawer.contains(el))).toBe(true);
    expect(document.activeElement).toBe(screen.getByRole('heading', { level: 2 }));
  });

  it('Tab wraps inside; Esc closes and focus returns to the opener', () => {
    media.set(PEEK_MODAL, true);
    renderUi(<Harness />, { lang: 'en' });
    const opener = openPeek();
    const close = screen.getByRole('button', { name: 'Close side peek' });
    const menuButton = screen.getByRole('button', { name: 'Mina’s role: Member — change' });
    menuButton.focus();
    fireEvent.keyDown(menuButton, { key: 'Tab' });
    expect(document.activeElement).toBe(close);
    fireEvent.keyDown(close, { key: 'Tab', shiftKey: true });
    expect(document.activeElement).toBe(menuButton);
    escape();
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(opener.closest('[inert]')).toBeNull();
    expect(document.activeElement).toBe(opener);
  });

  it('a click on the scrim closes it', () => {
    media.set(PEEK_MODAL, true);
    renderUi(<Harness />, { lang: 'en' });
    const opener = openPeek();
    fireEvent.click(document.querySelector('.peek-layer > .scrim')!);
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(document.activeElement).toBe(opener);
  });
});

describe('SidePeek with layers inside it', () => {
  it.each([['side', null], ['drawer', PEEK_MODAL], ['sheet', PEEK_SHEET]] as const)('%s: Esc in a dialog opened from the peek closes only the dialog', async (_mode, query) => {
    if (query) media.set(query, true);
    renderUi(<Harness />, { lang: 'en' });
    const opener = openPeek();
    const save = screen.getByRole('button', { name: 'save' });
    save.focus();
    act(() => save.click());
    expect(document.activeElement).toBe(screen.getByRole('button', { name: 'keep' }));
    expect(save.closest('[inert]')).not.toBeNull();
    escape();
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect(document.activeElement).toBe(save);
    expect(save.closest('[inert]')).toBeNull();
    expect(document.querySelector('.peek')).not.toBeNull();
    if (query) expect(opener.closest('[inert]')).not.toBeNull();
    escape();
    expect(document.querySelector('.peek')).toBeNull();
    expect(document.activeElement).toBe(opener);
    expect(opener.closest('[inert]')).toBeNull();
  });

  it.each([['side', null], ['drawer', PEEK_MODAL], ['sheet', PEEK_SHEET]] as const)('%s: Esc in the role menu closes only the menu', (_mode, query) => {
    if (query) media.set(query, true);
    renderUi(<Harness />, { lang: 'en' });
    const opener = openPeek();
    const menuButton = screen.getByRole('button', { name: 'Mina’s role: Member — change' });
    fireEvent.click(menuButton);
    expect(screen.getByRole('menu')).toBeTruthy();
    fireEvent.keyDown(screen.getByRole('menu'), { key: 'Escape' });
    expect(screen.queryByRole('menu')).toBeNull();
    expect(document.activeElement).toBe(menuButton);
    expect(document.querySelector('.peek')).not.toBeNull();
    escape();
    expect(document.querySelector('.peek')).toBeNull();
    expect(document.activeElement).toBe(opener);
  });
});

describe('web v2 step 3: where the peek sits', () => {
  it('beside the content from a 980px body, a drawer below, a sheet up to 599px; unmeasured, the media query', () => {
    expect(peekMode(false, PEEK_SIDE_MIN, true)).toBe('side');
    expect(peekMode(false, 1216, false)).toBe('side'); // 1440px with the wide nav
    expect(peekMode(false, 976, false)).toBe('drawer'); // 1200px with the wide nav
    expect(peekMode(false, 952, false)).toBe('drawer'); // 1024px folded
    expect(peekMode(false, 1128, false)).toBe('side'); // 1200px folded
    expect(peekMode(true, 1216, false)).toBe('sheet');
    expect(peekMode(false, null, true)).toBe('drawer');
    expect(peekMode(false, null, false)).toBe('side');
  });
});

