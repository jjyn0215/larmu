import type { z } from 'zod';
import * as S from './schemas';
import { classifyStatus, type ApiKind } from './status';
import { randomUuid } from './uuid';

/*
 * Web client for `/api/v1` (PRD 7.2, P9). The session is the HttpOnly cookie the server sets (same origin through Caddy, the
 * browser sends it); the web stores no token (W1). Writes carry `X-CSRF-Token` — kept in memory only: the token of the session
 * the page works in ([SessionPort]; without one, from the sign-in answer or `GET /sessions/csrf`) — and the caller's
 * Idempotency-Key, reused when the same write is made again. Answers are read with the zod schemas and judged by
 * `classifyStatus` (shared ApiStatus).
 */

export type ApiResult<T> =
  | { ok: true; value: T; status: number; replayed: boolean }
  | { ok: false; status: number | null; kind: ApiKind; code: string; error?: S.ApiErrorBody; retryAfterMs?: number };

/** A 2xx whose body does not match its schema: treated as no answer (the same key repeats it). */
export const UNREADABLE_ANSWER = 'UNREADABLE_ANSWER';
/** The answer is about another account than the signed-in one (S1-c: drop it). */
export const USER_MISMATCH = 'USER_MISMATCH';
export const PAGING_STALLED = 'PAGING_STALLED';
export const NO_ANSWER = 'NO_ANSWER';
/**
 * A redirect instead of an answer (web v2 step 6): the API itself never redirects, so it is what sits in front of it — Cloudflare
 * Access whose login expired — asking for a sign-in in the page, which a fetch cannot do. Nothing reached the server: like no
 * answer (a write repeats later with the same key), but the cure is reloading the page.
 */
export const ACCESS_LOGIN = 'ACCESS_LOGIN';

const UNSAFE = new Set(['POST', 'PUT', 'PATCH', 'DELETE']);
/**
 * A 401 here is the answer itself, never news of the session: signing in (`/sessions/web`, a bad ID token is 401
 * INVALID_ID_TOKEN) is not about one, and signing out of a session that already ended is done anyway.
 */
const NO_RELOGIN = new Set(['/sessions/web', '/sessions/revoke', '/account/enroll']);
/** Unauthenticated writes: no session yet, so no CSRF token (the server checks the ID token). */
const NO_CSRF = new Set(['/sessions/web', '/account/enroll']);
/**
 * A browser's QR sign-in (web-qr): no session yet — the poll secret is the proof (`Authorization: Pairing`), so no CSRF token
 * and a 401 is the answer (PAIRING_UNAUTHORIZED), never news of a session. Its writes only: the create and a pairing's complete
 * and cancel (the status is a GET, `relogin: false`); a signed-in phone's `/pairings/preview` and `/pairings/approve` keep both.
 */
const PAIRING_PATH = /^\/pairings\/(web|[^/]+\/(complete|cancel))$/;
const noCsrf = (path: string) => NO_CSRF.has(path) || PAIRING_PATH.test(path);
/**
 * 401s of a live session that a new session would not fix: the rights API wants a recent Google sign-in (D8,
 * `POST /sessions/reauth`), which `/sessions/web` does not give. The caller asks for it (W5).
 */
export const RECENT_SIGN_IN_CODES: ReadonlySet<string> = new Set(['REAUTH_REQUIRED', 'REAUTH_STALE']);
const KEY_SHAPE = /^[A-Za-z0-9._:-]{8,128}$/;

/**
 * Whether a 401 may mean “this session ended” (the session looks into it). Not for the paths above, the rights API's
 * recent-sign-in answers, the deletion status (no session, its status token) or `/sessions/reauth` unless the session itself is
 * gone (UNAUTHENTICATED; its REAUTH_STALE or a bad ID token is the answer, W5 review L2).
 */
