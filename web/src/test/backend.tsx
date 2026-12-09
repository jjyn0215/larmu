/**
 * A fake `/api/v1` for app-level tests (W1~W5): cookie session on/off, profile, groups, alarms, `/plan`, per-alarm plan and
 * devices, own devices, recent sign-in, export and deletion, plus a per-test hook for anything else. Requests are recorded (api/testing fakeFetch).
 */
import { act, fireEvent, render, within } from '@testing-library/react';
import { StrictMode, type ReactNode } from 'react';
import { fakeFetch, type Answer, type Seen } from '../api/testing';
import { AppRoutes, UiV4Context } from '../app/App';
import type { Lang } from '../i18n/strings';
import { ShellStatusContext, type ShellStatus } from '../layout/shellStatus';
import { ToastProvider } from '../layout/Toaster';
import type { IdTokenSource } from '../session/googleSignIn';
import { SignInError } from '../session/googleSignIn';
import { RingingEnvContext, type RingingEnv } from '../ringing/env';
import type { ChannelLike } from '../ringing/leader';
import { SessionProvider } from '../session/SessionProvider';
import { Providers } from './dom';

export const USER_ID = '11111111-1111-4111-8111-111111111111';
export const OTHER_USER = '22222222-2222-4222-8222-222222222222';
export const GROUP_ID = '33333333-3333-4333-8333-333333333333';

export const profile = (userId = USER_ID, name = '지민') => ({
  userId, displayName: name, email: 'jimin@example.com', uiLanguage: 'ko', formatLocale: 'ko-KR', displayZoneId: 'Asia/Seoul', hourCycle: 'H23',
  termsVersion: '1', privacyVersion: '1', profileRevision: '1',
});

export const errorBody = (code: string, extra: Record<string, unknown> = {}) => ({ code, messageKey: `error.${code}`, requestId: 'r-1', ...extra });

export function alarm(id: string, o: { title?: string; time?: string; days?: number; zone?: string; enabled?: boolean; groupId?: string; optedIn?: boolean; rev?: string; canEdit?: boolean; by?: string; startDate?: string;
  allowRemoteDismiss?: boolean; allowRemoteSnooze?: boolean; dismissScope?: string } = {}) {
  return {
    definition: {
      alarmId: id, scope: o.groupId ? 'GROUP' : 'PERSONAL', ownerUserId: o.groupId ? undefined : USER_ID, groupId: o.groupId, title: o.title ?? 'Wake', revision: o.rev ?? '12',
      schedule: { scheduleVersion: '1', effectiveAt: '2026-10-01T00:00:00Z', localTime: o.time ?? '07:00', weekdays: o.days ?? 31, zoneId: o.zone ?? 'Asia/Seoul',
        startDate: o.startDate ?? '2026-10-01', enabled: o.enabled ?? true },
      updatedAt: '2026-10-20T00:00:00Z', ...(o.by ? { updatedByDisplayName: o.by } : {}),
    },
    participation: { alarmId: id, userId: USER_ID, optedIn: o.optedIn ?? true, revision: '1', snoozeMinutes: 5, dismissScope: o.dismissScope ?? 'SELF_DEVICES', snoozeScope: 'SELF_DEVICES',
      allowRemoteDismiss: o.allowRemoteDismiss ?? false, allowRemoteSnooze: o.allowRemoteSnooze ?? false, dismissConsentEpoch: '1', snoozeConsentEpoch: '1' },
    canEdit: o.canEdit ?? true,
  };
}

export const group = (role = 'OWNER', name = '우리 가족', extra: Record<string, unknown> = {}) => ({
  groupId: GROUP_ID, name, revision: '1', role, memberCount: 3, archived: false, membershipEpoch: '1', shareResponse: false, shareRevision: '1', successorConsent: false, color: 0,
  ...extra,
});

export const member = (userId: string, displayName: string, role: string, joinedAt = '2026-10-01T00:00:00Z') => ({ userId, displayName, role, joinedAt });

