// @vitest-environment jsdom
import { screen, waitFor } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { TOUCH_ONLY } from '../platform/media';
import { backend, renderApp } from '../test/backend';
import { media } from '../test/dom';
import { qrPath } from './QrSignInPanel';

/*
 * web-qr (user decision 2026-12-09): the sign-in page shows a QR under Google's button; a signed-in phone approves it and this
 * browser is signed in — the completion sets the cookie, and the page takes it like a Google sign-in's session.
 */
describe('sign-in page: QR', () => {
  it('shows the QR, its code and what to do, under Google’s button; asks without a CSRF token, polls with its secret', async () => {
    window.history.replaceState(null, '', '/login');
    const b = backend({ signedIn: false });
    renderApp({ fetcher: b.fetcher });
    expect(await screen.findByRole('heading', { name: '휴대폰으로 로그인' })).toBeTruthy();
    expect(await screen.findByText('37')).toBeTruthy();
    expect(await screen.findByText('휴대폰 Larmu에서 스캔하세요')).toBeTruthy();
    expect(document.querySelector('.qr-img path')?.getAttribute('d')).toMatch(/^M\d+ \d+h\d+v1h-\d+z/);
    const made = b.seen.find((r) => r.path === '/pairings/web')!;
    expect(made.method).toBe('POST');
    expect(made.headers['X-CSRF-Token']).toBeUndefined();
    await waitFor(() => expect(b.seen.some((r) => r.path === '/pairings/p-1')).toBe(true));
    const poll = b.seen.find((r) => r.path === '/pairings/p-1')!;
    expect(poll.headers.Authorization).toBe('Pairing poll-secret-0123456789abcdef');
    expect(poll.query).toMatchObject({ seen: 'PENDING' });
    // Google's button stays first.
    const google = screen.getByRole('button', { name: 'Google로 계속하기' });
    const qr = screen.getByRole('heading', { name: '휴대폰으로 로그인' });
    expect(google.compareDocumentPosition(qr) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  it('approved on the phone: this browser is signed in (one completion), on to the schedules', async () => {
    window.history.replaceState(null, '', '/login');
    const b = backend({ signedIn: false, pairing: () => 'APPROVED' });
    renderApp({ fetcher: b.fetcher });
    await waitFor(() => expect(window.location.pathname).toBe('/schedules'), { timeout: 3000 });
    const completions = b.seen.filter((r) => r.path === '/pairings/p-1/complete');
    expect(completions).toHaveLength(1);
    expect(completions[0].headers.Authorization).toBe('Pairing poll-secret-0123456789abcdef');
    expect(b.seen.some((r) => r.path === '/sessions/web')).toBe(false);
  });

  it('not on a phone’s own browser (it cannot scan its own screen)', async () => {
    window.history.replaceState(null, '', '/login');
    media.set(TOUCH_ONLY, true);
    const b = backend({ signedIn: false });
    renderApp({ fetcher: b.fetcher });
    expect(await screen.findByRole('button', { name: 'Google로 계속하기' })).toBeTruthy();
    expect(screen.queryByRole('heading', { name: '휴대폰으로 로그인' })).toBeNull();
    expect(b.seen.some((r) => r.path.startsWith('/pairings'))).toBe(false);
  });

  it('the QR path: dark runs of a row merged, the quiet zone left empty', () => {
    const { path, size } = qrPath('https://larmu.app/pair#' + 'A'.repeat(43));
    expect(size).toBeGreaterThan(21 + 8);
    expect(path.startsWith('M4 4h7v1h-7z')).toBe(true); // the finder pattern's top row, inside the 4-module border
  });
});