function mayRelogin(path: string, code: string | undefined): boolean {
  if (NO_RELOGIN.has(path) || PAIRING_PATH.test(path) || RECENT_SIGN_IN_CODES.has(code ?? '') || /^\/account\/deletion\/[^/]+$/.test(path)) return false;
  // S1-d 14.4: SESSION_REVOKED (replaced by a newer web sign-in) ends the session as well; the session hook shows its reason.
  return path !== '/sessions/reauth' || code === 'UNAUTHENTICATED' || code === 'SESSION_REVOKED';
}

export type Query = Record<string, string | number | boolean | null | undefined>;

export interface RequestOptions<T> {
  body?: unknown;
  /** Required on writes the server keeps a receipt for; one per logical write (`newIdempotencyKey`), reused on retries. */
  idempotencyKey?: string;
  query?: Query;
  /** null: an answer without body (204). */
  schema: z.ZodType<T> | null;
  /** Extra request headers (the deletion status token). */
  headers?: Record<string, string>;
  /** No answer by then → NO_ANSWER (default [REQUEST_TIMEOUT_MS]). */
  timeoutMs?: number;
  /**
   * false: a 401 is this request's answer, never news of the session — the requests the session's own question is made of (the
   * profile after the CSRF token) would otherwise ask the question again (W1·W2 review R1: only those, not every request then).
   */
  relogin?: false;
  /**
   * The account (userId) this request is for (Codex H1): sent as `X-Expected-User` on it and on its repeat, and the server
   * answers 409 [ACCOUNT_MISMATCH] — nothing done — when the browser's cookie session is another account's by then (another tab
   * signed in after this page last asked).
   */
  expectUser?: string;
  /** Sent even as the page goes away (`fetch` keepalive): a QR sign-in's cancel when the tab closes. */
  keepalive?: true;
  /** Dropped when this aborts (a QR sign-in's long-poll as its tab is hidden): the answer is then NO_ANSWER. */
  signal?: AbortSignal;
}

/** For the account a request names in `expectUser`, the browser's session is now another account's (409, Codex H1). */
export const ACCOUNT_MISMATCH = 'ACCOUNT_MISMATCH';

/**
 * How a 401 reads when the page says nothing of its own about the session ([SessionPort.unauthorized] false): the request was
 * not done, and nobody else will say so — not REAUTH (which the pages leave to the session's dialog), but “no answer”: the
 * caller shows the failure, and making the request again (the same key) is right. The status and the server's code stay.
 */
export const UNSAID_401: ApiKind = 'BACKOFF';

/**
 * The session the page works in, as far as a request needs it (session/sessionCore.ts; 5th round). A request is about the
 * session it went out in, and the browser's cookie may hold another by the time its answer arrives (signed out, signed in
 * again, another account — in any tab): so each request notes its session's generation and carries that session's CSRF token,
 * and what an answer says about the session is handed back with the generation. A 401 is never followed by sending the request
 * again; a refused CSRF token is, once, only while the session is still the same.
 */
export interface SessionPort {
  /** The session's generation and its CSRF token (null: no session), read together as each request goes out. */
  now(): { generation: number; csrf: string | null };
  /**
   * A request that went out in [generation] was answered 401 ([error]: its body). True: the page itself says what became of the
   * session — it ended (why, or “sign in again”), or it is no longer the one the request was made in — so the request's failure
   * needs no words of its own (REAUTH). False: the cookie, asked anew, did not say the session is over — the failure is the
   * caller's to show ([UNSAID_401]).
   */
  unauthorized(error: S.ApiErrorBody | undefined, generation: number): Promise<boolean>;
  /**
   * A write that went out in [generation] was refused for its CSRF token (403 CSRF_REQUIRED). True: the cookie, asked anew, still
   * holds that generation's session — the write may go once more.
   */
  refused(generation: number): Promise<boolean>;
}

export interface ApiClientOptions {
  /** `/api/v1` (Caddy keeps the prefix); `VITE_API_BASE_URL` overrides it in development. */
  baseUrl?: string;
  fetch?: typeof fetch;
  /**
   * The page's session. Without it (a client on its own: tests) there is one generation, the token is fetched when a write needs
   * it and once more when it is refused, and a 401 is returned as REAUTH.
   */
  session?: SessionPort;
  /** A request met Access's login redirect (`ACCESS_LOGIN`): the page should say so once (the session's band). */
  onAccessLogin?: () => void;
}