export function planItem(alarmId: string, plannedAt: string, displayLocalDate: string, o: { title?: string; optedIn?: boolean; scope?: 'PERSONAL' | 'GROUP' } = {}) {
  return { occurrenceId: `${alarmId}-${plannedAt}`, alarmId, scheduleVersion: '1', plannedAt, alarmLocalDate: displayLocalDate, displayLocalDate, localLabel: plannedAt,
    title: o.title ?? 'Wake', scope: o.scope ?? 'PERSONAL', optedIn: o.optedIn ?? true };
}

export interface BackendOptions {
  signedIn?: boolean;
  alarms?: unknown[];
  groups?: unknown[];
  plan?: (seen: Seen) => unknown[];
  devices?: (alarmId: string) => unknown[];
  /** Answer first; return undefined to fall back to the defaults. */
  handle?: (seen: Seen) => Answer | undefined;
  /** userId of `POST /sessions/web` answers and the profile after it. */
  signInAs?: () => string;
  members?: unknown[];
  occurrences?: unknown[];
  invites?: unknown[];
  /** `GET /devices` rows (W5); default: this browser and one phone. */
  deviceList?: Record<string, unknown>[];
  /** `GET /groups/{id}/succession-preview`; default: the first other member takes over. */
  preview?: (groupId: string) => unknown;
  /** The export file `GET /account/export/{jobId}` sends once ready (raw text). */
  exportFile?: string;
  /** false: this Google account has no Larmu account until `POST /account/enroll` (web sign-up). */
  enrolled?: boolean;
  /** `POST /invites/preview` answer. */
  invitePreview?: Record<string, unknown>;
  /** More fields of the `POST /sessions/web` answer (`replaced[]`, FR-031). */
  webSession?: Record<string, unknown>;
  /**
   * A browser's QR sign-in (web-qr): the state `GET /pairings/{id}` answers (default PENDING: nobody scans). APPROVED lets the
   * completion make the session, as `POST /sessions/web` does.
   */
  pairing?: () => 'PENDING' | 'SCANNED' | 'APPROVED' | 'REJECTED';
}

export const PHONE = 'd0000000-0000-4000-8000-0000000000a1';
export const BROWSER = 'd0000000-0000-4000-8000-0000000000b1';
export const device = (deviceId: string, o: Record<string, unknown> = {}) => ({
  deviceId, platform: 'ANDROID', alarmEnabled: true, capabilities: [], hasPushToken: true, createdAt: '2026-10-01T00:00:00Z', current: false,
  lastSeenAt: '2026-10-20T00:00:00Z', pendingAlarms: 0, failedAlarms: 0, ...o,
});
export const defaultDevices = () => [
  device(BROWSER, { platform: 'WEB', alarmEnabled: false, hasPushToken: false, current: true, pendingAlarms: undefined, failedAlarms: undefined }),
  device(PHONE, { displayName: 'Galaxy S24', osVersion: 'Android 16', appVersion: '1.0.0' }),
];

