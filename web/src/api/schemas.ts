import { z } from 'zod';

// No code generation (zod's JIT tries `new Function`): the CSP has no 'unsafe-eval' (W13, deploy/Caddyfile), and the test of
// whether it may would itself be reported as a violation.
z.config({ jitless: true });

/*
 * PRD 7.2 answers as the web reads them. Mirror of shared `protocol/Api.kt`·`Messages.kt` (written by hand, PRD 10 "OpenAPI 생성
 * P1"); `pnpm test:contract` parses real route answers written by the server tests (WebContractTest) with these schemas, and
 * fails on a missing field, a wrong type or a server field these schemas do not know. Unknown fields are dropped when reading
 * (tolerant client, like ProtocolJson.tolerant). 64-bit revisions/epochs/cursors stay decimal strings (no precision loss);
 * compare them with BigInt.
 */

export const decimal = z.string().regex(/^(0|[1-9][0-9]{0,18})$/, 'decimal string');
export const instant = z.iso.datetime();
export const localDate = z.iso.date();
const minuteTime = z.string().regex(/^[0-2][0-9]:[0-5][0-9]$/, 'HH:mm');
const int = z.number().int();
/** Optional on the wire: the server omits absent values (explicitNulls = false); null is tolerated. */
const opt = <T extends z.ZodType>(schema: T) => schema.nullish();

export const HourCycle = z.enum(['H12', 'H23']);
export const Platform = z.enum(['ANDROID', 'IOS', 'DESKTOP', 'WEB']);
export const GroupRole = z.enum(['OWNER', 'ADMIN', 'MEMBER']);
export const AlarmScope = z.enum(['PERSONAL', 'GROUP']);
export const ActionType = z.enum(['DISMISS', 'SNOOZE']);
export const ActionScope = z.enum(['SELF_DEVICES', 'CONSENTED_GROUP']);
export const OwnKind = z.enum(['NONE', 'SNOOZED', 'DISMISSED']);
export const MemberStatus = z.enum(['SCHEDULED', 'RINGING', 'SNOOZED', 'DISMISSED', 'MISSED', 'EXPIRED']);
export const ResponseSource = z.enum(['SELF', 'GROUP_APPLIED']);
export const ApplyState = z.enum(['PENDING', 'SENT', 'APPLIED', 'FAILED', 'OFF', 'UNKNOWN']);

export const OwnStateDto = z.object({
  occurrenceId: z.string(), kind: OwnKind, snoozeUntil: opt(instant), ownSnoozeCount: int, remoteSnoozeCount: int, revision: decimal,
  actionAt: opt(instant), lastActionId: opt(z.string()),
});

export const ScheduleDto = z.object({
  scheduleVersion: decimal, effectiveAt: instant, localTime: minuteTime, weekdays: int, zoneId: z.string(), startDate: localDate,
  endDate: opt(localDate), enabled: z.boolean(),
});

export const AlarmDefinitionDto = z.object({
  alarmId: z.string(), scope: AlarmScope, ownerUserId: opt(z.string()), groupId: opt(z.string()), title: z.string(), revision: decimal,
  schedule: ScheduleDto, deletedAt: opt(instant), updatedAt: opt(instant), updatedByDisplayName: opt(z.string()),
  /** S1-d9: when an imported alarm came to the server; `/ring-plan` already leaves out what was before it (nothing to do here). */
  ringableFrom: opt(instant),
});

export const ParticipationDto = z.object({
  alarmId: z.string(), userId: z.string(), optedIn: z.boolean(), revision: decimal, membershipEpoch: opt(decimal), snoozeMinutes: int,
  dismissScope: ActionScope, snoozeScope: ActionScope, allowRemoteDismiss: z.boolean(), allowRemoteSnooze: z.boolean(),
  dismissConsentEpoch: decimal, snoozeConsentEpoch: decimal,
  /** S1-d9: when a group alarm was last opted in to; `/ring-plan` already leaves out what was planned before it. */
  optedInAt: opt(instant),
  /** sound-plan: the sound I ring it with (an AlarmSound id); absent from a server before it (the default then). */
  sound: opt(z.string()),
});

export const BindingDto = z.object({ deviceId: z.string(), alarmId: z.string(), enabled: z.boolean(), revision: decimal });