/** Also on a plain-HTTP origin, where `crypto.randomUUID` is missing (uuid.ts). */
export const newIdempotencyKey = (): string => randomUuid();

/**
 * Every request ends (W6, a release blocker from the W9·W10 review): without an answer in this long it is `NO_ANSWER` — the same
 * as a dropped connection, so a write can be sent again with the same key. A hung request would otherwise hold whatever waits on
 * it (the ring plan's one-at-a-time reads, a button's busy state). The SSE stream is not a request of this client.
 */
export const REQUEST_TIMEOUT_MS = 30_000;
/** The export file may be large: longer. */
export const EXPORT_TIMEOUT_MS = 120_000;

export class ApiClient {
  readonly baseUrl: string;
  private readonly fetcher: typeof fetch;
  private readonly session?: SessionPort;
  private readonly onAccessLogin?: () => void;
  /** The token of a client on its own (no [SessionPort]). */
  private csrfToken: string | null = null;

  constructor(options: ApiClientOptions = {}) {
    this.baseUrl = (options.baseUrl ?? '/api/v1').replace(/\/+$/, '');
    this.fetcher = options.fetch ?? ((input, init) => fetch(input, init));
    this.session = options.session;
    this.onAccessLogin = options.onAccessLogin;
  }

  /** Forget the CSRF token of a client on its own (sign-out). With a [SessionPort] the token is the session's, not kept here. */
  clearSession(): void {
    this.csrfToken = null;
  }

  async request<T>(method: string, path: string, options: RequestOptions<T>): Promise<ApiResult<T>> {
    return this.read(await this.exchange(method, path, options), options.schema);
  }

  /**
   * One request, and at most one repeat (5th round). The repeat is for a refused CSRF token only, same key, and only while the
   * session is still the one the request went out in ([SessionPort.refused]). A 401 is never followed by a repeat: the session
   * the request was made in is gone, and what was asked of it is not done in another — the session looks into what the 401
   * means ([SessionPort.unauthorized]) and the caller gets the failure.
   */
  private async exchange(method: string, path: string, options: Omit<RequestOptions<unknown>, 'schema'>): Promise<Raw> {
    const key = options.idempotencyKey;
    if (key !== undefined && !KEY_SHAPE.test(key)) throw new Error('Idempotency-Key must match ' + KEY_SHAPE.source);
    let answer = await this.send(method, path, options);
    if (answer.status === 403 && answer.error?.code === 'CSRF_REQUIRED'
      && (await (this.session ? this.session.refused(answer.sent) : this.refreshCsrf()))) {
      answer = await this.send(method, path, options);
    }
    if (answer.status === 401 && this.session && options.relogin !== false && mayRelogin(path, answer.error?.code)
      && !(await this.session.unauthorized(answer.error, answer.sent))) {
      answer = { ...answer, unsaid: true };
    }
    return answer;
  }

  /** fetch with this client's deadline: aborted when it passes (or [dropped] aborts), the body read included. */
  private async within<T>(ms: number, run: (signal: AbortSignal) => Promise<T>, dropped?: AbortSignal): Promise<T> {
    const deadline = new AbortController();
    const timer = setTimeout(() => deadline.abort(), ms);
    const drop = () => deadline.abort();
    if (dropped?.aborted) deadline.abort();
    dropped?.addEventListener('abort', drop);
    try {
      return await run(deadline.signal);
    } finally {
      clearTimeout(timer);
      dropped?.removeEventListener('abort', drop);
    }
  }