export function backend(o: BackendOptions = {}) {
  // The cookie's session. A sign-in makes a new one — here (`POST /sessions/web`), or as a test says another tab did
  // (`signedIn = true` after false, `userId = …` for another account) — and each has its own CSRF token (`csrf-<n>`), as the
  // server's is the HMAC of the session id.
  let signedIn = o.signedIn ?? true;
  let userId = USER_ID;
  let session = signedIn ? 1 : 0;
  const state = {
    get signedIn() { return signedIn; },
    set signedIn(now: boolean) { if (now && !signedIn) session++; signedIn = now; },
    get userId() { return userId; },
    set userId(now: string) { if (now !== userId) session++; userId = now; },
    /** Which session the cookie holds (counted from 1). */
    get session() { return session; },
    reauthed: false, devices: o.deviceList ?? defaultDevices(), enrolled: o.enrolled ?? true, name: '지민',
    /** Groups I am in: leaving or deleting one takes it off (PRD rev 13). */
    groups: [...(o.groups ?? [])] as Record<string, unknown>[],
  };
  const { fetcher, seen } = fakeFetch((s) => {
    const custom = o.handle?.(s);
    if (custom) return custom;
    // Works without a session: the one-time status token is the capability.
    const dm = /^\/account\/deletion\/([^/]+)$/.exec(s.path);
    if (dm) return s.headers['X-Deletion-Token'] === 'st-1'
      ? { body: { jobId: dm[1], status: 'PENDING', requestedAt: '2026-10-20T00:00:00Z', steps: ['REVOKED'] } } : { status: 404, body: errorBody('NOT_FOUND') };
    if (s.path === '/account/enroll' && s.method === 'POST') {
      const b = s.body as { displayName: string }; // no age check (PRD rev 9)
      state.enrolled = true;
      state.name = b.displayName;
      return { body: { ...profile(state.userId, b.displayName) } };
    }
    if (s.path === '/sessions/web' && s.method === 'POST') {
      if (!state.enrolled) return { status: 403, body: errorBody('ENROLLMENT_REQUIRED') };
      session++;
      signedIn = true;
      userId = o.signInAs?.() ?? userId;
      return { status: 201, body: { userId, deviceId: 'web-1', csrfToken: `csrf-${session}`, sessionEpoch: '1', expiresAt: '2026-12-01T00:00:00Z', ...o.webSession } };
    }
    if (s.path === '/pairings/web' && s.method === 'POST') {
      return { status: 201, body: { pairingId: 'p-1', qrToken: 'Q'.repeat(43), pollSecret: 'poll-secret-0123456789abcdef', code: '37',
        expiresAt: new Date(Date.now() + 120_000).toISOString() } };
    }
    const qm = /^\/pairings\/([^/]+)(\/complete|\/cancel)?$/.exec(s.path);
    if (qm) {
      const now = o.pairing?.() ?? 'PENDING';
      if (qm[2] === '/cancel') return { status: 204 };
      if (qm[2] === '/complete') {
        if (now !== 'APPROVED') return { status: 409, body: errorBody('PAIRING_NOT_APPROVED') };
        session++;
        signedIn = true;
        userId = o.signInAs?.() ?? userId;
        return { status: 201, body: { userId, deviceId: 'web-qr', csrfToken: `csrf-${session}`, sessionEpoch: '1', expiresAt: '2026-12-01T00:00:00Z', ...o.webSession } };
      }
      return { body: { status: now, expiresAt: new Date(Date.now() + 120_000).toISOString() } };
    }
    if (!state.signedIn) return { status: 401, body: errorBody('UNAUTHENTICATED') };
    if (s.path === '/sessions/csrf') return { body: { csrfToken: `csrf-${session}` } };
    if (s.path === '/sessions/revoke') { state.signedIn = false; return { status: 204 }; }
    if (s.path === '/account/profile') return { body: profile(state.userId, state.userId === USER_ID ? state.name : '태오') };
    if (s.path === '/invites/preview') {
      return { body: o.invitePreview ?? { groupName: '우리 가족', inviterDisplayName: '민아', memberCount: 3, expiresAt: new Date(Date.now() + 3 * 86_400_000).toISOString(), alreadyMember: false } };
    }
    if (s.path === '/invites/accept') return { body: group('MEMBER') };
    if (s.path === '/groups') return { body: { groups: state.groups, groupLimit: 10 } };
    if (s.path === '/alarms' && s.method === 'GET') return { body: { alarms: o.alarms ?? [] } };
    if (s.path === '/plan') return { body: { displayZoneId: 'Asia/Seoul', formatLocale: 'ko-KR', hourCycle: 'H23', from: '2026-10-20T00:00:00Z', to: '2026-10-27T00:00:00Z',
      items: o.plan?.(s) ?? [], generatedAt: '2026-10-20T00:00:00Z', truncated: false } };
    const sp = /^\/groups\/([^/]+)\/succession-preview$/.exec(s.path);
    if (sp) {
      const other = ((o.members ?? []) as { userId: string }[]).find((m) => m.userId !== USER_ID);
      return { body: o.preview?.(sp[1]) ?? (other ? { groupId: sp[1], outcome: 'TRANSFER', successorUserId: other.userId } : { groupId: sp[1], outcome: 'ARCHIVE' }) };
    }
    const gm = /^\/groups\/([^/]+)(\/occurrences|\/invites|\/members\/([^/]+)|\/members\/me\/sharing)?$/.exec(s.path);
    if (gm) {
      const g = state.groups.find((x) => x.groupId === gm[1]);
      if (!g) return { status: 404, body: errorBody('NOT_FOUND') };
      const members = (o.members ?? []) as { userId: string; role: string }[];
      const gone = () => { state.groups = state.groups.filter((x) => x.groupId !== gm[1]); return { status: 204 }; };
      // PRD rev 13: the Owner alone deletes; an Owner with someone who can take over (the preview names them) does not close it.
      if (!gm[2] && s.method === 'DELETE') {
        if (g.role !== 'OWNER') return { status: 403, body: errorBody('OWNER_REQUIRED') };
        return members.some((x) => x.userId !== USER_ID) ? { status: 422, body: errorBody('GROUP_NOT_EMPTY') } : gone();
      }
      if (gm[3] === 'me' && s.method === 'DELETE') {
        const preview = o.preview?.(gm[1]) as { outcome?: string } | undefined;
        const someone = preview ? preview.outcome === 'TRANSFER' : members.some((x) => x.userId !== USER_ID);
        if (s.query.archive === 'true' && g.role === 'OWNER' && someone) return { status: 422, body: errorBody('ARCHIVE_NOT_ALLOWED') };
        return gone();
      }
      if (!gm[2]) return { body: { group: g, members } };
      if (gm[2] === '/occurrences') return { body: { items: o.occurrences ?? [] } };
      if (gm[2] === '/invites' && s.method === 'GET') return { body: { invites: o.invites ?? [] } };
      if (gm[2] === '/invites' && s.method === 'POST') {
        return { status: 201, body: { inviteId: 'inv-new', token: 'tok_ABCDEFGHIJKLMNOPQRSTUV', expiresAt: '2030-01-08T00:00:00Z', maxUses: (s.body as { maxUses: number }).maxUses } };
      }
      if (gm[2] === '/members/me/sharing') {
        const b = s.body as { shareResponse: boolean };
        return { body: { groupId: gm[1], shareResponse: b.shareResponse, shareRevision: '2' } };
      }
      if (gm[3] && s.method === 'PATCH') {
        const role = (s.body as { role: string }).role;
        const next = members.map((x) => (x.userId === gm[3] ? { ...x, role } : role === 'OWNER' && x.role === 'OWNER' ? { ...x, role: 'ADMIN' } : x));
        const mine = next.find((x) => x.userId === USER_ID)?.role ?? g.role;
        return { body: { group: { ...g, role: mine, revision: '2' }, members: next } };
      }
    }
    if (/^\/invites\/[^/]+$/.test(s.path) && s.method === 'DELETE') return { status: 204 };
    if (s.path === '/ring-plan') return { body: { userId: state.userId, serverNow: new Date().toISOString(), generatedAt: new Date().toISOString(), cursor: '1',
      from: new Date(Date.now() - 3_600_000).toISOString(), to: new Date(Date.now() + 172_800_000).toISOString(), truncated: false, items: [] } };
    // The free plan (S1-d): 3 alarm devices, 1 ringing browser, 1 web sign-in.
    if (s.path === '/devices') return { body: { devices: state.devices, activeAlarmDevices: state.devices.filter((d) => d.platform !== 'WEB' && d.alarmEnabled).length,
      alarmDeviceLimit: 3, activeWebRingers: state.devices.filter((d) => d.platform === 'WEB' && d.ringerEnabled).length, webRingerLimit: 1, webSessionLimit: 1 } };
    const rm = /^\/devices\/([^/]+)\/ringer$/.exec(s.path);
    if (rm) {
      const d = state.devices.find((x) => x.deviceId === rm[1]);
      if (!d) return { status: 404, body: errorBody('NOT_FOUND') };
      const next = { ...d, ringerEnabled: (s.body as { enabled: boolean }).enabled };
      state.devices = state.devices.map((x) => (x.deviceId === d.deviceId ? next : x));
      return { body: next };
    }
    const vm = /^\/devices\/([^/]+)(\/resync)?$/.exec(s.path);
    if (vm) {
      const d = state.devices.find((x) => x.deviceId === vm[1]);
      if (!d) return { status: 404, body: errorBody('NOT_FOUND') };
      if (vm[2]) return d.platform === 'WEB' ? { status: 422, body: errorBody('WEB_CANNOT_RECEIVE_ALARMS') } : { status: 204 };
      // Removed: signed out there, off the list (the server's DELETE /devices/{id}).
      if (s.method === 'DELETE') { state.devices = state.devices.filter((x) => x.deviceId !== d.deviceId); return { status: 204 }; }
      const b = s.body as { alarmEnabled?: boolean; displayName?: string };
      if (b.alarmEnabled === true && !d.alarmEnabled && state.devices.filter((x) => x.platform !== 'WEB' && x.alarmEnabled).length >= 5) {
        return { status: 422, body: errorBody('DEVICE_LIMIT_EXCEEDED') };
      }
      if (b.displayName !== undefined && !/^\S.{0,39}$/u.test(b.displayName.trim())) return { status: 400, body: errorBody('INVALID_DEVICE_NAME') };
      const next = { ...d, ...(b.alarmEnabled !== undefined ? { alarmEnabled: b.alarmEnabled } : {}), ...(b.displayName !== undefined ? { displayName: b.displayName.trim() } : {}) };
      state.devices = state.devices.map((x) => (x.deviceId === d.deviceId ? next : x));
      // Like the server: the G1 counts are only in GET /devices.
      return { body: { ...next, pendingAlarms: undefined, failedAlarms: undefined } };
    }
    if (s.path === '/sessions/reauth') {
      state.reauthed = true;
      return { body: { validUntil: new Date(Date.now() + 600_000).toISOString() } };
    }
    if (s.path.startsWith('/account/') && !state.reauthed && !s.path.endsWith('/status')) return { status: 401, body: errorBody('REAUTH_REQUIRED') };
    if (s.path === '/account/export') return { status: 202, body: { jobId: 'job-1', status: 'PENDING', acceptedAt: '2026-10-20T00:00:00Z' } };
    if (s.path === '/account/export/job-1/status') {
      return { body: { jobId: 'job-1', status: 'READY', requestedAt: '2026-10-20T00:00:00Z', expiresAt: new Date(Date.now() + 900_000).toISOString(), steps: [] } };
    }
    if (s.path === '/account/export/job-1') return { body: o.exportFile ?? '{"exportVersion":1}' };
    if (s.path === '/account/deletion') {
      state.signedIn = false;
      return { status: 202, body: { jobId: 'del-1', status: 'PENDING', statusToken: 'st-1', acceptedAt: '2026-10-20T00:00:00Z' } };
    }
    const pm = /^\/alarms\/([^/]+)\/(participation|consents\/revoke)$/.exec(s.path);
    if (pm) {
      const a = (o.alarms ?? []).find((x) => (x as { definition: { alarmId: string } }).definition.alarmId === pm[1]) as { participation: Record<string, unknown> } | undefined;
      const p = a?.participation ?? {};
      if (pm[2] === 'participation') {
        const b = s.body as Record<string, unknown>;
        const off = b.optedIn === false;
        return { body: { ...p, ...b, baseRevision: undefined, consentConfirmed: undefined, revision: String(Number(b.baseRevision) + 1),
          allowRemoteDismiss: off ? false : b.allowRemoteDismiss, allowRemoteSnooze: off ? false : b.allowRemoteSnooze } };
      }
      const type = (s.body as { type: string }).type;
      return { body: { ...p, revision: String(Number(p.revision ?? 1) + 1),
        allowRemoteDismiss: type === 'SNOOZE' ? p.allowRemoteDismiss : false, allowRemoteSnooze: type === 'DISMISS' ? p.allowRemoteSnooze : false } };
    }
    const m = /^\/alarms\/([^/]+)\/(plan|devices)$/.exec(s.path);
    if (m?.[2] === 'plan') return { body: { alarmId: m[1], scheduleVersion: '1', planAlgorithmVersion: 1, displayZoneId: 'Asia/Seoul', formatLocale: 'ko-KR', hourCycle: 'H23',
      occurrences: (o.plan?.(s) ?? []).filter((i) => (i as { alarmId: string }).alarmId === m[1]), generatedAt: '2026-10-20T00:00:00Z' } };
    if (m?.[2] === 'devices') return { body: { alarmId: m[1], revision: '12', devices: o.devices?.(m[1]) ?? [] } };
    return { status: 404, body: errorBody('NOT_FOUND') };
  });
  return { fetcher, seen, state };
}

