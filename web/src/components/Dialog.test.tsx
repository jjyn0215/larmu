// @vitest-environment jsdom
import { act, fireEvent, screen, waitFor } from '@testing-library/react';
import { useState } from 'react';
import { describe, expect, it } from 'vitest';
import { renderUi } from '../test/dom';
import { Button } from './Button';
import { Dialog } from './Dialog';

function Harness({ dismissible = true, initialFocus }: { dismissible?: boolean; initialFocus?: 'first' | 'title' }) {
  const [open, setOpen] = useState(false);
  return (
    <div id="app">
      <Button onClick={() => setOpen(true)}>open</Button>
      <Button>behind</Button>
      <Dialog open={open} onClose={() => setOpen(false)} role="alertdialog" title="Hand ownership to Mina?" description="It moves right away."
        dismissible={dismissible} initialFocus={initialFocus}
        actions={<><Button onClick={() => setOpen(false)}>cancel</Button><Button variant="primary" onClick={() => setOpen(false)}>hand over</Button></>} />
    </div>
  );
}

const openDialog = () => {
  const opener = screen.getByRole('button', { name: 'open' });
  opener.focus();
  act(() => opener.click());
  return opener;
};

describe('Dialog (alertdialog, focus containment, Esc, focus return)', () => {
  it('is a modal alertdialog named by its title and described by its text', () => {
    renderUi(<Harness />);
    openDialog();
    const dialog = screen.getByRole('alertdialog', { name: 'Hand ownership to Mina?' });
    expect(dialog.getAttribute('aria-modal')).toBe('true');
    expect(document.getElementById(dialog.getAttribute('aria-describedby')!)?.textContent).toBe('It moves right away.');
  });

  it('focuses the first control, keeps Tab inside, and makes the page behind inert', () => {
    renderUi(<Harness />);
    openDialog();
    const cancel = screen.getByRole('button', { name: 'cancel' });
    const confirm = screen.getByRole('button', { name: 'hand over' });
    expect(document.activeElement).toBe(cancel);
    expect(document.getElementById('app')!.closest('[inert]')).not.toBeNull();
    confirm.focus();
    fireEvent.keyDown(confirm, { key: 'Tab' });
    expect(document.activeElement).toBe(cancel);
    fireEvent.keyDown(cancel, { key: 'Tab', shiftKey: true });
    expect(document.activeElement).toBe(confirm);
  });

  it('Esc closes and focus goes back to the opener; the page is interactive again', async () => {
    renderUi(<Harness />);
    const opener = openDialog();
    fireEvent.keyDown(document.activeElement!, { key: 'Escape' });
    expect(document.activeElement).toBe(opener);
    expect(document.getElementById('app')!.closest('[inert]')).toBeNull();
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
  });

  it('not dismissible (ringing): Esc and the scrim do nothing; first focus can be the title', () => {
    renderUi(<Harness dismissible={false} initialFocus="title" />);
    openDialog();
    const dialog = screen.getByRole('alertdialog');
    expect(document.activeElement).toBe(screen.getByRole('heading', { name: 'Hand ownership to Mina?' }));
    fireEvent.keyDown(document.activeElement!, { key: 'Escape' });
    fireEvent.click(dialog.parentElement!.querySelector('.scrim')!);
    expect(screen.getByRole('alertdialog')).toBe(dialog);
  });

  it('a click on the scrim closes a dismissible dialog', async () => {
    renderUi(<Harness />);
    openDialog();
    fireEvent.click(document.querySelector('.dlg-layer .scrim')!);
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
  });
});
