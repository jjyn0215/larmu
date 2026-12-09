import { useCallback, useRef, useState, type ReactNode } from 'react';
import type { ApiResult } from '../api';
import { Button } from '../components/Button';
import { Dialog } from '../components/Dialog';
import { useT } from '../i18n/I18nProvider';
import type { StringKey } from '../i18n/strings';
import { useProfile, useSession } from '../session/SessionProvider';


/** Ask again a little before the server's window ends (clocks differ; the server's 401 is the final word). */
const MARGIN_MS = 30_000;

/**
 * Recent Google sign-in for the rights API (D8, design reauth dialog): the account button opens the same Google popup as
 * signing in, then `POST /sessions/reauth`. The window (10 minutes from the Google sign-in) is kept in memory only; a
 * `REAUTH_REQUIRED` answer ends it early and asks once more.
 */
/** How the recent sign-in is asked for: the old dialog here, the v4 screens their own (web v4 V2, same steps). */
export type ReauthView = (props: { confirm(): Promise<{ validUntil: number } | { notice: StringKey | null }>; prepare(): void; onDone(validUntil: number): void; onCancel(): void }) => ReactNode;

export function useRecentSignIn(View: ReauthView = ReauthDialog) {
  const { confirmIdentity, prepareSignIn } = useSession();
  const until = useRef(0);
  /** One check serves export and deletion alike (web-simple dropped the per-purpose sentence). */
  const [asking, setAsking] = useState<{ resolve(ok: boolean): void } | null>(null);

  const ensure = useCallback((): Promise<boolean> => {
    if (Date.now() < until.current - MARGIN_MS) return Promise.resolve(true);
    return new Promise<boolean>((resolve) => setAsking({ resolve }));
  }, []);

  /** Runs [call] with a recent sign-in; null when the person cancelled the sign-in. */
  const withRecentSignIn = useCallback(async <T,>(call: () => Promise<ApiResult<T>>): Promise<ApiResult<T> | null> => {
    if (!(await ensure())) return null;
    const first = await call();
    if (first.ok || first.status !== 401 || first.code !== 'REAUTH_REQUIRED') return first;
    until.current = 0;
    if (!(await ensure())) return null;
    return call();
  }, [ensure]);

  const dialog = asking ? (
    <View confirm={confirmIdentity} prepare={prepareSignIn}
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

function ReauthDialog({ confirm, prepare, onDone, onCancel }: {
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
      actions={<Button onClick={onCancel} disabled={busy}>{t('common.cancel')}</Button>}>
      <button type="button" className="acct" onClick={() => { void run(); }} onFocus={prepare} onPointerEnter={prepare} disabled={busy} aria-busy={busy || undefined}>
        <span className="avatar sm" aria-hidden="true">{Array.from(profile.displayName)[0] ?? ''}</span>
        <span>
          <span className="acct-n">{busy ? t('web.reauthBusy') : t('web.reauthAcct')}</span>
          <span className="t2">{profile.displayName}</span>
          {profile.email ? <span className="t2">{maskEmail(profile.email)}</span> : null}
        </span>
      </button>
      {notice ? <p className="notice-line problem" role="alert">{t(notice)}</p> : null}
    </Dialog>
  );
}