/** Google sign-in double: resolves a token (and the Google account's name), or throws the given failure. */
export function tokens(result: () => string | SignInError = () => 'id-token', displayName: string | null = '김지민'): IdTokenSource & { calls: number } {
  const source = {
    calls: 0,
    prepare() {},
    async googleAccount() {
      source.calls++;
      const r = result();
      if (r instanceof SignInError) throw r;
      return { idToken: r, displayName };
    },
  };
  return source;
}

/** Where the app sent the browser (`SessionProvider.leave`, web-simple: the landing after a session ends), newest last. */
export const leftTo: string[] = [];

export function renderApp({ fetcher, tokenSource = tokens(), lang = 'ko', shell, ringingEnv, children, sessionChannel = null, strict = false, v4 = false }: {
  fetcher: typeof fetch; tokenSource?: IdTokenSource; lang?: Lang | null; shell?: Partial<ShellStatus>; ringingEnv?: RingingEnv; children?: ReactNode;
  /** The other tabs (W13); none unless a test gives one. */
  sessionChannel?: (() => ChannelLike | null) | null;
  /** In <StrictMode>, as main.tsx renders: development mounts, unmounts and mounts every effect once more. */
  strict?: boolean;
  /** Web v4 on (the ui=v4 flag, docs/web-v4-plan.md). */
  v4?: boolean;
}) {
  leftTo.length = 0;
  const app = (
    <UiV4Context.Provider value={v4}>
    <Providers lang={lang}>
      <ToastProvider>
        <SessionProvider fetch={fetcher} tokenSource={tokenSource} sessionChannel={sessionChannel} leave={(url) => { leftTo.push(url); }}>
          <RingingEnvContext.Provider value={ringingEnv ?? null}>
            <AppRoutes />
            {children}
          </RingingEnvContext.Provider>
        </SessionProvider>
      </ToastProvider>
    </Providers>
    </UiV4Context.Provider>
  );
  const tree = shell ? <ShellStatusContext.Provider value={{ signedIn: false, ringEnabled: false, notificationPermission: 'default', ...shell }}>{app}</ShellStatusContext.Provider> : app;
  return render(strict ? <StrictMode>{tree}</StrictMode> : tree);
}

/**
 * Sign-out is in the account menu at the bottom of the nav (web polish 2026-12-03): open the menu, then press 로그아웃 (and let
 * what it starts settle, as `await act(async () => click)` did).
 */
export async function pressSignOut(scope: HTMLElement = document.body, name: string | RegExp = /^(로그아웃|Sign out)$/): Promise<void> {
  fireEvent.click(within(scope).getByRole('button', { name: /계정 메뉴$|^Account menu for/ }));
  const item = within(scope).getByRole('menuitem', { name });
  await act(async () => { fireEvent.click(item); });
}