export const AlarmDto = z.object({ definition: AlarmDefinitionDto, participation: opt(ParticipationDto), canEdit: z.boolean(), membershipEpoch: opt(decimal) });

/** [ringerEnabled] (S1-d): WEB rows only — the browser is registered for “이 브라우저에서 울리기”. */
export const DeviceDto = z.object({
  deviceId: z.string(), platform: Platform, alarmEnabled: z.boolean(), capabilities: z.array(z.string()), engineVersion: opt(z.string()),
  planAlgorithmVersion: opt(int), tzdbVersion: opt(z.string()), schemaVersion: opt(int), appVersion: opt(z.string()), osVersion: opt(z.string()),
  hasPushToken: z.boolean(), lastSeenAt: opt(instant), createdAt: instant, current: z.boolean(), displayName: opt(z.string()),
  pendingAlarms: opt(int), failedAlarms: opt(int), ringerEnabled: opt(z.boolean()),
});

/**
 * S1-d: a 401 `SESSION_REVOKED` carries [reason] (`REPLACED_BY_NEW_WEB_SESSION`: a newer web sign-in replaced this browser);
 * a 422 `RINGER_LIMIT_EXCEEDED` carries [activeRingers], the other browsers ringing now.
 */
export const ApiError = z.object({
  code: z.string(), messageKey: z.string(), requestId: z.string(), currentRevision: opt(decimal), memberState: opt(OwnStateDto),
  latestAlarm: opt(AlarmDto), participation: opt(ParticipationDto), reason: opt(z.string()), activeRingers: opt(z.array(DeviceDto)),
});

// ------------------------------------------------------------------ account / devices / sessions

export const ProfileDto = z.object({
  userId: z.string(), displayName: z.string(), email: opt(z.string()), uiLanguage: z.string(), formatLocale: z.string(), displayZoneId: z.string(),
  hourCycle: HourCycle, termsVersion: z.string(), privacyVersion: z.string(),
  /** Only accounts made with the earlier 16+ self-confirmation have these (PRD rev 9 removed the age check); the web shows neither. */
  age16ConfirmedAt: opt(instant), agePolicyVersion: opt(z.string()),
  profileRevision: decimal,
});

/** Limits come from the account's plan (S1-d); [activeAlarmDevices] may exceed [alarmDeviceLimit] for devices active before a lower limit. */
export const DeviceList = z.object({
  devices: z.array(DeviceDto), activeAlarmDevices: int, alarmDeviceLimit: int, activeWebRingers: opt(int), webRingerLimit: opt(int),
  webSessionLimit: opt(int),
});

/** S1-d2: a browser session of the caller that a web sign-in revoked (its name, last access, whether it rang). */
export const ReplacedWebSessionDto = z.object({ deviceName: opt(z.string()), lastSeenAt: opt(instant), wasRinging: z.boolean() });

export const WebSessionResponse = z.object({
  userId: z.string(), deviceId: z.string(), csrfToken: z.string(), sessionEpoch: decimal, expiresAt: instant, replacedWebSessions: opt(int),
  replaced: opt(z.array(ReplacedWebSessionDto)),
});
export const CsrfResponse = z.object({ csrfToken: z.string() });

/**
 * web-qr (user decision 2026-12-09): a browser's QR sign-in (shared `Pairing.kt`). `POST /pairings/web` answers [PairingCreated]:
 * the QR's token, the code shown beside it and the poll secret, which this page keeps in memory only (never stored, never in the
 * QR). `GET /pairings/{id}` answers [PairingStatus]; the completion answers a [WebSessionResponse] with the session cookie.
 */
export const PairingState = z.enum(['PENDING', 'SCANNED', 'APPROVED', 'REJECTED', 'CONSUMED', 'EXPIRED']);
export const PairingCreated = z.object({ pairingId: z.string(), qrToken: z.string(), pollSecret: z.string(), code: z.string(), expiresAt: instant });
export const PairingStatus = z.object({ status: PairingState, expiresAt: instant });
export const ReauthResponse = z.object({ validUntil: instant });

// ------------------------------------------------------------------ groups / invites

export const OwnerChangeDto = z.object({ at: instant, reason: z.enum(['AUTO_LEFT', 'AUTO_DELETED', 'TRANSFER']), fromDisplayName: opt(z.string()) });