  private async send(method: string, path: string, options: Omit<RequestOptions<unknown>, 'schema'>): Promise<Raw> {
    const headers: Record<string, string> = { ...options.headers, Accept: 'application/json' };
    if (options.body !== undefined) headers['Content-Type'] = 'application/json';
    if (options.idempotencyKey) headers['Idempotency-Key'] = options.idempotencyKey;
    if (options.expectUser) headers['X-Expected-User'] = options.expectUser;
    const needsToken = UNSAFE.has(method) && !noCsrf(path);
    if (needsToken && !this.session && this.csrfToken === null) await this.refreshCsrf();
    // As the request goes out: the session it is made in, and that session's token — never another's.
    const session = this.session?.now();
    const csrf = session ? session.csrf : this.csrfToken;
    if (needsToken && csrf !== null) headers['X-CSRF-Token'] = csrf;
    const sent = session?.generation ?? 0;
    try {
      return await this.within(options.timeoutMs ?? REQUEST_TIMEOUT_MS, async (signal) => {
        const response = await this.fetcher(this.baseUrl + path + queryString(options.query), {
          method, headers, credentials: 'same-origin', body: options.body === undefined ? undefined : JSON.stringify(options.body), signal,
          redirect: 'manual', ...(options.keepalive ? { keepalive: true } : {}),
        });
        if (response.type === 'opaqueredirect') {
          this.onAccessLogin?.();
          return { status: null, text: '', headers: null, error: undefined, code: ACCESS_LOGIN, sent };
        }
        const text = await response.text();
        return { status: response.status, text, headers: response.headers, error: errorBody(response.status, text), sent };
      }, options.signal);
    } catch {
      return { status: null, text: '', headers: null, error: undefined, sent };
    }
  }

  private read<T>(raw: Raw, schema: z.ZodType<T> | null): ApiResult<T> {
    const kind = raw.unsaid ? UNSAID_401 : classifyStatus(raw.status);
    if (kind !== 'OK') {
      const retryAfter = Number(raw.headers?.get('Retry-After') ?? NaN);
      return {
        ok: false, status: raw.status, kind, code: raw.code ?? (raw.status === null ? NO_ANSWER : raw.error?.code ?? `HTTP_${raw.status}`), error: raw.error,
        retryAfterMs: Number.isFinite(retryAfter) && retryAfter >= 0 ? retryAfter * 1000 : undefined,
      };
    }
    const replayed = raw.headers?.get('Idempotency-Replayed') === 'true';
    if (schema === null) return { ok: true, value: undefined as T, status: raw.status!, replayed };
    let json: unknown;
    try { json = JSON.parse(raw.text); } catch { return unreadable(); }
    const parsed = schema.safeParse(json);
    return parsed.success ? { ok: true, value: parsed.data, status: raw.status!, replayed } : unreadable();
  }

  /**
   * `GET /sessions/csrf` for a client on its own (no [SessionPort]), keeping the token; false when there is no session (signed
   * out) or no answer says so.
   */
  async refreshCsrf(): Promise<boolean> {
    const answer = await this.csrfAnswer();
    if (answer.session !== 'in') return false;
    this.csrfToken = answer.csrf;
    return true;
  }

  /** [csrfAnswer] in one word. */
  async csrfSession(): Promise<'in' | 'out' | 'unknown'> {
    return (await this.csrfAnswer()).session;
  }

  /**
   * `GET /sessions/csrf`: `in` with the session's token — handed to the one who asked, not kept here (an answer that comes late
   * must not put an older session's token over a newer one's: the session keeps its own, sessionCore.ts); `out` only when the API
   * itself answered 401 (JSON with a code), with that body: why there is no session (`SESSION_REVOKED` and its reason, S1-d);
   * `unknown` for anything else (no answer in time, offline, a proxy's page, Access's sign-in, 5xx), which says nothing about the
   * session (Codex H2: the sign-in hint is not changed by those).
   */
  async csrfAnswer(): Promise<{ session: 'in'; csrf: string } | { session: 'out'; error: S.ApiErrorBody } | { session: 'unknown' }> {
    try {
      return await this.within(REQUEST_TIMEOUT_MS, async (signal) => {
        const response = await this.fetcher(this.baseUrl + '/sessions/csrf', {
          method: 'GET', headers: { Accept: 'application/json' }, credentials: 'same-origin', signal, redirect: 'manual',
        });
        // Access's login instead of the API (opening the app, following another tab's sign-in): not “no session” — say so.
        if (response.type === 'opaqueredirect') { this.onAccessLogin?.(); return { session: 'unknown' as const }; }
        if (response.status === 401) {
          const error = errorBody(401, await response.text());
          return error ? { session: 'out' as const, error } : { session: 'unknown' as const };
        }
        if (!response.ok) return { session: 'unknown' as const };
        const parsed = S.CsrfResponse.safeParse(JSON.parse(await response.text()));
        if (!parsed.success) return { session: 'unknown' as const };
        return { session: 'in' as const, csrf: parsed.data.csrfToken };
      });
    } catch {
      return { session: 'unknown' };
    }
  }

