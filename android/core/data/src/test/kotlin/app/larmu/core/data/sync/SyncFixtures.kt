package app.larmu.core.data.sync

import app.larmu.core.data.net.ApiJson
import app.larmu.core.data.net.DeviceDto
import app.larmu.core.data.net.GroupDto
import app.larmu.core.data.net.ProfileDto
import app.larmu.core.data.net.SnapshotAlarmDto
import app.larmu.core.data.net.SyncPageDto
import app.larmu.core.data.net.SyncSnapshotDto
import app.larmu.core.data.net.TombstoneDto
import app.larmu.core.logic.ActionScope
import app.larmu.core.logic.ActionType
import app.larmu.core.logic.AlarmRules
import app.larmu.core.logic.AlarmScope
import app.larmu.core.logic.protocol.BindingDto
import app.larmu.core.logic.protocol.Body
import app.larmu.core.logic.protocol.Channel
import app.larmu.core.logic.protocol.DefinitionDto
import app.larmu.core.logic.protocol.EffectDto
import app.larmu.core.logic.protocol.Envelope
import app.larmu.core.logic.protocol.OwnStateDto
import app.larmu.core.logic.protocol.ParticipationDto
import app.larmu.core.logic.protocol.ScheduleDto
import app.larmu.core.logic.protocol.Wire
import app.larmu.core.logic.ring.OwnKind
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** Builders of the server's sync answers for the ledger and sync tests (u1 on device d1, session epoch 1). */
object SyncFixtures {
    const val USER = "11111111-1111-4111-8111-111111111111"
    const val DEVICE = "22222222-2222-4222-8222-222222222222"
    const val OTHER_DEVICE = "33333333-3333-4333-8333-333333333333"
    const val ALARM = "aaaaaaaa-0000-4000-8000-000000000001"
    const val ALARM2 = "aaaaaaaa-0000-4000-8000-000000000002"
    const val GROUP = "99999999-0000-4000-8000-000000000001"
    const val OCCURRENCE = "0ccccccc-0000-5000-8000-000000000001"

    val KEY = LedgerKey(USER, DEVICE)
    val T0: Instant = Instant.parse("2026-12-31T00:00:00Z")

    fun schedule(version: Long = 1, effectiveAt: Instant = T0, time: LocalTime = LocalTime.of(7, 0)) =
        ScheduleDto(version, effectiveAt, time, 0x7F, "Asia/Seoul", LocalDate.of(2026, 12, 31), null, true)

    fun definition(revision: Long = 1, schedule: ScheduleDto = schedule(), title: String = "Wake", id: String = ALARM, groupId: String? = null) =
        DefinitionDto(
            alarmId = id, scope = if (groupId == null) AlarmScope.PERSONAL else AlarmScope.GROUP, ownerUserId = USER.takeIf { groupId == null },
            groupId = groupId, title = title, revision = revision, schedule = schedule, updatedAt = T0,
        )

    fun participation(revision: Long = 1, snooze: Int = 5, id: String = ALARM, user: String = USER) = ParticipationDto(
        alarmId = id, userId = user, optedIn = true, revision = revision, snoozeMinutes = snooze, dismissScope = ActionScope.SELF_DEVICES,
        snoozeScope = ActionScope.SELF_DEVICES, allowRemoteDismiss = false, allowRemoteSnooze = false, dismissConsentEpoch = 0,
        snoozeConsentEpoch = 0, sound = "classic",
    )

    fun binding(revision: Long = 1, enabled: Boolean = true, device: String = DEVICE, id: String = ALARM) = BindingDto(device, id, enabled, revision)

    fun ownState(revision: Long, kind: OwnKind = OwnKind.DISMISSED, occurrence: String = OCCURRENCE) =
        OwnStateDto(occurrence, kind, null, 0, 0, revision, T0, null)

    fun effect(id: String, occurrence: String = OCCURRENCE) =
        EffectDto(id, "0aaaaaaa-0000-4000-8000-000000000001", occurrence, ActionType.DISMISS, 1, T0.plusSeconds(600))

    fun group(epoch: Long = 1, shareRevision: Long = 1) = GroupDto(
        groupId = GROUP, name = "Home", revision = 1, role = "MEMBER", memberCount = 2, archived = false, membershipEpoch = epoch,
        shareResponse = true, shareRevision = shareRevision, successorConsent = false,
    )

    val PROFILE = ProfileDto(USER, "Alice", null, "ko", "ko-KR", "Asia/Seoul", "H23", null, null, "2026-12-04", "2026-12-21", "1")

    fun device(id: String = DEVICE) = DeviceDto(
        deviceId = id, platform = "ANDROID", alarmEnabled = true, capabilities = emptyList(), hasPushToken = false,
        createdAt = "2026-12-30T00:00:00Z", current = true,
    )

    fun snapshot(
        cursor: Long,
        alarms: List<SnapshotAlarmDto> = emptyList(),
        tombstones: List<TombstoneDto> = emptyList(),
        groups: List<GroupDto> = emptyList(),
        user: String = USER,
        device: String = DEVICE,
    ) = SyncSnapshotDto(cursor, T0, PROFILE.copy(userId = user), device(device), 1, groups, alarms, tombstones)

    fun snapshotAlarm(
        definition: DefinitionDto = definition(),
        versions: List<ScheduleDto> = listOf(definition.schedule),
        participation: ParticipationDto? = participation(),
        binding: BindingDto? = null,
        ownStates: List<OwnStateDto> = emptyList(),
        effects: List<EffectDto> = emptyList(),
        membershipEpoch: Long? = null,
    ) = SnapshotAlarmDto(definition, versions, participation, binding, ownStates, effects, membershipEpoch)

    /** An envelope for u1 on d1 carrying [body]; [eventId] doubles as its sequence's tail. */
    fun envelope(
        body: Body,
        seq: Long,
        aggregate: String = ALARM,
        revision: Long = 1,
        eventId: String = "eeeeeeee-0000-4000-8000-" + seq.toString().padStart(12, '0'),
        target: String = DEVICE,
        groupId: String? = null,
        membershipEpoch: Long? = null,
        channel: Channel = body.type.channel,
        expiresAt: Instant? = null,
    ) = Envelope(
        schemaVersion = Wire.SCHEMA_VERSION, eventId = eventId, channel = channel, type = body.type,
        planAlgorithmVersion = AlarmRules.PLAN_ALGORITHM_VERSION, engineCapabilities = emptyList(), targetUserId = USER,
        targetDeviceId = target, sessionEpoch = 1, groupId = groupId, membershipEpoch = membershipEpoch, aggregateId = aggregate,
        aggregateRevision = revision, eventSeq = seq, issuedAt = T0, expiresAt = expiresAt, payload = Wire.encodeBody(body),
    )

    fun element(envelope: Envelope): JsonElement = Json.parseToJsonElement(Wire.encode(envelope))

    fun page(next: Long, vararg events: JsonElement, more: Boolean = false) =
        ApiJson.app.encodeToString(SyncPageDto.serializer(), SyncPageDto(events.toList(), next, more))

    fun snapshotJson(s: SyncSnapshotDto) = ApiJson.app.encodeToString(SyncSnapshotDto.serializer(), s)
}