export const GroupDto = z.object({
  groupId: z.string(), name: z.string(), revision: decimal, role: GroupRole, memberCount: int, archived: z.boolean(), membershipEpoch: decimal,
  shareResponse: z.boolean(), shareRevision: decimal, successorConsent: z.boolean(), color: opt(int), ownerChange: opt(OwnerChangeDto),
});

export const GroupMemberDto = z.object({ userId: z.string(), displayName: z.string(), role: GroupRole, joinedAt: instant });
export const GroupDetail = z.object({ group: GroupDto, members: z.array(GroupMemberDto) });
export const GroupList = z.object({ groups: z.array(GroupDto), groupLimit: int });
export const SuccessionPreview = z.object({ groupId: z.string(), outcome: z.enum(['TRANSFER', 'ARCHIVE']), successorUserId: opt(z.string()) });
export const InviteCreated = z.object({ inviteId: z.string(), token: z.string(), expiresAt: instant, maxUses: int });
export const InvitePreview = z.object({
  groupName: z.string(), inviterDisplayName: opt(z.string()), memberCount: int, expiresAt: instant, alreadyMember: z.boolean(),
  alarmCount: opt(int), orb: opt(int),
});
export const InviteDto = z.object({
  inviteId: z.string(), createdAt: instant, expiresAt: instant, maxUses: int, usedCount: int, revoked: z.boolean(), creatorDisplayName: opt(z.string()),
});
export const InviteList = z.object({ invites: z.array(InviteDto) });
export const SharingDto = z.object({ groupId: z.string(), shareResponse: z.boolean(), shareRevision: decimal });

// ------------------------------------------------------------------ alarms / projections

export const AlarmList = z.object({ alarms: z.array(AlarmDto), nextCursor: opt(z.string()) });

export const PlanOccurrenceDto = z.object({
  occurrenceId: z.string(), alarmId: z.string(), scheduleVersion: decimal, plannedAt: instant, alarmLocalDate: localDate, displayLocalDate: localDate,
  localLabel: z.string(), title: opt(z.string()), scope: opt(AlarmScope), optedIn: opt(z.boolean()),
});

export const SchedulePlanResponse = z.object({
  displayZoneId: z.string(), formatLocale: z.string(), hourCycle: HourCycle, from: instant, to: instant, items: z.array(PlanOccurrenceDto),
  generatedAt: instant, truncated: z.boolean(),
});

export const AlarmPlanProjection = z.object({
  alarmId: z.string(), scheduleVersion: decimal, planAlgorithmVersion: int, displayZoneId: z.string(), formatLocale: z.string(), hourCycle: HourCycle,
  occurrences: z.array(PlanOccurrenceDto), generatedAt: instant,
});

export const TodayResponse = z.object({
  displayZoneId: z.string(), formatLocale: z.string(), hourCycle: HourCycle, items: z.array(PlanOccurrenceDto), generatedAt: instant,
});

export const RingPlanRemoteStop = z.object({ type: ActionType, until: opt(instant) });

export const RingPlanItem = z.object({
  occurrenceId: z.string(), alarmId: z.string(), scheduleVersion: decimal, plannedAt: instant, expiresAt: instant, lateRingUntil: instant,
  title: z.string(), scope: AlarmScope, groupId: opt(z.string()), localLabel: z.string(), ownState: OwnKind, snoozeUntil: opt(instant),
  snoozeCount: int, remoteSnoozeCount: int, memberRevision: decimal, snoozeMinutes: int, dismissScope: ActionScope, snoozeScope: ActionScope,
  remoteStopped: opt(RingPlanRemoteStop),
  /** sound-plan: my sound for this alarm; one this browser does not have rings as the default. */
  sound: opt(z.string()),
});

export const RingPlanResponse = z.object({
  userId: z.string(), serverNow: instant, generatedAt: instant, cursor: decimal, from: instant, to: instant, truncated: z.boolean(),
  items: z.array(RingPlanItem),
});

export const MemberStatusView = z.object({
  userId: z.string(), displayName: z.string(), visible: z.boolean(), status: opt(MemberStatus), source: opt(ResponseSource), respondedAt: opt(instant),
});