  // ------------------------------------------------------------------ session / account

  /**
   * `POST /sessions/web` with a fresh Firebase ID token: the server sets the cookie. A client on its own keeps the answer's CSRF
   * token; with a [SessionPort] the session asks the cookie whose session it is now and takes the token from that answer (the
   * pages of the account before may still be making requests: they must not carry the new session's token).
   * [deviceName]: this browser's name for its device row (“Chrome · Windows”, `WebSessionRequest.deviceName` since S1-d3), sent
   * only when known.
   */
  async signIn(idToken: string, deviceName?: string | null): Promise<ApiResult<z.infer<typeof S.WebSessionResponse>>> {
    const body = deviceName ? { idToken, deviceName } : { idToken };
    const result = await this.request('POST', '/sessions/web', { body, schema: S.WebSessionResponse });
    if (result.ok && !this.session) this.csrfToken = result.value.csrfToken;
    return result;
  }
  /** Ends this session on the server; the client forgets it only when the server did (or had: 401) — otherwise it may retry. */
  async signOut(key: string) {
    const result = await this.request('POST', '/sessions/revoke', { body: { scope: 'CURRENT' }, idempotencyKey: key, schema: null });
    if (result.ok || result.status === 401) this.clearSession();
    return result;
  }
  /**
   * Web sign-up (user decision 2026-10-23, Kotlin `LarmuApi.enroll`): a fresh Google ID token, the 16+ self-confirmation and
   * the policy versions → the account (ProfileDto). For an existing account it only records the versions again. No session:
   * `signIn` with the same token follows.
   */
  enroll(body: S.EnrollRequest) { return this.request('POST', '/account/enroll', { body, schema: S.ProfileDto }); }
  /** Recent Google sign-in for the rights API (D8). */
  reauth(idToken: string) { return this.request('POST', '/sessions/reauth', { body: { idToken }, schema: S.ReauthResponse }); }
  /**
   * A browser's QR sign-in (web-qr, shared `Pairing.kt`): a pairing for this browser ([deviceName]: its name, as at a Google
   * sign-in), its state (a long-poll of up to [wait] seconds that answers at once when the state is not [seen]), the completion
   * once a phone approved it (the server sets the session cookie, as `POST /sessions/web`) and its cancel. [secret] is the
   * pairing's poll secret, kept in the page's memory only.
   */
  createPairing(deviceName?: string | null) {
    return this.request('POST', '/pairings/web', { body: deviceName ? { deviceName } : {}, schema: S.PairingCreated, relogin: false });
  }
  pairingStatus(pairingId: string, secret: string, seen: S.PairingStateName, wait: number, signal?: AbortSignal) {
    return this.request('GET', `/pairings/${seg(pairingId)}`, { query: { wait, seen }, headers: { Authorization: `Pairing ${secret}` },
      schema: S.PairingStatus, relogin: false, timeoutMs: (wait + 10) * 1000, signal });
  }
  completePairing(pairingId: string, secret: string) {
    return this.request('POST', `/pairings/${seg(pairingId)}/complete`, { headers: { Authorization: `Pairing ${secret}` },
      schema: S.WebSessionResponse, relogin: false });
  }
  cancelPairing(pairingId: string, secret: string, options: { keepalive?: true } = {}) {
    return this.request('POST', `/pairings/${seg(pairingId)}/cancel`, { headers: { Authorization: `Pairing ${secret}` }, schema: null,
      relogin: false, keepalive: options.keepalive });
  }
  /** [relogin] false: while signing in (its 401 is the answer, R1). */
  profile(options: { relogin?: false } = {}) { return this.request('GET', '/account/profile', { schema: S.ProfileDto, relogin: options.relogin }); }
  updatePreferences(body: S.PreferencesUpdate, key: string) { return this.request('PATCH', '/account/preferences', { body, idempotencyKey: key, schema: S.ProfileDto }); }
  updateProfile(body: S.ProfileUpdate, key: string) { return this.request('PATCH', '/account/profile', { body, idempotencyKey: key, schema: S.ProfileDto }); }
  accountData() { return this.request('GET', '/account/data', { schema: S.AccountData }); }
  requestExport(key: string) { return this.request('POST', '/account/export', { body: {}, idempotencyKey: key, schema: S.JobAccepted }); }
  exportStatus(jobId: string) { return this.request('GET', `/account/export/${seg(jobId)}/status`, { schema: S.JobStatus }); }
  /**
   * `GET /account/export/{jobId}` (Kotlin `LarmuApi.exportFile`): 200 is the file, kept exactly as sent (save it unchanged);
   * 202 is the job status while it is prepared. Needs the recent sign-in (D8); 410 EXPORT_EXPIRED after the 15 minutes.
   */
  async exportFile(jobId: string): Promise<ApiResult<{ ready: true; json: string } | { ready: false; job: z.infer<typeof S.JobStatus> }>> {
    const raw = await this.exchange('GET', `/account/export/${seg(jobId)}`, { timeoutMs: EXPORT_TIMEOUT_MS });
    if (raw.status === 200) return { ok: true, value: { ready: true, json: raw.text }, status: 200, replayed: false };
    const job = this.read(raw, S.JobStatus);
    return job.ok ? { ...job, value: { ready: false, job: job.value } } : job;
  }
  requestDeletion(body: S.DeletionRequest, key: string) { return this.request('POST', '/account/deletion', { body, idempotencyKey: key, schema: S.JobAccepted }); }
  /** Works after the account's sessions are gone: the one-time status token from the deletion answer is the capability. */
  deletionStatus(jobId: string, statusToken: string) {
    return this.request('GET', `/account/deletion/${seg(jobId)}`, { headers: { 'X-Deletion-Token': statusToken }, schema: S.JobStatus });
  }

