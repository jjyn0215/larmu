import { useCallback, useEffect, useRef, useState } from 'react';
import { newIdempotencyKey, RECENT_SIGN_IN_CODES, type ApiClient } from '../api';
import { Button } from '../components/Button';
import { Icon } from '../components/Icon';
import { useT } from '../i18n/I18nProvider';
import type { StringKey } from '../i18n/strings';
import { useToast } from '../layout/Toaster';
import { isOnline } from '../platform/online';
import type { ApplyKind } from '../schedules/data';
import { dateIn } from '../schedules/format';
import { StatusIcon } from '../schedules/StatusLine';
import { useProfile } from '../session/SessionProvider';
import type { useRecentSignIn } from './recentSignIn';

export type Job =
  | { state: 'preparing'; jobId: string }
  | { state: 'ready'; jobId: string; expiresAt: number | null }
  /** [again]: the file of a ready job to fetch again (else “다시 시도” starts a new export). */
  | { state: 'failed'; why: StringKey; again?: { jobId: string; expiresAt: number | null } }
  | { state: 'expired' };

/** The server prepares exports once a minute (Housekeeping): ask often at first, then less. */
const pollDelay = (attempt: number) => (attempt < 20 ? 3_000 : 10_000);
const POLL_LIMIT = 100;
/** `larmu-export-YYYY-MM-DD.json`, the date in the account's display zone (W6: one file per day is told apart). */
export const exportFileName = (date: string) => `larmu-export-${date}.json`;

/**
 * “내 정보 내보내기” (design web.js accountPage + exportStatus, PRD FR-019): recent sign-in → `POST /account/export` →
 * job status until ready → the file (exactly as sent) saved as JSON. “다시 받기” works while the link lasts (15 minutes, G6);
 * after the 10-minute sign-in window it asks again (D8); after 15 minutes it says so and starts over with a new sign-in.
 */
export function ExportPanel({ api, recent, locked }: { api: ApiClient; recent: ReturnType<typeof useRecentSignIn>; locked: boolean }) {
  const t = useT();
  const { job, start, again, retry } = useExport(api, recent);
  return (
    <section className="panel glass" aria-labelledby="exp-h">
      <h2 id="exp-h">{t('data.export')}</h2>
      {job ? <ExportState job={job} onAgain={again} onRetry={retry} /> : null}
      <Button variant="primary" className="mt" icon="download" disabled={locked || job?.state === 'preparing'} onClick={() => { void start(); }}>{t('data.exportBtn')}</Button>
    </section>
  );
}

/**
 * The export's steps without its look (web v4 V2: the old panel and the v4 account screen share it): [job] is where it is,
 * [start] asks for a new export (a recent sign-in first), [again] fetches a ready file once more, [retry] what a failure
 * offers (the same file while it lasts, else a new export).
 */