export const GroupOccurrenceDto = z.object({
  occurrenceId: z.string(), alarmId: z.string(), title: z.string(), plannedAt: instant, displayLocalDate: localDate, localLabel: z.string(),
  members: z.array(MemberStatusView), hiddenCount: int, publicUpdatedAt: opt(instant),
});
export const GroupOccurrencesPage = z.object({ items: z.array(GroupOccurrenceDto), nextCursor: opt(z.string()) });

export const HistoryEffectDto = z.object({ type: ActionType, actorDisplayName: opt(z.string()) });
export const HistoryItem = z.object({
  occurrenceId: z.string(), alarmId: z.string(), title: opt(z.string()), plannedAt: instant, status: MemberStatus, source: opt(ResponseSource),
  ownState: OwnStateDto, appliedEffects: z.array(ActionType), effects: opt(z.array(HistoryEffectDto)),
});
export const HistoryPage = z.object({ items: z.array(HistoryItem), nextCursor: opt(z.string()) });

export const AlarmDeviceStatusDto = z.object({
  deviceId: z.string(), platform: Platform, alarmEnabled: z.boolean(), current: z.boolean(), displayName: opt(z.string()), binding: opt(BindingDto),
  applyState: ApplyState, appliedRevision: opt(decimal), updatedAt: opt(instant), lastSeenAt: opt(instant),
});
export const AlarmDeviceList = z.object({ alarmId: z.string(), revision: decimal, devices: z.array(AlarmDeviceStatusDto) });

// ------------------------------------------------------------------ actions / sync

export const FanOutSummary = z.object({ status: z.string(), reason: opt(z.string()), targeted: int, skipped: int });
export const ActionResponse = z.object({ occurrenceId: z.string(), alarmId: z.string(), accepted: z.boolean(), state: OwnStateDto, fanOut: FanOutSummary });

/** PRD 7.3 message types known to this web. Another `type` is a newer message: skipped, never a parse failure of the page. */
export const MESSAGE_TYPES = ['ALARM_UPSERT', 'ALARM_DELETE', 'MEMBER_STATE_CHANGED', 'STOP_OCCURRENCE', 'SNOOZE_OCCURRENCE', 'CONSENT_CHANGED',
  'REMOTE_EFFECT_REVOKED', 'SHARING_CHANGED', 'SESSION_REVOKED', 'PARTICIPATION_CHANGED', 'SYNC_FETCH_HINT'] as const;

/** One event of `/sync` or SSE `event: envelope`; [payload] is JSON text of the typed body. */
export const Envelope = z.object({
  schemaVersion: int, eventId: z.string(), channel: z.enum(['STATE', 'COMMAND']), type: z.string(), planAlgorithmVersion: int,
  engineCapabilities: z.array(z.string()), targetUserId: z.string(), targetDeviceId: z.string(), sessionEpoch: decimal, groupId: opt(z.string()),
  membershipEpoch: opt(decimal), aggregateId: z.string(), aggregateRevision: decimal, eventSeq: decimal, effectId: opt(z.string()),
  originActionId: opt(z.string()), source: opt(z.enum(['SELF', 'GROUP_REMOTE'])), targetConsentEpoch: opt(decimal), issuedAt: instant,
  effectiveAt: opt(instant), expiresAt: opt(instant), payload: z.string(),
});

/** Events stay raw here: each is read on its own with [Envelope] (one unreadable event never drops the page). */
export const SyncPage = z.object({ events: z.array(z.record(z.string(), z.unknown())), nextCursor: decimal, hasMore: z.boolean() });

// ------------------------------------------------------------------ rights

export const AccountData = z.object({
  profile: ProfileDto, devices: z.array(DeviceDto), groups: z.array(GroupDto), personalAlarms: z.array(AlarmDefinitionDto),
  participations: z.array(ParticipationDto), historyItems: int, generatedAt: instant,
});
export const JobAccepted = z.object({ jobId: z.string(), status: z.string(), statusToken: opt(z.string()), acceptedAt: instant });
export const JobStatus = z.object({
  jobId: z.string(), status: z.string(), requestedAt: instant, completedAt: opt(instant), steps: z.array(z.string()), expiresAt: opt(instant),
});

