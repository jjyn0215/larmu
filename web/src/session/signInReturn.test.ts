// @vitest-environment jsdom
import { beforeEach, describe, expect, it } from 'vitest';
import { forgetInviteToken, heldInviteToken, holdInviteToken } from '../groups/inviteToken';
import { sitePath } from '../router/sitePath';
import { rememberSignInReturn, resetSignInReturn, takeSignInReturn } from './signInReturn';

/* The way back from Google's sign-in is read from storage: untrusted, so checked as `/login?next=` is (Gemini review). */
const KEY = 'larmu:signInReturn';
const TOKEN = 'tok_ABCDEFGHIJKLMNOPQRSTUV';
const take = (path: unknown, invite: unknown = null) => {
  resetSignInReturn();
  sessionStorage.setItem(KEY, JSON.stringify({ path, invite, at: Date.now() }));
  return takeSignInReturn();
};

beforeEach(() => { sessionStorage.clear(); forgetInviteToken(); resetSignInReturn(); });

describe('the address to come back to', () => {
  it('another site, `//`, `/\\`, a tab or newline that makes `//`, or no path at all: not a way back', () => {
    for (const bad of ['https://evil.example/', '//evil.example', '/\\evil.example', '/\\/evil.example', '/\t/evil.example', '/\n/evil.example',
      'evil.example', 'javascript:alert(1)', '', 42, null]) {
      expect(take(bad), String(bad)).toBeNull();
    }
    expect(sitePath('/%2F/evil.example')?.origin).toBe('https://larmu.invalid'); // encoded: a path of this site, harmless
  });

  it('a path of this site, normalized: dots resolved, no fragment', () => {
    expect(take('/schedules/../groups?g=x#frag')?.path).toBe('/groups?g=x');
    expect(take('/invite')?.path).toBe('/invite');
  });

  it('the invite token only with the invite page, and only if it looks like one', () => {
    expect(take('/invite', TOKEN)?.invite).toBe(TOKEN);
    expect(heldInviteToken()).toBe(TOKEN);
    holdInviteToken(TOKEN);
    expect(take('/groups', TOKEN)?.invite).toBeNull();
    expect(heldInviteToken()).toBeNull(); // back elsewhere: no invite token held
    expect(take('/invite', 'not a token!')?.invite).toBeNull();
  });

  it('kept from the invite page only: elsewhere no token is written down', () => {
    holdInviteToken(TOKEN);
    window.history.replaceState(null, '', '/login');
    expect(rememberSignInReturn()).toBe(true);
    expect(JSON.parse(sessionStorage.getItem(KEY)!)).toMatchObject({ path: '/login', invite: null });
    window.history.replaceState(null, '', '/invite');
    rememberSignInReturn();
    expect(JSON.parse(sessionStorage.getItem(KEY)!)).toMatchObject({ path: '/invite', invite: TOKEN });
  });
});
