/**
 * How the web reads an HTTP answer: the mirror of shared `protocol/ApiStatus.kt`, checked against the server's
 * `ApiStatus.json` golden (`pnpm test:contract`).
 * OK 2xx · REAUTH 401 (sign in again; the same key when the request is made again — the web sends nothing again by itself after
 * a 401, client.ts) · BACKOFF no answer/408/429/5xx (later, same key) ·
 * TERMINAL 403/404/410 (gone or not ours) · REJECTED anything else (the server read it and said no).
 */
export type ApiKind = 'OK' | 'REAUTH' | 'BACKOFF' | 'TERMINAL' | 'REJECTED';

export function classifyStatus(status: number | null): ApiKind {
  if (status === null) return 'BACKOFF';
  if (status >= 200 && status <= 299) return 'OK';
  if (status === 401) return 'REAUTH';
  if (status === 408 || status === 429 || status >= 500) return 'BACKOFF';
  if (status === 403 || status === 404 || status === 410) return 'TERMINAL';
  return 'REJECTED';
}
