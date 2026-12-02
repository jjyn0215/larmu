// @vitest-environment jsdom
import { act, fireEvent, screen, waitFor } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { initialLang } from '../i18n/I18nProvider';
import { backend, renderApp } from '../test/backend';
import '../test/dom';
import { HOME, nextAfterLogin } from './routes';

/* Web v2 step 2 (design/web-v2 공개 홈과 로그인 경로): `/login` is the sign-in page; signed in it goes on to a checked page. */
describe('/login', () => {
  it('next: a page of this app by its path only; anything else goes home', () => {
    expect(nextAfterLogin('?next=/groups')).toBe('/groups');
    expect(nextAfterLogin('?next=%2Fdevices')).toBe('/devices');
    expect(nextAfterLogin('?next=/groups?g=x%26tab=members')).toBe('/groups'); // no query from a link
    for (const bad of ['', '?next=', '?next=https://evil.example/', '?next=//evil.example', '?next=/\\evil.example', '?next=javascript:alert(1)',
      '?next=/login', '?next=/invite', '?next=/nowhere', '?next=schedules', '?next=/%09/evil.example', '?next=%2F%2Fevil.example', '?next=/GROUPS',
      '?next=/login/']) {
      expect(nextAfterLogin(bad), bad).toBe(HOME);
    }
  });

  it('signed out: the Google sign-in page at its own address', async () => {
    window.history.replaceState(null, '', '/login');
    renderApp({ fetcher: backend({ signedIn: false }).fetcher });
    expect(await screen.findByRole('button', { name: 'Google로 계속하기' })).toBeTruthy();
    expect(window.location.pathname).toBe('/login');
    expect(document.title).toBe('Larmu 로그인');
  });

  it('signed in at /login/ (a trailing slash): the same', async () => {
    window.history.replaceState(null, '', '/login/?next=/groups');
    renderApp({ fetcher: backend().fetcher });
    await waitFor(() => expect(window.location.pathname).toBe('/groups'));
  });

  it('signed in there: on to `next` (checked) or the schedules', async () => {
    window.history.replaceState(null, '', '/login?next=/devices');
    const view = renderApp({ fetcher: backend().fetcher });
    await waitFor(() => expect(window.location.pathname).toBe('/devices'));
    expect(window.location.search).toBe('');
    view.unmount();
    window.history.replaceState(null, '', '/login?next=https://evil.example/');
    renderApp({ fetcher: backend().fetcher });
    await waitFor(() => expect(window.location.pathname).toBe('/schedules'));
  });

  it('signing in from it goes to the schedules', async () => {
    window.history.replaceState(null, '', '/login');
    renderApp({ fetcher: backend({ signedIn: false }).fetcher });
    const google = await screen.findByRole('button', { name: 'Google로 계속하기' });
    await act(async () => { fireEvent.click(google); });
    await waitFor(() => expect(window.location.pathname).toBe('/schedules'));
  });

  it('the site’s language comes along for this visit (`/login?lang=en`), over a saved choice, and only there', () => {
    localStorage.setItem('larmu.lang', 'ko');
    window.history.replaceState(null, '', '/login?lang=en');
    expect(initialLang()).toBe('en');
    expect(localStorage.getItem('larmu.lang')).toBe('ko'); // not saved over
    window.history.replaceState(null, '', '/login?lang=fr');
    expect(initialLang()).toBe('ko');
    window.history.replaceState(null, '', '/login/?lang=en');
    expect(initialLang()).toBe('en');
    window.history.replaceState(null, '', '/schedules?lang=en');
    expect(initialLang()).toBe('ko');
  });
});