  // ------------------------------------------------------------------ devices

  devices() { return this.request('GET', '/devices', { schema: S.DeviceList }); }
  /** Receiving off (G4: the phone learns it through DEVICE_DISABLED; the web does not turn it on, W5) and the device name (G3). */
  updateDevice(deviceId: string, body: S.DeviceUpdate, key: string) {
    return this.request('PATCH', `/devices/${seg(deviceId)}`, { body, idempotencyKey: key, schema: S.DeviceDto });
  }
  deleteDevice(deviceId: string, key: string) { return this.request('DELETE', `/devices/${seg(deviceId)}`, { idempotencyKey: key, schema: null }); }
  /**
   * G12 “다시 보내기” (Kotlin `LarmuApi.resyncDevice`): asks that own alarm device to re-read its alarms and report what it
   * applied; nothing else changes. 204; 422 for a web row or a device not receiving; 429 past 3 per device in 10 minutes.
   */
  resyncDevice(deviceId: string, key: string) { return this.request('POST', `/devices/${seg(deviceId)}/resync`, { idempotencyKey: key, schema: null }); }
  /**
   * S1-d “이 브라우저에서 울리기” registration (`PUT /devices/{id}/ringer`): on only from that browser's own session; off from any
   * of my sessions. 422 RINGER_LIMIT_EXCEEDED carries `activeRingers`; 403 RINGER_SELF_ONLY; 422 RINGER_WEB_ONLY.
   */
  setRinger(deviceId: string, enabled: boolean, key: string) {
    return this.request('PUT', `/devices/${seg(deviceId)}/ringer`, { body: { enabled }, idempotencyKey: key, schema: S.DeviceDto });
  }

  // ------------------------------------------------------------------ groups / invites

