/**
 * Web check only (never in the production bundle): an ID token source for a local server with AUTH_VERIFIER=dev-insecure.
 * It plugs into App's existing `tokenSource` prop (the one tests and the development mock use) and answers Google's part
 * with `dev:<subject>:<now>` tokens. The subject and name come from localStorage, set by the Playwright flows:
 *   webcheck:subject  the Google account (default "alice"), webcheck:name  its display name (default: the subject),
 *   webcheck:google   "cancel" = the person closed Google's window, "fail" = a network failure,
 *   webcheck:redirect "off" = the popup way (as on a host that is not the auth domain), default: leave and come back as on larmu.app.
 */
import { SignInError, type GoogleAccount, type IdTokenSource } from '../../src/session/googleSignIn';

const ANSWER = 'webcheck:googleAnswer';
const get = (key: string) => { try { return localStorage.getItem(key); } catch { return null; } };
const later = () => new Promise((r) => setTimeout(r, 150));

function account(): GoogleAccount {
  const subject = get('webcheck:subject') ?? 'alice';
  return { idToken: `dev:${subject}:${Math.floor(Date.now() / 1000)}`, displayName: get('webcheck:name') ?? subject };
}

function outcome(): GoogleAccount {
  const mode = get('webcheck:google');
  if (mode === 'cancel') throw new SignInError('cancelled');
  if (mode === 'fail') throw new SignInError('network');
  return account();
}

export function devTokenSource(): IdTokenSource {
  return {
    prepare() {},
    googleAccount: async () => { await later(); return outcome(); },
    canRedirect: () => get('webcheck:redirect') !== 'off',
    async redirect() {
      sessionStorage.setItem(ANSWER, get('webcheck:google') ?? 'account');
      window.location.assign(window.location.pathname + window.location.search);
      await new Promise(() => {});
    },
    async redirectResult() {
      const answer = sessionStorage.getItem(ANSWER);
      sessionStorage.removeItem(ANSWER);
      await later();
      if (answer === 'fail') throw new SignInError('network');
      return answer === 'account' ? account() : null;
    },
  };
}
