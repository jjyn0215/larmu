/**
 * Development-only stand-in for `/api/v1` and Google sign-in (`?mock` in a dev build; never in production). Sample data in
 * the shape of the server DTOs so the web can be run, tried and screenshotted without a server or a Google account.
 * `?mock=out` starts signed out, `?mock=new` signs in as a Google account without a Larmu account (web sign-up), `?mock=conflict` answers the first save of “가족 아침 식사” with 409 (`conflict-mine`: of my own “출근 준비”, as from another tab of mine), `?mock=nodel` refuses the
 * account deletion (503) so its failure state can be seen, `?mock=nogroups` belongs to no group (the empty groups page), `?mock=down`
 * answers the lists 503 (the server's trouble) and `?mock=gone` an invite preview 410 (expired, revoked or used up). The occurrence
 * planning below is a crude stand-in for the server's (whole days, offset at noon) — the product web never plans.
 */
import { initialLang } from '../i18n/I18nProvider';
import { serverRingerRegistration } from '../ringing/registration';
import { onRingEvents } from '../ringing/ringBus';
import { webAudio } from '../ringing/sound';
import { browserChannel, browserLocks, browserStore, browserSupportsRinging, RING_SOUND_AND_NOTIFICATIONS, workerTimer, type RingingEnv } from '../ringing/env';
import { browserNotify, type Notify } from '../ringing/output';
import type { AudioPort } from '../ringing/sound';
import { SignInError, type IdTokenSource } from '../session/googleSignIn';

type Json = Record<string, unknown>;
const USER = '00000000-0000-4000-8000-00000000a11c';
const G1 = '00000000-0000-4000-8000-000000000001';
const G2 = '00000000-0000-4000-8000-000000000002';
const G3 = '00000000-0000-4000-8000-000000000003';

interface MockAlarm { id: string; title: string; time: string; days: number; zone: string; enabled: boolean; groupId?: string; optedIn: boolean; rev: number; by?: string; snooze?: number; sound?: string }

const groups: { groupId: string; name: string; role: string; memberCount: number; color: number; shareResponse: boolean; shareRevision: number; ownerChange?: Json }[] = [
  { groupId: G1, name: '우리 가족', role: 'OWNER', memberCount: 4, color: 0, shareResponse: true, shareRevision: 1,
    ownerChange: { at: '2026-10-22T09:00:00Z', reason: 'AUTO_LEFT', fromDisplayName: '태오' } },
  { groupId: G2, name: '새벽 스터디', role: 'MEMBER', memberCount: 6, color: 2, shareResponse: false, shareRevision: 1 },
  { groupId: G3, name: '토요 러닝 크루', role: 'ADMIN', memberCount: 9, color: 3, shareResponse: false, shareRevision: 1 },
];
const members: Record<string, { userId: string; displayName: string; role: string; joinedAt: string }[]> = {
  [G1]: [
    { userId: USER, displayName: '지민', role: 'OWNER', joinedAt: '2026-09-01T00:00:00Z' },
    { userId: 'm1', displayName: '엄마', role: 'ADMIN', joinedAt: '2026-09-02T00:00:00Z' },
    { userId: 'm2', displayName: '민아', role: 'MEMBER', joinedAt: '2026-09-03T00:00:00Z' },
    { userId: 'm3', displayName: '아빠', role: 'MEMBER', joinedAt: '2026-09-04T00:00:00Z' },
  ],
};
const invites: Json[] = [
  { inviteId: 'i1', createdAt: '2026-10-21T01:00:00Z', expiresAt: '2026-10-28T01:00:00Z', maxUses: 16, usedCount: 1, revoked: false },
  { inviteId: 'i0', createdAt: '2026-10-10T01:00:00Z', expiresAt: '2026-10-17T01:00:00Z', maxUses: 5, usedCount: 0, revoked: true },
];
const consent: Record<string, { d: boolean; s: boolean; scope: string; rev: number }> = { 'a0000000-0000-4000-8000-000000000002': { d: true, s: false, scope: 'CONSENTED_GROUP', rev: 3 } };

const alarms: MockAlarm[] = [
  { id: 'a0000000-0000-4000-8000-000000000001', title: '출근 준비', time: '07:00', days: 31, zone: 'Asia/Seoul', enabled: true, optedIn: true, rev: 12 },
  { id: 'a0000000-0000-4000-8000-000000000002', title: '가족 아침 식사', time: '07:30', days: 127, zone: 'Asia/Seoul', enabled: true, groupId: G1, optedIn: true, rev: 42, by: '민아' },
  { id: 'a0000000-0000-4000-8000-000000000003', title: '스터디 접속', time: '05:50', days: 31, zone: 'Asia/Seoul', enabled: true, groupId: G2, optedIn: true, rev: 7 },
  { id: 'a0000000-0000-4000-8000-000000000004', title: '한강 러닝 집합', time: '06:30', days: 32, zone: 'Asia/Seoul', enabled: true, groupId: G3, optedIn: true, rev: 5 },
  { id: 'a0000000-0000-4000-8000-000000000005', title: '주말 장보기', time: '10:00', days: 32, zone: 'Asia/Seoul', enabled: true, groupId: G1, optedIn: false, rev: 3 },
  { id: 'a0000000-0000-4000-8000-000000000006', title: 'LA 팀 회의', time: '08:00', days: 15, zone: 'America/Los_Angeles', enabled: true, optedIn: true, rev: 4 },
  { id: 'a0000000-0000-4000-8000-000000000007', title: '주말 늦잠', time: '09:30', days: 96, zone: 'Asia/Seoul', enabled: false, optedIn: true, rev: 6 },
];