  groups() { return this.request('GET', '/groups', { schema: S.GroupList }); }
  group(groupId: string) { return this.request('GET', `/groups/${seg(groupId)}`, { schema: S.GroupDetail }); }
  createGroup(body: S.GroupCreate, key: string) { return this.request('POST', '/groups', { body, idempotencyKey: key, schema: S.GroupDto }); }
  updateGroup(groupId: string, body: S.GroupUpdate, key: string) { return this.request('PATCH', `/groups/${seg(groupId)}`, { body, idempotencyKey: key, schema: S.GroupDto }); }
  /** The Owner alone deletes the group (PRD rev 13): 204; 422 GROUP_NOT_EMPTY while anyone else is in it. */
  deleteGroup(groupId: string, key: string) { return this.request('DELETE', `/groups/${seg(groupId)}`, { idempotencyKey: key, schema: null }); }
  createInvite(groupId: string, body: S.InviteCreate, key: string) {
    return this.request('POST', `/groups/${seg(groupId)}/invites`, { body, idempotencyKey: key, schema: S.InviteCreated });
  }
  invites(groupId: string) { return this.request('GET', `/groups/${seg(groupId)}/invites`, { schema: S.InviteList }); }
  revokeInvite(inviteId: string, key: string) { return this.request('DELETE', `/invites/${seg(inviteId)}`, { idempotencyKey: key, schema: null }); }
  /** The invite token travels in the body only (it is in the URL fragment, never sent or logged). */
  previewInvite(token: string) { return this.request('POST', '/invites/preview', { body: { token }, schema: S.InvitePreview }); }
  acceptInvite(token: string, key: string) { return this.request('POST', '/invites/accept', { body: { token }, idempotencyKey: key, schema: S.GroupDto }); }
  successionPreview(groupId: string) { return this.request('GET', `/groups/${seg(groupId)}/succession-preview`, { schema: S.SuccessionPreview }); }
  updateMemberRole(groupId: string, userId: string, role: 'OWNER' | 'ADMIN' | 'MEMBER', key: string) {
    return this.request('PATCH', `/groups/${seg(groupId)}/members/${seg(userId)}`, { body: { role }, idempotencyKey: key, schema: S.GroupDetail });
  }
  /** An Owner names the successor shown, or closes it (`archive`, 422 ARCHIVE_NOT_ALLOWED while the preview names someone). */
  leaveGroup(groupId: string, key: string, choice: { successorUserId?: string; archive?: boolean } = {}) {
    return this.request('DELETE', `/groups/${seg(groupId)}/members/me`, {
      idempotencyKey: key, schema: null, query: { successorUserId: choice.successorUserId, archive: choice.archive ? 'true' : undefined },
    });
  }
  setSharing(groupId: string, body: S.SharingUpdate, key: string) {
    return this.request('PUT', `/groups/${seg(groupId)}/members/me/sharing`, { body, idempotencyKey: key, schema: S.SharingDto });
  }
  groupOccurrences(groupId: string, query: { date?: string; cursor?: number; limit?: number } & S.ViewQuery = {}) {
    return this.request('GET', `/groups/${seg(groupId)}/occurrences`, { query, schema: S.GroupOccurrencesPage });
  }

  // ------------------------------------------------------------------ alarms / plans / actions