/** Answer schemas by DTO name (the golden files are named after them). */
export const answerSchemas = {
  ApiError, ProfileDto, DeviceDto, DeviceList, WebSessionResponse, CsrfResponse, ReauthResponse, PairingCreated, PairingStatus, GroupDto, GroupDetail, GroupList,
  SuccessionPreview, InviteCreated, InvitePreview, InviteList, SharingDto, AlarmDto, AlarmList, ParticipationDto, SchedulePlanResponse,
  AlarmPlanProjection, TodayResponse, RingPlanResponse, GroupOccurrencesPage, HistoryPage, AlarmDeviceList, ActionResponse, SyncPage,
  AccountData, JobAccepted, JobStatus,
} as const;

export type ApiErrorBody = z.infer<typeof ApiError>;
export type Profile = z.infer<typeof ProfileDto>;
export type Device = z.infer<typeof DeviceDto>;
export type DeviceListAnswer = z.infer<typeof DeviceList>;
export type WebSession = z.infer<typeof WebSessionResponse>;
export type Pairing = z.infer<typeof PairingCreated>;
export type PairingStateName = z.infer<typeof PairingState>;
export type Group = z.infer<typeof GroupDto>;
export type Alarm = z.infer<typeof AlarmDto>;
export type Participation = z.infer<typeof ParticipationDto>;
export type Sharing = z.infer<typeof SharingDto>;
export type RingPlan = z.infer<typeof RingPlanResponse>;
export type RingPlanEntry = z.infer<typeof RingPlanItem>;
export type SchedulePlan = z.infer<typeof SchedulePlanResponse>;
export type Action = z.infer<typeof ActionResponse>;
export type EnvelopeEvent = z.infer<typeof Envelope>;

// ------------------------------------------------------------------ requests (encoded as the strict server reads them)

export type OccurrenceActionRequest = {
  actionId: string; type: z.infer<typeof ActionType>; requestedScope: 'SELF_DEVICES'; baseMemberRevision: string; clientActionAt: string; snoozeUntil?: string;
};
export type ConsentRevokeRequest = { type: 'DISMISS' | 'SNOOZE' | 'BOTH' };
/**
 * PUT /alarms/{id}/participation (shared `ParticipationUpdate`): the whole participation with the revision it was read at
 * (D6 CAS, 409 carries the server's). Opting out also ends both remote consents on the server; a web session may opt in/out
 * and narrow, never grant a remote consent or widen a scope (D9 → 403 WEB_GRANT_NOT_SUPPORTED).
 */
export type ParticipationUpdate = {
  optedIn: boolean; snoozeMinutes: number; dismissScope: z.infer<typeof ActionScope>; snoozeScope: z.infer<typeof ActionScope>;
  allowRemoteDismiss: boolean; allowRemoteSnooze: boolean; baseRevision: string; consentConfirmed?: boolean;
  /** sound-plan: a new sound; absent keeps the one there. */
  sound?: string;
};
export type SharingUpdate = { shareResponse: boolean; baseShareRevision: string };
export type DeviceUpdate = { alarmEnabled?: boolean; displayName?: string };
export type ScheduleRule = { localTime: string; weekdays: number; zoneId: string; startDate: string; endDate?: string; enabled?: boolean };
export type AlarmCreate = { scope: z.infer<typeof AlarmScope>; groupId?: string; title: string; schedule: ScheduleRule };
export type AlarmUpdate = { title: string; schedule: ScheduleRule; baseRevision: string };
export type GroupCreate = { name: string; color?: number };
export type GroupUpdate = { name: string; baseRevision: string; color?: number };
export type InviteCreate = { ttlHours?: number; maxUses?: number };
export type PreferencesUpdate = { uiLanguage?: string; formatLocale?: string; displayZoneId?: string; hourCycle?: z.infer<typeof HourCycle>; baseRevision: string };
export type ProfileUpdate = { displayName: string; baseRevision: string };
export type EnrollRequest = {
  idToken: string; termsVersion: string; privacyVersion: string; displayName: string;
  uiLanguage: string; formatLocale: string; displayZoneId: string; hourCycle: z.infer<typeof HourCycle>;
};
export type DeletionRequest = { confirm: boolean; successors?: { groupId: string; userId: string }[] };
/** The viewer's rendering of a projection; `uiLanguage` is the language the web shows (the server labels' words, i18n S2). */
export type ViewQuery = { displayZoneId?: string; formatLocale?: string; hourCycle?: z.infer<typeof HourCycle>; uiLanguage?: string };