const minutesAgo = (n: number) => new Date(Date.now() - n * 60_000).toISOString();
const phone = { capabilities: [], hasPushToken: true, current: false, platform: 'ANDROID' };
const ownDevices: Json[] = [
  { deviceId: 'w1', platform: 'WEB', alarmEnabled: false, capabilities: [], hasPushToken: false, createdAt: '2026-10-20T00:00:00Z', current: true, lastSeenAt: minutesAgo(0) },
  { ...phone, deviceId: 'd0', alarmEnabled: true, createdAt: '2026-09-01T00:00:00Z', displayName: 'Galaxy S24',
    osVersion: 'Android 16', appVersion: '1.0.0', lastSeenAt: minutesAgo(3), pendingAlarms: 0, failedAlarms: 0 },
  { ...phone, deviceId: 'd1', alarmEnabled: true, createdAt: '2026-09-05T00:00:00Z', displayName: 'Galaxy A40',
    osVersion: 'Android 11', appVersion: '1.0.0', lastSeenAt: minutesAgo(180), pendingAlarms: 1, failedAlarms: 1 },
  { ...phone, deviceId: 'd2', alarmEnabled: false, createdAt: '2026-08-01T00:00:00Z', osVersion: 'Android 15',
    lastSeenAt: minutesAgo(60 * 24 * 12), pendingAlarms: 0, failedAlarms: 0 },
  { deviceId: 'w2', platform: 'WEB', alarmEnabled: false, capabilities: [], hasPushToken: false, current: false, createdAt: '2026-10-11T00:00:00Z', displayName: '회사 PC',
    lastSeenAt: minutesAgo(60 * 26) },
];

const APPLY: Record<string, string[]> = { '1': ['APPLIED', 'APPLIED'], '2': ['PENDING', 'APPLIED'], '3': ['SENT', 'UNKNOWN'], '4': ['FAILED', 'APPLIED'], '5': ['OFF', 'OFF'], '6': ['APPLIED', 'APPLIED'], '7': ['APPLIED', 'APPLIED'] };

const pad = (n: number) => String(n).padStart(2, '0');
const offsetMin = (zone: string, at: number) => {
  const name = new Intl.DateTimeFormat('en-US', { timeZone: zone, timeZoneName: 'longOffset' }).formatToParts(at).find((p) => p.type === 'timeZoneName')?.value ?? 'GMT';
  const m = /GMT([+-])(\d{2}):(\d{2})/.exec(name);
  return m ? (m[1] === '-' ? -1 : 1) * (Number(m[2]) * 60 + Number(m[3])) : 0;
};
const dateIn = (zone: string, at: number) => {
  const p = new Intl.DateTimeFormat('en-US', { timeZone: zone, year: 'numeric', month: '2-digit', day: '2-digit' }).formatToParts(at);
  const g = (t: string) => p.find((x) => x.type === t)?.value;
  return `${g('year')}-${g('month')}-${g('day')}`;
};

function dto(a: MockAlarm): Json {
  const group = groups.find((g) => g.groupId === a.groupId);
  return {
    definition: {
      alarmId: a.id, scope: a.groupId ? 'GROUP' : 'PERSONAL', ownerUserId: a.groupId ? undefined : USER, groupId: a.groupId, title: a.title, revision: String(a.rev),
      schedule: { scheduleVersion: '1', effectiveAt: '2026-10-01T00:00:00Z', localTime: a.time, weekdays: a.days, zoneId: a.zone, startDate: '2026-10-01', enabled: a.enabled },
      updatedAt: new Date(Date.now() - 3 * 60_000).toISOString(), updatedByDisplayName: a.by ?? '지민',
    },
    participation: participation(a),
    canEdit: !a.groupId || group?.role !== 'MEMBER',
  };
}

function participation(a: MockAlarm): Json {
  const c = consent[a.id] ?? { d: false, s: false, scope: 'SELF_DEVICES', rev: 1 };
  return { alarmId: a.id, userId: USER, optedIn: a.optedIn, revision: String(c.rev), snoozeMinutes: a.snooze ?? 5, dismissScope: c.scope, snoozeScope: 'SELF_DEVICES',
    allowRemoteDismiss: c.d, allowRemoteSnooze: c.s, dismissConsentEpoch: '1', snoozeConsentEpoch: '1', ...(a.sound ? { sound: a.sound } : {}) };
}