export function useExport(api: ApiClient, recent: ReturnType<typeof useRecentSignIn>) {
  const t = useT();
  const toast = useToast();
  const { withRecentSignIn } = recent;
  const zone = useProfile().displayZoneId;
  const [job, setJob] = useState<Job | null>(null);
  const attempt = useRef<string | null>(null);
  const live = useRef(true);
  useEffect(() => { live.current = true; return () => { live.current = false; }; }, []);

  const download = useCallback(async (jobId: string, expiresAt: number | null) => {
    const r = await withRecentSignIn(() => api.exportFile(jobId));
    if (!live.current || r === null) return;
    if (r.ok && r.value.ready) {
      setJob({ state: 'ready', jobId, expiresAt });
      if (!saveFile(r.value.json, exportFileName(dateIn(zone, Date.now())))) setJob({ state: 'failed', why: 'web.exp.saveFailed' });
      return;
    }
    if (r.ok) { setJob({ state: 'preparing', jobId }); return; }
    if (r.status === 410) setJob({ state: 'expired' });
    // Still asked for a recent sign-in after confirming (review L3): say so; “다시 시도” asks again for this file.
    else if (RECENT_SIGN_IN_CODES.has(r.code)) setJob({ state: 'failed', why: 'web.exp.reauthAgain', again: { jobId, expiresAt } });
    else if (r.kind !== 'REAUTH') setJob({ state: 'failed', why: 'web.exp.failed', again: { jobId, expiresAt } });
  }, [api, withRecentSignIn]);

  // Preparing: read the job status (no sign-in needed) until it is ready, failed or gone.
  const jobId = job?.state === 'preparing' ? job.jobId : null;
  useEffect(() => {
    if (!jobId) return;
    let cancelled = false;
    let timer: ReturnType<typeof setTimeout> | undefined;
    const poll = async (n: number) => {
      const r = await api.exportStatus(jobId);
      if (cancelled) return;
      if (r.ok && r.value.status === 'READY') { void download(jobId, r.value.expiresAt ? Date.parse(r.value.expiresAt) : null); return; }
      if (r.ok && r.value.status === 'EXPIRED') { setJob({ state: 'expired' }); return; }
      if ((r.ok && r.value.status === 'FAILED') || (!r.ok && r.kind !== 'BACKOFF') || n >= POLL_LIMIT) { setJob({ state: 'failed', why: 'web.exp.failed' }); return; }
      timer = setTimeout(() => { void poll(n + 1); }, pollDelay(n));
    };
    timer = setTimeout(() => { void poll(0); }, pollDelay(0));
    return () => { cancelled = true; clearTimeout(timer); };
  }, [api, jobId, download]);

  // Ready: the link ends 15 minutes after it was ready.
  const readyUntil = job?.state === 'ready' ? job.expiresAt : null;
  useEffect(() => {
    if (readyUntil === null) return;
    const timer = setTimeout(() => setJob({ state: 'expired' }), Math.max(0, readyUntil - Date.now()));
    return () => clearTimeout(timer);
  }, [readyUntil]);

  const start = async () => {
    if (!isOnline()) { toast.show(t('web.offlineWrite')); return; }
    attempt.current ??= newIdempotencyKey();
    const key = attempt.current;
    const r = await withRecentSignIn(() => api.requestExport(key));
    if (!live.current || r === null) return;
    if (r.ok || r.kind !== 'BACKOFF') attempt.current = null; // an answered request: the next press is a new export
    if (r.ok) setJob({ state: 'preparing', jobId: r.value.jobId });
    else if (r.code === 'EXPORT_IN_PROGRESS') setJob({ state: 'failed', why: 'web.exp.inProgress' });
    else if (RECENT_SIGN_IN_CODES.has(r.code)) setJob({ state: 'failed', why: 'web.exp.reauthAgain' });
    else if (r.kind !== 'REAUTH') setJob({ state: 'failed', why: 'web.exp.failed' });
  };

  const fetchAgain = (target: { jobId: string; expiresAt: number | null }) => {
    if (target.expiresAt !== null && Date.now() >= target.expiresAt) { setJob({ state: 'expired' }); return; }
    if (!isOnline()) { toast.show(t('web.offlineWrite')); return; }
    void download(target.jobId, target.expiresAt);
  };
  const again = () => { if (job?.state === 'ready') fetchAgain(job); };
  const retry = () => { if (job?.state === 'failed' && job.again) fetchAgain(job.again); else void start(); };
  return { job, start, again, retry };
}

/** What the export's state says and which way it goes on (both looks show the same words and buttons). */
export function exportStateText(job: Job): { kind: ApplyKind; text: StringKey; action: 'again' | 'retry' | 'reauth' | null } {
  const [kind, text]: [ApplyKind, StringKey] = job.state === 'preparing' ? ['saved', 'web.exp.preparing'] : job.state === 'ready' ? ['applied', 'web.exp.ready']
    : job.state === 'expired' ? ['off', 'exp.expired'] : ['failed', job.why];
  return { kind, text, action: job.state === 'ready' ? 'again' : job.state === 'expired' ? 'reauth' : job.state === 'failed' ? 'retry' : null };
}

function ExportState({ job, onAgain, onRetry }: { job: Job; onAgain(): void; onRetry(): void }) {
  const t = useT();
  const { kind, text } = exportStateText(job);
  return (
    <div className="export-state" role="status">
      <StatusIcon kind={kind} />
      <span>{t(text)}</span>
      {job.state === 'ready' ? <Button size="sm" variant="text" onClick={onAgain}><Icon name="download" size={18} />{t('exp.again')}</Button> : null}
      {job.state === 'failed' || job.state === 'expired'
        ? <Button size="sm" variant="text" onClick={onRetry}>{t(job.state === 'expired' ? 'exp.reauth' : 'exp.retry')}</Button> : null}
    </div>
  );
}

/** Saves the export as the server sent it (no re-encoding). */
export function saveFile(json: string, name: string): boolean {
  try {
    const url = URL.createObjectURL(new Blob([json], { type: 'application/json' }));
    const a = document.createElement('a');
    a.href = url;
    a.download = name;
    a.rel = 'noopener';
    a.hidden = true;
    document.body.append(a);
    a.click();
    a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 10_000);
    return true;
  } catch {
    return false;
  }
}
