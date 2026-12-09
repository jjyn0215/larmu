import { useEffect, useId, useRef, useState } from 'react';
import type { StringKey } from '../i18n/strings';
import { inAppBrowser } from '../platform/inAppBrowser';
import { validDisplayName } from './displayName';
import { useSession } from './SessionProvider';

/** Messages that report a problem (alert); others are notes (status). */
const PROBLEMS = new Set(['web.signInFailed', 'web.popupBlocked', 'web.deletionPending', 'web.signInUnavailable', 'offline.login', 'web.signup.expired']);
export const noticeIsProblem = (notice: StringKey) => PROBLEMS.has(notice);

/**
 * The Google sign-in's state for a page (the sign-in page and the signed-out invite page, old and web v4): Firebase made ready
 * when shown, except in an app's web view, where Google refuses to sign in (`inApp`: the way to a real browser instead).
 * `waiting`: the cookie session is still being checked, or this is the way back from Google (`arriving`) — no button then.
 */
export function useSignInForm() {
  const { notice, prepareSignIn, state, arriving, busy, signIn } = useSession();
  const [inApp] = useState(inAppBrowser);
  useEffect(() => { if (!inApp) prepareSignIn(); }, [inApp, prepareSignIn]);
  return { inApp, waiting: state.status !== 'signedOut', arriving, notice, working: busy || arriving, signIn };
}

/**
 * Sign-up (user decision 2026-10-23): the display name is the Google name by default (server rule 1–40 characters), checked
 * here first; nothing is sent before “계정 만들기”. The heading takes focus when it shows.
 */
export function useSignup() {
  const { signup, completeSignup, cancelSignup, busy, notice } = useSession();
  const [name, setNameNow] = useState(signup?.suggestedName ?? '');
  const [error, setError] = useState<StringKey | null>(null);
  const fieldId = useId();
  const heading = useRef<HTMLHeadingElement>(null);
  const field = useRef<HTMLInputElement>(null);
  useEffect(() => { heading.current?.focus(); }, []);
  const shown = error ?? (notice === 'web.signup.nameRule' ? notice : null);
  const setName = (next: string) => { setNameNow(next); setError(null); };
  const submit = () => {
    if (!name.trim()) { setError('inv.needName'); field.current?.focus(); return; }
    if (!validDisplayName(name)) { setError('web.signup.nameRule'); field.current?.focus(); return; }
    setError(null);
    void completeSignup(name);
  };
  return { name, setName, shown, submit, cancel: cancelSignup, busy, fieldId, heading, field };
}