function occurrences(a: MockAlarm, from: number, to: number, zone: string) {
  const out: Json[] = [];
  if (!a.enabled) return out;
  for (let day = from - 86_400_000; day < to + 86_400_000; day += 86_400_000) {
    const date = dateIn(a.zone, day);
    const [y, m, d] = date.split('-').map(Number);
    const iso = ((new Date(Date.UTC(y, m - 1, d)).getUTCDay() + 6) % 7) + 1;
    if (!(a.days & (1 << (iso - 1)))) continue;
    const [h, mi] = a.time.split(':').map(Number);
    const local = Date.UTC(y, m - 1, d, h, mi);
    const at = local - offsetMin(a.zone, Date.UTC(y, m - 1, d, 12)) * 60_000;
    if (at < from || at >= to || out.some((o) => o.plannedAt === new Date(at).toISOString())) continue;
    out.push({ occurrenceId: `${a.id}-${date}`, alarmId: a.id, scheduleVersion: '1', plannedAt: new Date(at).toISOString(), alarmLocalDate: date,
      displayLocalDate: dateIn(zone, at), localLabel: `${dateIn(zone, at)} ${pad(h)}:${pad(mi)}`, title: a.title, scope: a.groupId ? 'GROUP' : 'PERSONAL', optedIn: a.optedIn });
  }
  return out;
}