  alarms(query: { cursor?: string; limit?: number } = {}) { return this.request('GET', '/alarms', { query, schema: S.AlarmList }); }
  alarm(alarmId: string) { return this.request('GET', `/alarms/${seg(alarmId)}`, { schema: S.AlarmDto }); }
  alarmDevices(alarmId: string) { return this.request('GET', `/alarms/${seg(alarmId)}/devices`, { schema: S.AlarmDeviceList }); }
  /** [account.expectUser]: only in that account (실행 취소 of a delete, Codex H1). */
  createAlarm(body: S.AlarmCreate, key: string, account: { expectUser?: string } = {}) {
    return this.request('POST', '/alarms', { body, idempotencyKey: key, schema: S.AlarmDto, expectUser: account.expectUser });
  }
  updateAlarm(alarmId: string, body: S.AlarmUpdate, key: string) { return this.request('PATCH', `/alarms/${seg(alarmId)}`, { body, idempotencyKey: key, schema: S.AlarmDto }); }
  deleteAlarm(alarmId: string, baseRevision: string, key: string) {
    return this.request('DELETE', `/alarms/${seg(alarmId)}`, { query: { baseRevision }, idempotencyKey: key, schema: S.AlarmDto });
  }
  alarmPlan(alarmId: string, query: { from?: string; to?: string } & S.ViewQuery = {}) {
    return this.request('GET', `/alarms/${seg(alarmId)}/plan`, { query, schema: S.AlarmPlanProjection });
  }
  /** One page of `/plan`; `fetchPlan` (plans.ts) follows a truncated answer. */
  planPage(query: { from?: string; to?: string } & S.ViewQuery = {}) { return this.request('GET', '/plan', { query, schema: S.SchedulePlanResponse }); }
  /** One page of `/ring-plan`; `fetchRingPlan` (plans.ts) follows a truncated answer and checks the account. */
  ringPlanPage(query: { from?: string; to?: string } & S.ViewQuery = {}) { return this.request('GET', '/ring-plan', { query, schema: S.RingPlanResponse }); }
  today(query: S.ViewQuery = {}) { return this.request('GET', '/today', { query, schema: S.TodayResponse }); }
  /**
   * Join or leave a group alarm (W4, Kotlin `LarmuApi.setParticipation`): the whole participation with `baseRevision` (D6 CAS;
   * 409 REVISION_CONFLICT carries the server's `participation`). Leaving ends both remote consents on the server.
   */
  setParticipation(alarmId: string, body: S.ParticipationUpdate, key: string, account: { expectUser?: string } = {}) {
    return this.request('PUT', `/alarms/${seg(alarmId)}/participation`, { body, idempotencyKey: key, schema: S.ParticipationDto, expectUser: account.expectUser });
  }
  /** D9: the web only turns remote permissions off. */
  revokeConsent(alarmId: string, body: S.ConsentRevokeRequest, key: string) {
    return this.request('POST', `/alarms/${seg(alarmId)}/consents/revoke`, { body, idempotencyKey: key, schema: S.ParticipationDto });
  }
  /** Web SELF action (S1-c C2); build the body with `selfAction` (actions.ts). Its actionId is the Idempotency-Key. */
  act(occurrenceId: string, body: S.OccurrenceActionRequest) {
    return this.request('POST', `/occurrences/${seg(occurrenceId)}/actions`, { body, idempotencyKey: body.actionId, schema: S.ActionResponse });
  }
  history(query: { cursor?: number; limit?: number } = {}) { return this.request('GET', '/history/me', { query, schema: S.HistoryPage }); }
  syncPage(cursor: string, limit?: number) { return this.request('GET', '/sync', { query: { cursor, limit }, schema: S.SyncPage }); }
}

/**
 * [sent]: the session's generation ([SessionPort.now]) as the request went out. [unsaid]: a 401 the session did not take for its
 * end ([UNSAID_401]).
 */
type Raw = { status: number | null; text: string; headers: Headers | null; error: S.ApiErrorBody | undefined; code?: string; sent: number; unsaid?: boolean };

function errorBody(status: number, text: string): S.ApiErrorBody | undefined {
  if (status >= 200 && status <= 299) return undefined;
  try {
    const parsed = S.ApiError.safeParse(JSON.parse(text));
    return parsed.success ? parsed.data : undefined;
  } catch {
    return undefined;
  }
}

function unreadable<T>(): ApiResult<T> {
  return { ok: false, status: null, kind: 'BACKOFF', code: UNREADABLE_ANSWER };
}

function queryString(query?: Query): string {
  if (!query) return '';
  const params = new URLSearchParams();
  for (const [name, value] of Object.entries(query)) if (value !== undefined && value !== null) params.append(name, String(value));
  const text = params.toString();
  return text ? '?' + text : '';
}

const seg = (id: string) => encodeURIComponent(id);
