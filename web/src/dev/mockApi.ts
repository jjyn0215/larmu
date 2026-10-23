/**
 * Development-only stand-in for `/api/v1` and Google sign-in (`?mock` in a dev build; never in production). Sample data in
 * the shape of the server DTOs so the web can be run, tried and screenshotted without a server or a Google account.
 * `?mock=out` starts signed out, `?mock=conflict` answers the first save of “가족 아침 식사” with 409. The occurrence
 * planning below is a crude stand-in for the server's (whole days, offset at noon) — the product web never plans.
 */
import type { IdTokenSource } from '../session/googleSignIn';

type Json = Record<string, unknown>;
const USER = '00000000-0000-4000-8000-00000000a11c';
const G1 = '00000000-0000-4000-8000-000000000001';
const G2 = '00000000-0000-4000-8000-000000000002';
const G3 = '00000000-0000-4000-8000-000000000003';

interface MockAlarm { id: string; title: string; time: string; days: number; zone: string; enabled: boolean; groupId?: string; optedIn: boolean; rev: number; by?: string }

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
  return { alarmId: a.id, userId: USER, optedIn: a.optedIn, revision: String(c.rev), snoozeMinutes: 5, dismissScope: c.scope, snoozeScope: 'SELF_DEVICES',
    allowRemoteDismiss: c.d, allowRemoteSnooze: c.s, dismissConsentEpoch: '1', snoozeConsentEpoch: '1' };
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
    out.push({ occurrenceId: `${a.id.slice(0, 8)}-${date}`, alarmId: a.id, scheduleVersion: '1', plannedAt: new Date(at).toISOString(), alarmLocalDate: date,
      displayLocalDate: dateIn(zone, at), localLabel: `${dateIn(zone, at)} ${pad(h)}:${pad(mi)}`, title: a.title, scope: a.groupId ? 'GROUP' : 'PERSONAL', optedIn: a.optedIn });
  }
  return out;
}