export function mockApi(mode: string): { fetch: typeof fetch; tokenSource: IdTokenSource; ringingEnv: RingingEnv } {
  let signedIn = mode !== 'out' && mode !== 'new';
  // Browser tests (web/e2e): `&ringAt=<epoch ms>` makes the ring plan one round of the first alarm at that instant (every tab
  // passes the same value), and the ring decisions are recorded on `window.__larmuRings` (whether this tab decided it).
  const ringAt = Number(new URLSearchParams(window.location.search).get('ringAt')) || null;
  // `&ringAt2=<epoch ms>`: a second round, of the next personal alarm, at that instant (two rings one after the other).
  const ringAt2 = Number(new URLSearchParams(window.location.search).get('ringAt2')) || null;
  if (ringAt !== null) {
    const log: { occurrenceId: string; cycle: number; resumed: boolean; here: boolean; at: number }[] = [];
    (window as unknown as { __larmuRings: typeof log }).__larmuRings = log;
    onRingEvents({ ring: (decisions, here) => decisions.forEach((d) => log.push({ occurrenceId: d.occurrenceId, cycle: d.cycle, resumed: d.resumedFrom !== undefined, here, at: Date.now() })) });
    // The server knows this browser rings (a real server keeps that across pages; each page has its own mock).
    ownDevices.filter((d) => d.platform === 'WEB' && d.current).forEach((d) => { d.ringerEnabled = true; });
  }
  let conflictOnce = mode === 'conflict' || mode === 'conflict-mine';
  let reauthUntil = 0;
  let enrolled = mode !== 'new';
  let exportReadyAt = 0;
  let pairingMadeAt = 0;
  // `&h12=1`: the account shows 12-hour times (captures of the 12-hour pickers).
  const h12 = new URLSearchParams(window.location.search).get('h12') === '1';
  // The account's language (the page follows it once signed in, PRD 개정 16): the one this page opened in, as if the account was
  // made here — `&accountLang=<id>` gives another (a new browser whose account has another language).
  const accountLang = new URLSearchParams(window.location.search).get('accountLang') ?? initialLang();
  const profile = { userId: USER, displayName: '지민', email: 'jimin@example.com', uiLanguage: accountLang, formatLocale: 'ko-KR', displayZoneId: 'Asia/Seoul', hourCycle: h12 ? 'H12' : 'H23',
    termsVersion: '1', privacyVersion: '1', profileRevision: '1' };
  const json = (status: number, body?: unknown) => new Response(body === undefined ? null : JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
  const error = (status: number, code: string, extra: Json = {}) => json(status, { code, messageKey: `error.${code}`, requestId: 'mock', ...extra });

  const fetcher = (async (input: RequestInfo | URL, init?: RequestInit) => {
    await new Promise((r) => setTimeout(r, 120));
    const url = new URL(String(input), window.location.origin);
    const path = url.pathname.replace(/^\/api\/v1/, '');
    const method = init?.method ?? 'GET';
    const body = init?.body ? JSON.parse(String(init.body)) as Json : {};
    // Web v2 step 6: what a failure looks like — the lists (not the session or the profile) 503, an invite preview 410.
    if (mode === 'down' && method === 'GET' && /^\/(alarms|plan|groups|devices)(\/|$|\?)/.test(path)) return error(503, 'UNAVAILABLE');
    if (mode === 'gone' && path === '/invites/preview') return error(410, 'INVITE_GONE');
    // `?mock=new`: this Google account has no Larmu account until the web sign-up (POST /account/enroll).
    if (path === '/account/enroll' && method === 'POST') { enrolled = true; Object.assign(profile, { displayName: String(body.displayName), uiLanguage: String(body.uiLanguage ?? profile.uiLanguage) }); return json(200, profile); }
    if (path === '/sessions/web' && method === 'POST') {
      const w = window as unknown as { __larmuSignIns?: number };
      w.__larmuSignIns = (w.__larmuSignIns ?? 0) + 1; // browser tests: one sign-in, one session request
      if (!enrolled) return error(403, 'ENROLLMENT_REQUIRED');
      // `&replaced=1` (or `=ringing`): this sign-in signed another browser out (FR-031 `replaced[]`), as the band shows it.
      const replaced = new URLSearchParams(window.location.search).get('replaced');
      signedIn = true; return json(201, { userId: USER, deviceId: 'web-1', csrfToken: 'mock-csrf', sessionEpoch: '1', expiresAt: '2026-12-01T00:00:00Z',
        ...(replaced ? { replaced: [{ deviceName: 'Chrome (Windows)', lastSeenAt: new Date(Date.now() - 3_600_000).toISOString(), wasRinging: replaced === 'ringing' }] } : {}) });
    }
    // web-qr: a browser's QR sign-in. `&qr=approve`: a phone scans it 1.5 s after it is made and approves it 1.5 s later (each
    // new QR again); otherwise nobody scans. `window.__larmuQr` counts pairings made, polls, completions and cancels (browser tests).
    const qrLog = (window as unknown as { __larmuQr?: { made: number; polls: number; completed: number; cancelled: number } });
    qrLog.__larmuQr ??= { made: 0, polls: 0, completed: 0, cancelled: 0 };
    if (path === '/pairings/web' && method === 'POST') {
      qrLog.__larmuQr.made++;
      pairingMadeAt = Date.now();
      return json(201, { pairingId: `qr-${qrLog.__larmuQr.made}`, qrToken: 'q'.repeat(42) + String(qrLog.__larmuQr.made % 10), pollSecret: 'mock-poll-secret-0123456789',
        code: '37', expiresAt: new Date(Date.now() + 120_000).toISOString() });
    }
    const pairing = /^\/pairings\/(qr-\d+)(\/(complete|cancel))?$/.exec(path);
    if (pairing) {
      const since = Date.now() - pairingMadeAt;
      const approving = new URLSearchParams(window.location.search).get('qr') === 'approve';
      const state = since > 120_000 ? 'EXPIRED' : !approving || since < 1500 ? 'PENDING' : since < 3000 ? 'SCANNED' : 'APPROVED';
      if (pairing[3] === 'cancel') { qrLog.__larmuQr.cancelled++; return json(204); }
      if (pairing[3] === 'complete') {
        if (state !== 'APPROVED') return error(409, 'PAIRING_NOT_APPROVED');
        qrLog.__larmuQr.completed++;
        signedIn = true;
        return json(201, { userId: USER, deviceId: 'web-qr', csrfToken: 'mock-csrf', sessionEpoch: '1', expiresAt: '2026-12-01T00:00:00Z' });
      }
      // A short wait stands in for the long-poll: the answer comes when the state moves or after a second.
      qrLog.__larmuQr.polls++;
      const seen = url.searchParams.get('seen') ?? 'PENDING';
      if (state === seen) await new Promise((r) => setTimeout(r, 1000));
      return json(200, { status: state, expiresAt: new Date(pairingMadeAt + 120_000).toISOString() });
    }
    if (path === '/account/deletion/del-1') return json(200, { jobId: 'del-1', status: 'PENDING', requestedAt: new Date().toISOString(), steps: ['REVOKED'] });
    if (!signedIn) return error(401, 'UNAUTHENTICATED');
    if (path === '/sessions/csrf') return json(200, { csrfToken: 'mock-csrf' });
    if (path === '/sessions/revoke') { signedIn = false; return json(204); }
    if (path === '/account/profile') return json(200, profile);
    // The account's language and time format (web v4 account, U7): kept for this mock's life, the revision moving on.
    if (path === '/account/preferences') {
      const b = JSON.parse(String(init?.body ?? '{}')) as Record<string, string>;
      if (b.baseRevision !== profile.profileRevision) return error(409, 'PROFILE_REVISION_CONFLICT');
      for (const k of ['uiLanguage', 'formatLocale', 'displayZoneId', 'hourCycle'] as const) if (b[k]) (profile as Record<string, string>)[k] = b[k];
      profile.profileRevision = String(Number(profile.profileRevision) + 1);
      return json(200, profile);
    }
    if (path === '/invites/preview') {
      return json(200, { groupName: '토요 러닝 크루', inviterDisplayName: '민아', memberCount: 9, expiresAt: new Date(Date.now() + 6 * 86_400_000).toISOString(), alreadyMember: false, alarmCount: 3, orb: 3 });
    }
    if (path === '/invites/accept') { const g = groups.find((x) => x.groupId === G3)!; return json(200, { ...g, revision: '1', archived: false, membershipEpoch: '1',
      shareRevision: String(g.shareRevision), successorConsent: false }); }
    // W5: own devices, recent sign-in, export and deletion (the export file is a tiny sample; `?mock=nodel` keeps deletion off).
    if (path === '/devices') {
      return json(200, { devices: ownDevices, activeAlarmDevices: ownDevices.filter((d) => d.platform !== 'WEB' && d.alarmEnabled).length, alarmDeviceLimit: 3,
        activeWebRingers: ownDevices.filter((d) => d.platform === 'WEB' && d.ringerEnabled).length, webRingerLimit: 1, webSessionLimit: 1 }); // the free plan (S1-d)
    }
    const rg = /^\/devices\/([^/]+)\/ringer$/.exec(path);
    const ringer = rg && ownDevices.find((d) => d.deviceId === rg[1]);
    if (ringer) { ringer.ringerEnabled = Boolean(body.enabled); return json(200, ringer); }
    const dv = /^\/devices\/([^/]+)(\/resync)?$/.exec(path);
    const own = dv && ownDevices.find((d) => d.deviceId === dv[1]);
    if (dv && !own) return error(404, 'NOT_FOUND');
    if (own && dv?.[2]) return own.platform === 'WEB' ? error(422, 'WEB_CANNOT_RECEIVE_ALARMS') : json(204);
    if (own && method === 'PATCH') {
      if (body.alarmEnabled === false) own.alarmEnabled = false;
      if (typeof body.displayName === 'string') own.displayName = body.displayName.trim();
      return json(200, { ...own, pendingAlarms: undefined, failedAlarms: undefined });
    }
    if (path === '/sessions/reauth') { reauthUntil = Date.now() + 600_000; return json(200, { validUntil: new Date(reauthUntil).toISOString() }); }
    const needsReauth = (path.startsWith('/account/') && !path.endsWith('/status')) && Date.now() > reauthUntil;
    if (needsReauth) return error(401, 'REAUTH_REQUIRED');
    if (path === '/account/export') { exportReadyAt = Date.now() + 4_000; return json(202, { jobId: 'job-1', status: 'PENDING', acceptedAt: new Date().toISOString() }); }
    if (path === '/account/export/job-1/status' || path === '/account/export/job-1') {
      const ready = Date.now() >= exportReadyAt;
      const status = { jobId: 'job-1', status: ready ? 'READY' : 'PENDING', requestedAt: new Date(exportReadyAt - 4_000).toISOString(), steps: [],
        expiresAt: ready ? new Date(exportReadyAt + 900_000).toISOString() : undefined };
      if (path.endsWith('/status') || !ready) return json(path.endsWith('/status') ? 200 : 202, status);
      return new Response(JSON.stringify({ exportVersion: 1, profile, devices: ownDevices }, null, 2), { status: 200, headers: { 'Content-Type': 'application/json' } });
    }
    if (path === '/account/deletion') {
      if (mode === 'nodel') return error(503, 'UNAVAILABLE');
      signedIn = false; // like the server: every session of the account ends at once
      return json(202, { jobId: 'del-1', status: 'PENDING', statusToken: 'mock-status', acceptedAt: new Date().toISOString() });
    }
    const groupDto = (g: (typeof groups)[number]) => ({ ...g, revision: '1', archived: false, membershipEpoch: '1', shareRevision: String(g.shareRevision), successorConsent: false,
      ownerChange: g.role === 'OWNER' ? g.ownerChange : undefined });
    if (path === '/groups') return json(200, { groups: mode === 'nogroups' ? [] : groups.map(groupDto), groupLimit: 10 });
    const gm = /^\/groups\/([^/]+)(\/occurrences|\/invites|\/members\/me\/sharing|\/members\/([^/]+))?$/.exec(path);
    const g = gm && groups.find((x) => x.groupId === gm[1]);
    const sp = /^\/groups\/([^/]+)\/succession-preview$/.exec(path);
    if (sp) return json(200, { groupId: sp[1], outcome: 'TRANSFER', successorUserId: 'm1' });
    if (gm && g) {
      const list = members[g.groupId] ?? [{ userId: USER, displayName: '지민', role: g.role, joinedAt: '2026-09-01T00:00:00Z' }];
      // PRD rev 13: the owner alone deletes; the preview here always names m1, so an owner never closes a group with others.
      if (!gm[2] && method === 'DELETE') {
        if (g.role !== 'OWNER') return error(403, 'OWNER_REQUIRED');
        if (list.some((m) => m.userId !== USER)) return error(422, 'GROUP_NOT_EMPTY');
        groups.splice(groups.indexOf(g), 1);
        return json(204);
      }
      if (gm[3] === 'me' && method === 'DELETE') {
        if (g.role === 'OWNER' && url.searchParams.get('archive') === 'true' && list.some((m) => m.userId !== USER)) return error(422, 'ARCHIVE_NOT_ALLOWED');
        groups.splice(groups.indexOf(g), 1);
        return json(204);
      }
      if (!gm[2]) return json(200, { group: groupDto(g), members: list });
      if (gm[2] === '/occurrences') {
        const now = Date.now();
        const at = new Date(now - 25 * 60_000).toISOString();
        return json(200, { items: alarms.filter((a) => a.groupId === g.groupId && a.enabled).slice(0, 1).map((a) => ({
          occurrenceId: `${a.id}-today`, alarmId: a.id, title: a.title, plannedAt: at, displayLocalDate: dateIn(profile.displayZoneId, now), localLabel: a.time,
          members: [
            { userId: USER, displayName: '지민', visible: g.shareResponse, status: 'SNOOZED', source: 'SELF', respondedAt: new Date(now - 20 * 60_000).toISOString() },
            { userId: 'm1', displayName: '엄마', visible: true, status: 'DISMISSED', source: 'SELF', respondedAt: new Date(now - 18 * 60_000).toISOString() },
            { userId: 'm2', displayName: '민아', visible: true, status: 'DISMISSED', source: 'GROUP_APPLIED', respondedAt: new Date(now - 16 * 60_000).toISOString() },
          ],
          hiddenCount: 1, publicUpdatedAt: new Date(now - 16 * 60_000).toISOString() })) });
      }
      if (gm[2] === '/invites' && method === 'GET') return json(200, { invites });
      if (gm[2] === '/invites') {
        const inv = { inviteId: `i${invites.length + 1}`, createdAt: new Date().toISOString(), expiresAt: new Date(Date.now() + 7 * 86_400_000).toISOString(),
          maxUses: Number(body.maxUses ?? 1), usedCount: 0, revoked: false };
        invites.unshift(inv);
        return json(201, { inviteId: inv.inviteId, token: 'Qm9vWm9vX3NhbXBsZV90b2tlbl8xMjM0', expiresAt: inv.expiresAt, maxUses: inv.maxUses });
      }
      if (gm[2] === '/members/me/sharing') { g.shareResponse = Boolean(body.shareResponse); g.shareRevision++; return json(200, { groupId: g.groupId, shareResponse: g.shareResponse, shareRevision: String(g.shareRevision) }); }
      if (gm[3] && method === 'PATCH') {
        const role = String(body.role);
        for (const m of list) { if (m.userId === gm[3]) m.role = role; else if (role === 'OWNER' && m.role === 'OWNER') m.role = 'ADMIN'; }
        if (role === 'OWNER') g.role = 'ADMIN';
        return json(200, { group: groupDto(g), members: list });
      }
    }
    if (/^\/invites\/[^/]+$/.test(path) && method === 'DELETE') {
      const inv = invites.find((x) => x.inviteId === path.split('/').pop());
      if (inv) inv.revoked = true;
      return json(204);
    }
    if (path === '/alarms' && method === 'GET') return json(200, { alarms: alarms.map(dto) });
    if (path === '/alarms' && method === 'POST') {
      const s = body.schedule as Json;
      // A group alarm (its owner or an admin): every member, me too, starts not taking part (edit.groupHint).
      const groupId = body.scope === 'GROUP' ? String(body.groupId) : undefined;
      const a: MockAlarm = { id: `a0000000-0000-4000-8000-${String(Date.now()).slice(-12)}`, title: String(body.title), time: String(s.localTime), days: Number(s.weekdays), zone: String(s.zoneId), enabled: s.enabled !== false, optedIn: !groupId, rev: 1, groupId };
      alarms.push(a);
      return json(201, dto(a));
    }
    if (path === '/ring-plan' && ringAt !== null) {
      const now = Date.now();
      const round = (a: MockAlarm, at: number, id: string) => ({ occurrenceId: id, alarmId: a.id, scheduleVersion: '1', plannedAt: new Date(at).toISOString(),
        lateRingUntil: new Date(at + 600_000).toISOString(), expiresAt: new Date(at + 3_600_000).toISOString(), title: a.title, scope: 'PERSONAL',
        localLabel: a.time, ownState: 'NONE', snoozeCount: 0, remoteSnoozeCount: 0, memberRevision: '1', snoozeMinutes: 5, dismissScope: 'SELF_DEVICES',
        snoozeScope: 'SELF_DEVICES' });
      const items = [round(alarms.find((x) => x.optedIn)!, ringAt, `e2e-${ringAt}`)];
      if (ringAt2 !== null) items.push(round(alarms.filter((x) => x.optedIn && !x.groupId)[1]!, ringAt2, `e2e2-${ringAt2}`));
      return json(200, { userId: USER, serverNow: new Date(now).toISOString(), generatedAt: new Date(now).toISOString(), cursor: '1',
        from: new Date(now - 3_600_000).toISOString(), to: new Date(now + 172_800_000).toISOString(), truncated: false, items });
    }
    if (path === '/ring-plan') {
      // Crude stand-in for the server's ring plan (participating, enabled; 10/60-minute windows) — the product web never plans.
      const now = Date.now();
      const items = alarms.filter((a) => a.optedIn).flatMap((a) => occurrences(a, now - 3_600_000, now + 172_800_000, profile.displayZoneId)).map((o) => ({
        occurrenceId: o.occurrenceId, alarmId: o.alarmId, scheduleVersion: '1', plannedAt: o.plannedAt, lateRingUntil: new Date(Date.parse(String(o.plannedAt)) + 600_000).toISOString(),
        expiresAt: new Date(Date.parse(String(o.plannedAt)) + 3_600_000).toISOString(), title: o.title, scope: o.scope, localLabel: o.localLabel, ownState: 'NONE',
        snoozeCount: 0, remoteSnoozeCount: 0, memberRevision: '1', snoozeMinutes: 5, dismissScope: 'SELF_DEVICES', snoozeScope: 'SELF_DEVICES',
      })).sort((x, y) => Date.parse(String(x.plannedAt)) - Date.parse(String(y.plannedAt)));
      return json(200, { userId: USER, serverNow: new Date(now).toISOString(), generatedAt: new Date(now).toISOString(), cursor: '1',
        from: new Date(now - 3_600_000).toISOString(), to: new Date(now + 172_800_000).toISOString(), truncated: false, items });
    }
    if (path === '/plan') {
      const from = url.searchParams.get('from') ? Date.parse(url.searchParams.get('from')!) : Date.now();
      const to = url.searchParams.get('to') ? Date.parse(url.searchParams.get('to')!) : from + 7 * 86_400_000;
      const items = alarms.flatMap((a) => occurrences(a, from, to, profile.displayZoneId)).sort((x, y) => Date.parse(String(x.plannedAt)) - Date.parse(String(y.plannedAt)));
      return json(200, { displayZoneId: profile.displayZoneId, formatLocale: 'ko-KR', hourCycle: profile.hourCycle, from: new Date(from).toISOString(), to: new Date(to).toISOString(), items, generatedAt: new Date().toISOString(), truncated: false });
    }
    const pm = /^\/alarms\/([^/]+)\/(participation|consents\/revoke)$/.exec(path);
    const pa = pm && alarms.find((x) => x.id === decodeURIComponent(pm[1]));
    if (pm && pa) {
      const c = consent[pa.id] ?? (consent[pa.id] = { d: false, s: false, scope: 'SELF_DEVICES', rev: 1 });
      if (pm[2] === 'participation') {
        pa.optedIn = Boolean(body.optedIn);
        if (typeof body.snoozeMinutes === 'number') pa.snooze = body.snoozeMinutes;
        if (typeof body.sound === 'string') pa.sound = body.sound;
        if (!pa.optedIn) { c.d = false; c.s = false; c.scope = 'SELF_DEVICES'; }
      } else if (body.type === 'DISMISS' || body.type === 'BOTH') { c.d = false; c.scope = 'SELF_DEVICES'; }
      if (pm[2] !== 'participation' && (body.type === 'SNOOZE' || body.type === 'BOTH')) c.s = false;
      c.rev++;
      return json(200, participation(pa));
    }
    const m = /^\/alarms\/([^/]+)(\/plan|\/devices)?$/.exec(path);
    const a = m && alarms.find((x) => x.id === decodeURIComponent(m[1]));
    if (m && !a) return error(404, 'NOT_FOUND');
    if (a && m?.[2] === '/plan') {
      return json(200, { alarmId: a.id, scheduleVersion: '1', planAlgorithmVersion: 1, displayZoneId: profile.displayZoneId, formatLocale: 'ko-KR', hourCycle: profile.hourCycle,
        occurrences: occurrences(a, Date.now(), Date.now() + 7 * 86_400_000, profile.displayZoneId), generatedAt: new Date().toISOString() });
    }
    if (a && m?.[2] === '/devices') {
      const states = APPLY[a.id.slice(-1)] ?? ['APPLIED', 'APPLIED'];
      return json(200, { alarmId: a.id, revision: String(a.rev), devices: ['Galaxy S24', 'Galaxy A40'].map((name, i) => ({
        deviceId: `d${i}`, platform: 'ANDROID', alarmEnabled: true, current: false, displayName: name, applyState: a.optedIn ? states[i] : 'OFF',
        appliedRevision: states[i] === 'APPLIED' ? String(a.rev) : undefined })) });
    }
    if (a && method === 'PATCH') {
      if (conflictOnce && a.rev === (mode === 'conflict-mine' ? 12 : 42)) {
        // `conflict-mine`: my own personal alarm, saved first in another tab of mine.
        conflictOnce = false;
        if (mode === 'conflict-mine') { a.time = '06:40'; a.rev += 1; a.by = '지민'; }
        else { a.time = '07:40'; a.title = '가족 아침'; a.rev += 1; a.by = '민아'; }
        return error(409, 'REVISION_CONFLICT', { currentRevision: String(a.rev), latestAlarm: dto(a) });
      }
      if (String(a.rev) !== String(body.baseRevision)) return error(409, 'REVISION_CONFLICT', { currentRevision: String(a.rev), latestAlarm: dto(a) });
      const s = body.schedule as Json;
      Object.assign(a, { title: String(body.title), time: String(s.localTime), days: Number(s.weekdays), zone: String(s.zoneId), enabled: s.enabled !== false, rev: a.rev + 1, by: '지민' });
      return json(200, dto(a));
    }
    if (a && method === 'DELETE') {
      // CAS on the revision shown; the answer is the alarm as it was (the server keeps a tombstone).
      if (url.searchParams.get('baseRevision') !== String(a.rev)) return error(409, 'REVISION_CONFLICT', { currentRevision: String(a.rev), latestAlarm: dto(a) });
      alarms.splice(alarms.indexOf(a), 1);
      return json(200, dto(a));
    }
    return error(404, 'NOT_FOUND');
  }) as typeof fetch;

  return {
    fetch: fetcher,
    tokenSource: mockGoogle(),
    // No server here: no SSE stream (the plan is read at start, on visibility/online and every 15 minutes).
    ringingEnv: { registration: serverRingerRegistration, startTimer: workerTimer, openEvents: () => () => ({ close: () => {} }),
      locks: browserLocks, channel: browserChannel, openStore: browserStore, supported: browserSupportsRinging,
      leaderStaleMs: Number(new URLSearchParams(window.location.search).get('stale')) || undefined,
      output: RING_SOUND_AND_NOTIFICATIONS,
      // Browser tests record what would sound or show (`window.__larmuOutput`) instead of playing it.
      ...(ringAt === null ? { audio: webAudio(), notify: typeof Notification === 'undefined' ? null : browserNotify } : recordingOutput()) },
  };
}

/**
 * Google, mocked (no call to Google). Signing in leaves the page and comes back as the real one does — “Google” is a load of
 * this same path, the answer waiting in sessionStorage — so the way back runs as after Google: a new page, memory gone. The
 * load keeps the query the page was opened with (the invite page drops it from the address), so this mock comes back too.
 * `?google=cancel`: back without an account. `?redirect=off`: the page cannot leave (the popup instead, at once).
 * The browser's account chooser (FedCM, user decision 2026-12-09) only with `?fedcm=`: `on` (an account is picked), `close`
 * or `abort` (closed, not shown or aborted: one line, Google's page on this tab's next press), `none` (certainly broken: Google's
 * page at once), `fail` (another failure). Asked on `window.__larmuFedCm`.
 */
function mockGoogle(): IdTokenSource {
  const opened = window.location.search;
  const query = new URLSearchParams(opened);
  const ANSWER = 'larmu:mockGoogle';
  const account = { idToken: 'mock-id-token', displayName: '지민' };
  const later = () => new Promise((r) => setTimeout(r, 200));
  const fedcm = query.get('fedcm');
  const chooser = { asked: 0 };
  (window as unknown as { __larmuFedCm?: typeof chooser }).__larmuFedCm = chooser;
  return {
    prepare() {},
    canFedCm: () => fedcm !== null,
    async fedCm() {
      chooser.asked += 1;
      if (fedcm === 'none') throw new SignInError('noChooser');
      await later();
      if (fedcm === 'abort' || fedcm === 'close') throw new SignInError('cancelled');
      if (fedcm === 'fail') throw new SignInError('failed');
      return account;
    },
    googleAccount: async () => { await later(); return account; },
    canRedirect: () => query.get('redirect') !== 'off',
    async redirect() {
      sessionStorage.setItem(ANSWER, query.get('google') === 'cancel' ? 'none' : 'account');
      window.location.assign(window.location.pathname + opened);
      await new Promise(() => {}); // the page is leaving
    },
    async redirectResult() {
      const answer = sessionStorage.getItem(ANSWER);
      sessionStorage.removeItem(ANSWER);
      await later();
      return answer === 'account' ? account : null;
    },
  };
}

/** Browser tests (web/e2e): what this page would play or show, in order, on `window.__larmuOutput`. */
function recordingOutput(): { audio: AudioPort; notify: Notify } {
  const log: { what: 'start' | 'stop' | 'notify' | 'close'; tag?: string; at: number }[] = [];
  (window as unknown as { __larmuOutput: typeof log }).__larmuOutput = log;
  const note = (what: (typeof log)[number]['what'], tag?: string) => log.push({ what, tag, at: Date.now() });
  const audio: AudioPort = {
    state: () => 'ok', unlock: async () => 'ok', playTest: async () => true, subscribe: () => () => {},
    startRing: () => note('start'), stopRing: () => note('stop'), suspend: () => {}, resume: () => {},
  };
  const notify: Notify = (_title, options) => {
    note('notify', options.tag);
    return { close: () => note('close', options.tag), addEventListener: () => {} };
  };
  return { audio, notify };
}
