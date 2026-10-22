// @vitest-environment jsdom
import { act, fireEvent, screen } from '@testing-library/react';
import { useState } from 'react';
import { describe, expect, it } from 'vitest';
import { media, renderUi } from '../test/dom';
import { Button } from './Button';
import { PeekProp, SidePeek } from './SidePeek';
import { Switch } from './Switch';

function Harness() {
  const [open, setOpen] = useState(false);
  const [on, setOn] = useState(true);
  return (
    <div id="page">
      <Button onClick={() => setOpen(true)}>open row</Button>
      <Button>other</Button>
      {open ? (
        <SidePeek label="Schedule side peek" title="Family breakfast" meta="Family · rev 42" onClose={() => setOpen(false)}>
          <PeekProp icon="users" label="my participation">
            <Switch checked={on} onChange={setOn} label="Family breakfast my participation" />
          </PeekProp>
        </SidePeek>
      ) : null}
    </div>
  );
}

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

  it('≤768px: a full-screen modal dialog with the page behind inert', () => {
    media.set('(max-width: 768px)', true);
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