export function mockApi(mode: string): { fetch: typeof fetch; tokenSource: IdTokenSource } {
  let signedIn = mode !== 'out';
  let conflictOnce = mode === 'conflict';
  const profile = { userId: USER, displayName: '지민', email: 'jimin@example.com', uiLanguage: 'ko', formatLocale: 'ko-KR', displayZoneId: 'Asia/Seoul', hourCycle: 'H23',
    age16ConfirmedAt: '2026-10-01T00:00:00Z', agePolicyVersion: '1', termsVersion: '1', privacyVersion: '1', profileRevision: '1' };
  const json = (status: number, body?: unknown) => new Response(body === undefined ? null : JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
  const error = (status: number, code: string, extra: Json = {}) => json(status, { code, messageKey: `error.${code}`, requestId: 'mock', ...extra });

  const fetcher = (async (input: RequestInfo | URL, init?: RequestInit) => {
    await new Promise((r) => setTimeout(r, 120));
    const url = new URL(String(input), window.location.origin);
    const path = url.pathname.replace(/^\/api\/v1/, '');
    const method = init?.method ?? 'GET';
    const body = init?.body ? JSON.parse(String(init.body)) as Json : {};
    if (path === '/sessions/web' && method === 'POST') { signedIn = true; return json(201, { userId: USER, deviceId: 'web-1', csrfToken: 'mock-csrf', sessionEpoch: '1', expiresAt: '2026-12-01T00:00:00Z' }); }
    if (!signedIn) return error(401, 'UNAUTHENTICATED');
    if (path === '/sessions/csrf') return json(200, { csrfToken: 'mock-csrf' });
    if (path === '/sessions/revoke') { signedIn = false; return json(204); }
    if (path === '/account/profile') return json(200, profile);
    const groupDto = (g: (typeof groups)[number]) => ({ ...g, revision: '1', archived: false, membershipEpoch: '1', shareRevision: String(g.shareRevision), successorConsent: false,
      ownerChange: g.role === 'OWNER' ? g.ownerChange : undefined });
    if (path === '/groups') return json(200, { groups: groups.map(groupDto), groupLimit: 10 });
    const gm = /^\/groups\/([^/]+)(\/occurrences|\/invites|\/members\/me\/sharing|\/members\/([^/]+))?$/.exec(path);
    const g = gm && groups.find((x) => x.groupId === gm[1]);
    if (gm && g) {
      const list = members[g.groupId] ?? [{ userId: USER, displayName: '지민', role: g.role, joinedAt: '2026-09-01T00:00:00Z' }];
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
      const a: MockAlarm = { id: `a0000000-0000-4000-8000-${String(Date.now()).slice(-12)}`, title: String(body.title), time: String(s.localTime), days: Number(s.weekdays), zone: String(s.zoneId), enabled: s.enabled !== false, optedIn: true, rev: 1 };
      alarms.push(a);
      return json(201, dto(a));
    }
    if (path === '/plan') {
      const from = url.searchParams.get('from') ? Date.parse(url.searchParams.get('from')!) : Date.now();
      const to = url.searchParams.get('to') ? Date.parse(url.searchParams.get('to')!) : from + 7 * 86_400_000;
      const items = alarms.flatMap((a) => occurrences(a, from, to, profile.displayZoneId)).sort((x, y) => Date.parse(String(x.plannedAt)) - Date.parse(String(y.plannedAt)));
      return json(200, { displayZoneId: profile.displayZoneId, formatLocale: 'ko-KR', hourCycle: 'H23', from: new Date(from).toISOString(), to: new Date(to).toISOString(), items, generatedAt: new Date().toISOString(), truncated: false });
    }
    const pm = /^\/alarms\/([^/]+)\/(participation|consents\/revoke)$/.exec(path);
    const pa = pm && alarms.find((x) => x.id === decodeURIComponent(pm[1]));
    if (pm && pa) {
      const c = consent[pa.id] ?? (consent[pa.id] = { d: false, s: false, scope: 'SELF_DEVICES', rev: 1 });
      if (pm[2] === 'participation') {
        pa.optedIn = Boolean(body.optedIn);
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
      return json(200, { alarmId: a.id, scheduleVersion: '1', planAlgorithmVersion: 1, displayZoneId: profile.displayZoneId, formatLocale: 'ko-KR', hourCycle: 'H23',
        occurrences: occurrences(a, Date.now(), Date.now() + 7 * 86_400_000, profile.displayZoneId), generatedAt: new Date().toISOString() });
    }
    if (a && m?.[2] === '/devices') {
      const states = APPLY[a.id.slice(-1)] ?? ['APPLIED', 'APPLIED'];
      return json(200, { alarmId: a.id, revision: String(a.rev), devices: ['Galaxy S24', 'Galaxy A40'].map((name, i) => ({
        deviceId: `d${i}`, platform: 'ANDROID', alarmEnabled: true, current: false, displayName: name, applyState: a.optedIn ? states[i] : 'OFF',
        appliedRevision: states[i] === 'APPLIED' ? String(a.rev) : undefined })) });
    }
    if (a && method === 'PATCH') {
      if (conflictOnce && a.rev === 42) {
        conflictOnce = false;
        a.time = '07:40'; a.title = '가족 아침'; a.rev += 1; a.by = '민아';
        return error(409, 'REVISION_CONFLICT', { currentRevision: String(a.rev), latestAlarm: dto(a) });
      }
      if (String(a.rev) !== String(body.baseRevision)) return error(409, 'REVISION_CONFLICT', { currentRevision: String(a.rev), latestAlarm: dto(a) });
      const s = body.schedule as Json;
      Object.assign(a, { title: String(body.title), time: String(s.localTime), days: Number(s.weekdays), zone: String(s.zoneId), enabled: s.enabled !== false, rev: a.rev + 1, by: '지민' });
      return json(200, dto(a));
    }
    return error(404, 'NOT_FOUND');
  }) as typeof fetch;

  return {
    fetch: fetcher,
    tokenSource: { prepare() {}, googleIdToken: async () => { await new Promise((r) => setTimeout(r, 200)); return 'mock-id-token'; } },
  };
}
