import { useCallback, useRef, useState } from 'react';
import type { ApiResult } from '../api';
import { Button } from '../components/Button';
import { Dialog } from '../components/Dialog';
import { useT } from '../i18n/I18nProvider';
import type { StringKey } from '../i18n/strings';
import { useProfile, useSession } from '../session/SessionProvider';

export type SignInPurpose = 'export' | 'delete';

/** Ask again a little before the server's window ends (clocks differ; the server's 401 is the final word). */
const MARGIN_MS = 30_000;

/**
 * Recent Google sign-in for the rights API (D8, design reauth dialog): the account button opens the same Google popup as
 * signing in, then `POST /sessions/reauth`. The window (10 minutes from the Google sign-in) is kept in memory only; a
 * `REAUTH_REQUIRED` answer ends it early and asks once more.
 */
export function useRecentSignIn() {
  const { confirmIdentity, prepareSignIn } = useSession();
  const until = useRef(0);
  const [asking, setAsking] = useState<{ purpose: SignInPurpose; resolve(ok: boolean): void } | null>(null);

  const ensure = useCallback((purpose: SignInPurpose): Promise<boolean> => {
    if (Date.now() < until.current - MARGIN_MS) return Promise.resolve(true);
    return new Promise<boolean>((resolve) => setAsking({ purpose, resolve }));
  }, []);

  /** Runs [call] with a recent sign-in; null when the person cancelled the sign-in. */
  const withRecentSignIn = useCallback(async <T,>(purpose: SignInPurpose, call: () => Promise<ApiResult<T>>): Promise<ApiResult<T> | null> => {
    if (!(await ensure(purpose))) return null;
    const first = await call();
    if (first.ok || first.status !== 401 || first.code !== 'REAUTH_REQUIRED') return first;
    until.current = 0;
    if (!(await ensure(purpose))) return null;
    return call();
  }, [ensure]);

  const dialog = asking ? (
    <ReauthDialog purpose={asking.purpose} confirm={confirmIdentity} prepare={prepareSignIn}
      onDone={(validUntil) => { until.current = validUntil; asking.resolve(true); setAsking(null); }}
      onCancel={() => { asking.resolve(false); setAsking(null); }} />
  ) : null;

  return { ensure, withRecentSignIn, dialog };
}

/** `ji•••@example.com`: enough to recognise the account, not the whole address on screen. */
export function maskEmail(email: string): string {
  const at = email.lastIndexOf('@');
  if (at <= 0) return email;
  return `${Array.from(email.slice(0, at)).slice(0, 2).join('')}•••${email.slice(at)}`;
}

function ReauthDialog({ purpose, confirm, prepare, onDone, onCancel }: {
  purpose: SignInPurpose;
  confirm(): Promise<{ validUntil: number } | { notice: StringKey | null }>;
  prepare(): void;
  onDone(validUntil: number): void;
  onCancel(): void;
}) {
  const t = useT();
  const profile = useProfile();
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<StringKey | null>(null);
  const run = async () => {
    setBusy(true);
    setNotice(null);
    try {
      const result = await confirm();
      if ('validUntil' in result) onDone(result.validUntil);
      else setNotice(result.notice);
    } finally {
      setBusy(false);
    }
  };
  return (
    <Dialog open role="alertdialog" onClose={busy ? undefined : onCancel} title={t('reauth.title')}
      description={t(purpose === 'export' ? 'web.reauthExport' : 'web.delBody')}
      actions={<Button onClick={onCancel} disabled={busy}>{t('common.cancel')}</Button>}>
      <button type="button" className="acct" onClick={() => { void run(); }} onFocus={prepare} onPointerEnter={prepare} disabled={busy} aria-busy={busy || undefined}>
        <span className="avatar sm" aria-hidden="true">{Array.from(profile.displayName)[0] ?? ''}</span>
        <span>
          <span className="acct-n">{busy ? t('web.reauthBusy') : t('web.reauthAcct')}</span>
          <span className="t2">{profile.displayName}{profile.email ? ` · ${maskEmail(profile.email)}` : ''}</span>
        </span>
      </button>
      {notice ? <p className="notice-line problem" role="alert">{t(notice)}</p> : null}
    </Dialog>
  );
}
