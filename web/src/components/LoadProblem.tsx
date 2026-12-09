import { ACCESS_LOGIN } from '../api';
import { useT } from '../i18n/I18nProvider';
import type { StringKey } from '../i18n/strings';
import { isOnline } from '../platform/online';
import { navigate } from '../router/router';
import { Button } from './Button';

/** What a failed read got: the client's failure (status null = no answer). */
export interface LoadFailure { status: number | null; code: string }

type Cause = 'offline' | 'access' | 'forbidden' | 'gone' | 'server' | 'tooMany' | 'noAnswer' | 'failed';

/** Why a read failed, as the person can act on it (design/web-v2 오류·빈 상태). */
export function causeOf(failure: LoadFailure | undefined): Cause {
  if (!isOnline()) return 'offline';
  if (!failure) return 'failed';
  if (failure.code === ACCESS_LOGIN) return 'access';
  if (failure.status === 403) return 'forbidden';
  if (failure.status === 404 || failure.status === 410) return 'gone';
  if (failure.status !== null && failure.status >= 500) return 'server';
  if (failure.status === 429) return 'tooMany';
  if (failure.status === null || failure.status === 408) return 'noAnswer';
  return 'failed';
}

const TEXT: Record<Cause, StringKey> = {
  offline: 'web.err.offline', access: 'web.err.access', forbidden: 'web.err.forbidden', gone: 'web.err.gone', server: 'web.err.server',
  tooMany: 'web.err.tooMany', noAnswer: 'web.err.noAnswer', failed: 'web.loadFailed',
};

/**
 * A read that failed, in the place its data would be: why, and the one thing to do next (design/web-v2 오류·빈 상태) —
 * “다시 시도” while trying again may help (offline, no answer, too many requests, the server's trouble), “새로 고침” when Access's login expired,
 * “일정으로 돌아가기” when it is not ours to see or no longer there. Announced here once (`alert`), not again elsewhere.
 */
/** What a failed load is said as (the v4 screens' state blocks too). */
export const loadProblemKey = (failure?: LoadFailure): StringKey => TEXT[causeOf(failure)];

export function LoadProblem({ failure, onRetry, className }: { failure?: LoadFailure; onRetry?(): void; className?: string }) {
  const t = useT();
  const cause = causeOf(failure);
  const away = cause === 'forbidden' || cause === 'gone';
  const action = cause === 'access' ? { label: t('web.err.reload'), run: () => window.location.reload() }
    : away ? { label: t('web.err.toSchedules'), run: () => navigate('/schedules') }
    : onRetry ? { label: t('exp.retry'), run: onRetry } : null;
  return (
    <div className={['notice-line', 'problem', 'load-problem', className].filter(Boolean).join(' ')} role="alert">
      <span>{t(TEXT[cause])}</span>
      {action ? <Button variant="text" size="sm" onClick={action.run}>{action.label}</Button> : null}
    </div>
  );
}
