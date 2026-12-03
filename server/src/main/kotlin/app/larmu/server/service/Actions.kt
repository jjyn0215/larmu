package app.larmu.server.service

import app.larmu.server.db.Alarms as AlarmsTable
import app.larmu.server.db.Cooldowns
import app.larmu.server.db.DeliveryAcks
import app.larmu.server.db.EffectApplications
import app.larmu.server.db.Effects
import app.larmu.server.db.Gates
import app.larmu.server.db.MemberStates
import app.larmu.server.db.Memberships
import app.larmu.server.db.Occurrences
import app.larmu.server.db.Participations
import app.larmu.server.db.SyncEvents
import app.larmu.server.db.instant
import app.larmu.server.db.sqlQuery
import app.larmu.server.db.sqlUpdate
import app.larmu.server.http.badRequest
import app.larmu.server.http.conflict
import app.larmu.server.http.forbidden
import app.larmu.server.http.notFound
import app.larmu.server.http.policy
import app.larmu.server.http.tooMany
import app.larmu.shared.domain.ActionGate
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.FanOutPlanner
import app.larmu.shared.domain.MemberActionGate
import app.larmu.shared.domain.OccurrencePlanner
import app.larmu.shared.domain.OwnActionRequest
import app.larmu.shared.domain.OwnKind
import app.larmu.shared.domain.OwnState
import app.larmu.shared.domain.Participation
import app.larmu.shared.domain.PlannedOccurrence
import app.larmu.shared.domain.ServerMemberReducer
import app.larmu.shared.domain.Uuids
import app.larmu.shared.protocol.AckBatch
import app.larmu.shared.protocol.AckBatchResult
import app.larmu.shared.protocol.AckStatus
import app.larmu.shared.protocol.ActionResponse
import app.larmu.shared.protocol.EffectDto
import app.larmu.shared.protocol.EffectSource
import app.larmu.shared.protocol.ExecutionReport
import app.larmu.shared.protocol.ExecutionStatus
import app.larmu.shared.protocol.FanOutSummary
import app.larmu.shared.protocol.MemberStateChanged
import app.larmu.shared.protocol.MessageType
import app.larmu.shared.protocol.OccurrenceReach
import app.larmu.shared.protocol.OccurrenceActionRequest
import app.larmu.shared.protocol.OwnStateDto
import app.larmu.shared.protocol.Platform
import app.larmu.shared.protocol.SnoozeOccurrence
import app.larmu.shared.protocol.StopOccurrence
import java.util.UUID
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlinx.datetime.Instant
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.greater
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insertIgnore
import org.jetbrains.exposed.sql.or
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update

/**
 * Only registered, alarm-enabled native ringing sessions report execution/ACKs or send GROUP actions (MVP, FR-029, PRD 7.2):
 * Android, and since M10 L3 the desktop app (it rings from the same engine and local ledger, U3: GROUP as on Android). iOS
 * stays refused until it rings.
 */
fun requireNativeAlarmActor(p: Principal) {
    if (p.kind == SessionKind.WEB || p.platform == Platform.WEB) forbidden("WEB_ACTION_NOT_SUPPORTED")
    if (p.platform !in NATIVE_ALARM_PLATFORMS) forbidden("PLATFORM_NOT_SUPPORTED")
    if (!p.alarmEnabled) forbidden("DEVICE_NOT_ALARM_ENABLED")
}

/** The platforms whose native sessions ring alarms and act on them (M10 L3). */
val NATIVE_ALARM_PLATFORMS = setOf(Platform.ANDROID, Platform.DESKTOP)

/**
 * Who may act on an occurrence before the body is read: native ringing sessions (Android, desktop) as before, and Web sessions (S1-c C2, FR-029 개정 7) whose
 * scope is checked by [requireActionScope]. Web sessions pass CSRF/Origin in the route; `alarmEnabled` does not apply to them.
 */
fun requireActionActor(p: Principal) {
    if (p.kind != SessionKind.WEB) requireNativeAlarmActor(p)
}

/** A Web session acts on its own devices only (SELF_DEVICES); GROUP stays native-only (W-D2/W-D3). */
fun requireActionScope(p: Principal, scope: ActionScope) {
    if (p.kind == SessionKind.WEB && scope != ActionScope.SELF_DEVICES) forbidden("WEB_ACTION_NOT_SUPPORTED")
}

/**
 * Group reach answers ([AckBatchResult.reach]) a user gets per minute: a phone reports a ringing occurrence every 20 s, three phones
 * and two group rings at once stay under it; asking faster gets no answer (the client holds as before).
 */
const val REACH_PER_MINUTE = 20

/** Web SELF actions are online only: the client clock may be off by this much at most (no 30-day offline window). */
val WEB_ACTION_CLOCK_WINDOW = 5.minutes

class Actions(private val app: App) {
    private val clock get() = app.clock

    /** Alarms the user may act on now, including ones deleted while an occurrence could still be open (PRD 6.4 마지막 단락). */
    private fun Transaction.actionableAlarms(userId: UUID, since: Instant): List<AlarmRecord> {
        val groups = Memberships.selectAll().where { (Memberships.userId eq userId) and Memberships.removedAt.isNull() }.map { it[Memberships.groupId] }
        return loadAlarms {
            ((AlarmsTable.ownerUserId eq userId) or (AlarmsTable.groupId inList groups)) and (AlarmsTable.deletedAt.isNull() or (AlarmsTable.deletedAt greater since))
        }
    }

    /**
     * Resolves a client occurrence ID against the server's own planning of alarms the user can access: the ID is only
     * accepted if shared planning of a verified definition produces it (forged/stale IDs → 404, PRD 7.1 Occurrence).
     */
    fun Transaction.resolve(userId: UUID, occurrenceId: UUID, around: Instant): Pair<AlarmRecord, PlannedOccurrence> {
        Occurrences.selectAll().where { Occurrences.id eq occurrenceId }.singleOrNull()?.let { row ->
            val alarm = loadAlarm(row[Occurrences.alarmId]) ?: notFound()
            val o = OccurrencePlanner.verify(alarm.timeline, row[Occurrences.scheduleVersion], row[Occurrences.plannedAt]) ?: notFound()
            if (accessible(alarm, userId)) return alarm to o
            notFound()
        }
        val from = around - OCCURRENCE_WINDOW - MemberActionGate.CLOCK_SKEW
        val until = around + MemberActionGate.CLOCK_SKEW
        for (alarm in actionableAlarms(userId, from)) {
            val o = OccurrencePlanner.plan(alarm.timeline, from, until).firstOrNull { it.id == occurrenceId.toString() } ?: continue
            materialize(alarm, o)
            return alarm to o
        }
        notFound()
    }

    private fun Transaction.accessible(alarm: AlarmRecord, userId: UUID) = when (alarm.scope) {
        AlarmScope.PERSONAL -> alarm.ownerUserId == userId
        AlarmScope.GROUP -> activeMembership(alarm.groupId!!, userId) != null
    }

    fun Transaction.materialize(alarm: AlarmRecord, o: PlannedOccurrence) {
        Occurrences.insertIgnore {
            it[id] = UUID.fromString(o.id); it[alarmId] = alarm.id; it[scheduleVersion] = o.scheduleVersion; it[plannedAt] = o.plannedAt
            it[localDate] = o.localDate; it[expiresAt] = o.expiresAt; it[createdAt] = clock.now()
        }
    }

    /** Ensures state+gate rows exist and locks them (FOR UPDATE) so concurrent actions on one member serialize. */
    private fun Transaction.lockMember(occurrenceId: UUID, userId: UUID, membershipEpoch: Long?): Pair<OwnState, ActionGate> {
        MemberStates.insertIgnore {
            it[MemberStates.occurrenceId] = occurrenceId; it[MemberStates.userId] = userId; it[ownKind] = "NONE"; it[ownSnoozeCount] = 0
            it[revision] = 0; it[MemberStates.membershipEpoch] = membershipEpoch
        }
        Gates.insertIgnore { it[Gates.occurrenceId] = occurrenceId; it[Gates.userId] = userId; it[actionRevision] = 0; it[snoozeCount] = 0; it[remoteSnoozeCount] = 0 }
        val gate = loadGate(occurrenceId, userId, forUpdate = true)
        return loadOwnState(occurrenceId, userId, forUpdate = true) to gate
    }

    /**
     * Conditional atomic count update (PRD 7.1 MemberActionGate, NFR-004): applies only if nobody changed the gate since it
     * was read under lock and the caps still hold; the DB CHECKs (≤3/≤2) are the last line.
     */
    private fun Transaction.writeGate(occurrenceId: UUID, userId: UUID, before: ActionGate, after: ActionGate) {
        val updated = sqlUpdate(
            "UPDATE member_action_gates SET action_revision = ?, snooze_count = ?, remote_snooze_count = ? " +
                "WHERE occurrence_id = ? AND user_id = ? AND action_revision = ? AND snooze_count <= ? AND remote_snooze_count <= ?",
            after.actionRevision, after.snoozeCount, after.remoteSnoozeCount, occurrenceId, userId, before.actionRevision,
            MemberActionGate.MAX_TOTAL_SNOOZES - (after.snoozeCount - before.snoozeCount),
            MemberActionGate.MAX_REMOTE_SNOOZES - (after.remoteSnoozeCount - before.remoteSnoozeCount),
        )
        check(updated == 1) { "gate changed concurrently" }
        for ((actor, at) in after.lastRemoteByActor) {
            if (before.lastRemoteByActor[actor] == at) continue
            sqlUpdate(
                "INSERT INTO remote_snooze_cooldowns(occurrence_id, user_id, actor_id, last_at) VALUES (?, ?, ?, ?) " +
                    "ON CONFLICT (occurrence_id, user_id, actor_id) DO UPDATE SET last_at = EXCLUDED.last_at",
                occurrenceId, userId, UUID.fromString(actor), at,
            )
        }
    }

    private fun Transaction.writeOwn(occurrenceId: UUID, userId: UUID, own: OwnState, now: Instant) {
        MemberStates.update({ (MemberStates.occurrenceId eq occurrenceId) and (MemberStates.userId eq userId) }) {
            it[ownKind] = own.kind.name; it[ownSnoozeUntil] = own.snoozeUntil; it[ownSnoozeCount] = own.ownSnoozeCount; it[revision] = own.revision
            it[actionAt] = own.actionAt; it[lastActionId] = own.lastActionId?.let(UUID::fromString); it[receivedAt] = now
        }
    }

    /** Freshest execution report of the target's devices for this occurrence (≤30s RINGING evidence is checked by shared). */
    private fun Transaction.ringingEvidence(occurrenceId: UUID, userId: UUID): FanOutPlanner.RingingEvidence? =
        sqlQuery(
            "SELECT status, reported_at, ringing_cycle_id FROM device_executions WHERE occurrence_id = ? AND user_id = ? ORDER BY reported_at DESC LIMIT 1",
            occurrenceId, userId,
        ) { rs -> FanOutPlanner.RingingEvidence(rs.instant("reported_at")!!, rs.getString("status") == "RINGING", rs.getString("ringing_cycle_id") ?: "") }.firstOrNull()

    /** POST /occurrences/{id}/actions: own state, gate, effects, receipts and outbox commit together (PRD 7.1/7.2). */
    fun Transaction.act(p: Principal, occurrenceId: UUID, req: OccurrenceActionRequest, requestId: String): ActionResponse {
        requireActionActor(p)
        requireActionScope(p, req.requestedScope)
        if (!app.limiter.tryHit("action:${p.userId}", 60, 1.minutes)) tooMany()
        Uuids.requireCanonical(req.actionId, "actionId")
        val now = clock.now()
        val web = p.kind == SessionKind.WEB
        if (web && (req.clientActionAt - now).absoluteValue > WEB_ACTION_CLOCK_WINDOW) policy("CLIENT_TIME_RANGE")
        val (alarm, o) = resolve(p.userId, occurrenceId, req.clientActionAt)
        // Web SELF (C2): only an occurrence open now by the server clock — never ahead of time (it would silence the phone
        // in advance), never after expiry.
        if (web && now < o.plannedAt) policy("NOT_STARTED")
        if (web && now >= o.expiresAt) policy("OCCURRENCE_CLOSED")
        materialize(alarm, o)
        val membership = alarm.groupId?.let { activeMembership(it, p.userId) }
        val participation = loadParticipation(alarm.id, p.userId)
            ?: if (alarm.scope == AlarmScope.PERSONAL) Participation(alarm.id.toString(), p.userId.toString(), true, 1, null) else null
        val ringHere = ExecutionEvidence.exists(this, occurrenceId, p.userId)
        if (alarm.scope == AlarmScope.GROUP) {
            val current = participation != null && participation.optedIn && participation.membershipEpoch == membership?.epoch
            // A legitimately started occurrence can still be closed by its member even after an opt-out (PRD 6.4).
            if (!current && !ringHere) forbidden("NOT_PARTICIPATING")
        }
        // Lock every gate this action may touch in one global order (user ID) so concurrent actors never deadlock.
        val groupTargets = if (alarm.scope == AlarmScope.GROUP && req.requestedScope == ActionScope.CONSENTED_GROUP) fanOutCandidates(alarm, p.userId) else emptyList()
        val epochs = groupTargets.associate { UUID.fromString(it.first.userId) to it.second.epoch } + (p.userId to membership?.epoch)
        val locked = epochs.keys.sorted().associateWith { lockMember(occurrenceId, it, epochs[it]) }
        val (own, gate) = locked.getValue(p.userId)
        // Tabs of one browser share an actionId per (occurrence, cycle, action), each under its own Idempotency-Key: the
        // occurrence's last accepted action with that ID is answered again, never applied twice (web-ringing-plan 2.4, C2).
        if (web && own.lastActionId == req.actionId && own.kind == (if (req.type == ActionType.DISMISS) OwnKind.DISMISSED else OwnKind.SNOOZED)) {
            return ActionResponse(o.id, alarm.id.toString(), true, OwnStateDto.from(o.id, own), FanOutSummary("NONE", "SELF_SCOPE"))
        }
        val domainReq = OwnActionRequest(req.actionId, req.type, req.requestedScope, req.baseMemberRevision, req.clientActionAt, req.snoozeUntil)
        // The snooze length is one of the steps (PRD 3.1, 개정 10), not necessarily the member's set length.
        return when (val result = ServerMemberReducer.acceptOwn(own, gate, domainReq, o, now)) {
            is ServerMemberReducer.Result.Rejected -> policy(result.code)
            is ServerMemberReducer.Result.Conflict -> conflict(if (result.code == "TERMINAL") "OCCURRENCE_DISMISSED" else "MEMBER_REVISION_CONFLICT",
                result.own.revision, OwnStateDto.from(o.id, result.own))
            is ServerMemberReducer.Result.AlreadyDismissed ->
                ActionResponse(o.id, alarm.id.toString(), true, OwnStateDto.from(o.id, result.own), FanOutSummary("NONE", "ALREADY_DISMISSED"))
            is ServerMemberReducer.Result.Accepted -> {
                writeOwn(occurrenceId, p.userId, result.own, now)
                if (result.gate != gate) writeGate(occurrenceId, p.userId, gate, result.gate)
                val state = OwnStateDto.from(o.id, result.own.copy(remoteSnoozeCount = result.gate.remoteSnoozeCount))
                emitOwn(p, alarm, o, membership, req, state, result.gate, now)
                if (membership?.shareResponse == true) notifyGroup(alarm.groupId!!)
                val fanOut = if (req.requestedScope == ActionScope.CONSENTED_GROUP)
                    fanOut(p, alarm, o, membership, participation, domainReq, now, groupTargets, locked) else FanOutSummary("NONE", "SELF_SCOPE")
                audit(app, requestId, "OCCURRENCE_ACTION", p.userId, "occurrence", o.id, "${req.type}/${req.requestedScope}/${fanOut.status}")
                ActionResponse(o.id, alarm.id.toString(), true, state, fanOut)
            }
        }
    }

    /** Own devices: HIGH STOP/SNOOZE to a device ringing this occurrence, NORMAL MEMBER_STATE_CHANGED to the rest (PRD 7.3). */
    private fun Transaction.emitOwn(p: Principal, alarm: AlarmRecord, o: PlannedOccurrence, m: MembershipRow?, req: OccurrenceActionRequest,
                                    state: OwnStateDto, gate: ActionGate, now: Instant) {
        val occurrence = UUID.fromString(o.id)
        val ttl = minOf(now + MemberActionGate.CONTROL_TTL, o.expiresAt)
        val command = if (req.type == ActionType.DISMISS) StopOccurrence(alarm.id.toString(), o.id, state.revision, state = state)
        else SnoozeOccurrence(alarm.id.toString(), o.id, state.revision, gate.actionRevision, state.snoozeUntil!!, gate.snoozeCount, gate.remoteSnoozeCount, state = state)
        emit(app, p.userId, EventSpec(if (req.type == ActionType.DISMISS) MessageType.STOP_OCCURRENCE else MessageType.SNOOZE_OCCURRENCE,
            occurrence, state.revision, command, groupId = alarm.groupId, membershipEpoch = m?.epoch, occurrenceId = occurrence,
            originActionId = UUID.fromString(req.actionId), source = EffectSource.SELF, expiresAt = ttl,
            push = PushRoute.RINGING_ONLY, excludeDevice = p.deviceId))
        emit(app, p.userId, EventSpec(MessageType.MEMBER_STATE_CHANGED, occurrence, state.revision, MemberStateChanged(alarm.id.toString(), state),
            groupId = alarm.groupId, membershipEpoch = m?.epoch, occurrenceId = occurrence, push = PushRoute.NOT_RINGING, excludeDevice = p.deviceId))
    }

    /**
     * Consent-based GROUP fan-out (PRD 6.4, FR-010/011): targets come only from the server (current opted-in members who allow
     * this action type); every candidate gate is locked in user-ID order before shared [FanOutPlanner] decides, so concurrent
     * actors serialize per target and the counts can never pass remote ≤2 / total ≤3.
     */
    /** Current opted-in members (other than the actor) with their active membership, ordered by user ID. */
    private fun Transaction.fanOutCandidates(alarm: AlarmRecord, actor: UUID): List<Pair<Participation, MembershipRow>> {
        val members = activeMembers(alarm.groupId!!).associateBy { it.userId }
        return Participations.selectAll().where {
            (Participations.alarmId eq alarm.id) and (Participations.optedIn eq true)
        }.map { it.toParticipation() }.filter { it.userId != actor.toString() }.sortedBy { it.userId }
            .mapNotNull { part -> members[UUID.fromString(part.userId)]?.let { part to it } }
    }

    private fun Transaction.fanOut(p: Principal, alarm: AlarmRecord, o: PlannedOccurrence, m: MembershipRow?, actorParticipation: Participation?,
                                   req: OwnActionRequest, now: Instant, targets: List<Pair<Participation, MembershipRow>>,
                                   locked: Map<UUID, Pair<OwnState, ActionGate>>): FanOutSummary {
        val groupId = alarm.groupId ?: return FanOutSummary("NONE", "PERSONAL_ALARM")
        if (m == null || actorParticipation == null) return FanOutSummary("NONE", "ACTOR_NOT_PARTICIPATING")
        val occurrence = UUID.fromString(o.id)
        val candidates = targets.map { (part, member) ->
            val user = UUID.fromString(part.userId)
            val (own, gate) = locked.getValue(user)
            FanOutPlanner.Candidate(part, member.active, member.epoch, own, gate, ringingEvidence(occurrence, user))
        }
        val plan = FanOutPlanner.plan(FanOutPlanner.Actor(p.userId.toString(), actorParticipation.copy(membershipEpoch = m.epoch), m.active, m.shareResponse),
            alarm.scope, o, req, now, candidates)
        if (plan.noFanOut != null) return FanOutSummary("NONE", plan.noFanOut)
        var targeted = 0
        for (effect in plan.effects) {
            val target = UUID.fromString(effect.targetUserId)
            val effectId = UUID.fromString(effect.effectId)
            val inserted = Effects.insertIgnore {
                it[id] = effectId; it[originActionId] = UUID.fromString(req.actionId); it[actorId] = p.userId
                it[visibleActorId] = effect.visibleActorId?.let(UUID::fromString); it[targetUserId] = target; it[occurrenceId] = occurrence
                it[alarmId] = alarm.id; it[type] = effect.type.name; it[targetConsentEpoch] = effect.targetConsentEpoch
                it[targetActionRevision] = plan.gates[effect.targetUserId]?.actionRevision; it[membershipEpoch] = effect.membershipEpoch
                it[snoozeUntil] = effect.snoozeUntil; it[snoozeCount] = effect.snoozeCount; it[remoteSnoozeCount] = effect.remoteSnoozeCount
                it[ringingCycleId] = effect.ringingCycleId; it[expiresAt] = effect.expiresAt; it[effectRevision] = 1; it[status] = "PENDING"
                it[createdAt] = now; it[updatedAt] = now
            }.insertedCount
            if (inserted == 0) continue // the same origin action never re-expands its target set (PRD 6.4 멱등 재전송)
            val before = candidates.first { it.participation.userId == effect.targetUserId }.gate
            plan.gates[effect.targetUserId]?.let { writeGate(occurrence, target, before, it) }
            targeted++
            val dto = EffectDto(effect.effectId, req.actionId, o.id, effect.type, effect.targetConsentEpoch, effect.expiresAt, effect.snoozeUntil,
                effect.snoozeCount, effect.remoteSnoozeCount, effect.ringingCycleId, effect.visibleActorId)
            val targetOwn = candidates.first { it.participation.userId == effect.targetUserId }.own
            val gate = plan.gates[effect.targetUserId]
            val payload = if (effect.type == ActionType.DISMISS) StopOccurrence(alarm.id.toString(), o.id, targetOwn.revision, effect = dto)
            else SnoozeOccurrence(alarm.id.toString(), o.id, targetOwn.revision, gate!!.actionRevision, effect.snoozeUntil!!, gate.snoozeCount,
                gate.remoteSnoozeCount, effect.ringingCycleId, effect = dto)
            emit(app, target, EventSpec(if (effect.type == ActionType.DISMISS) MessageType.STOP_OCCURRENCE else MessageType.SNOOZE_OCCURRENCE,
                occurrence, targetOwn.revision, payload, groupId = groupId, membershipEpoch = effect.membershipEpoch, occurrenceId = occurrence,
                effectId = effectId, originActionId = UUID.fromString(req.actionId), source = EffectSource.GROUP_REMOTE,
                targetConsentEpoch = effect.targetConsentEpoch, expiresAt = effect.expiresAt, push = PushRoute.ALARM_DEVICES))
        }
        // The actor sees aggregate accepted/skipped counts only (PRD 6.4 공개 OFF).
        return FanOutSummary("ACCEPTED", null, targeted, plan.skipped.size)
    }

    // ------------------------------------------------------------------ ACK / execution reports (PRD 7.3)

    fun Transaction.acks(p: Principal, batch: AckBatch): AckBatchResult {
        requireNativeAlarmActor(p)
        if (batch.acks.size > 100 || batch.executions.size > 100 || batch.alarms.size > 100) badRequest("BATCH_TOO_LARGE")
        val now = clock.now()
        var ignored = 0
        var acked = 0
        var definitionAcked = false
        for (ack in batch.acks) {
            val eventId = runCatching { UUID.fromString(Uuids.requireCanonical(ack.eventId)) }.getOrNull()
            val event = eventId?.let { id -> SyncEvents.selectAll().where { (SyncEvents.eventId eq id) and (SyncEvents.userId eq p.userId) }.singleOrNull() }
            if (event == null) { ignored++; continue }
            val existing = DeliveryAcks.selectAll().where { (DeliveryAcks.eventId eq eventId) and (DeliveryAcks.deviceId eq p.deviceId) }.singleOrNull()
            if (existing == null) {
                DeliveryAcks.insertIgnore {
                    it[DeliveryAcks.eventId] = eventId; it[deviceId] = p.deviceId; it[status] = ack.status.name
                    it[appliedRevision] = ack.appliedRevision; it[reason] = ack.reason?.take(64); it[receivedAt] = now
                }
            } else if (existing[DeliveryAcks.status] != AckStatus.APPLIED.name) {
                DeliveryAcks.update({ (DeliveryAcks.eventId eq eventId) and (DeliveryAcks.deviceId eq p.deviceId) }) {
                    it[status] = ack.status.name; it[appliedRevision] = ack.appliedRevision; it[reason] = ack.reason?.take(64); it[receivedAt] = now
                }
            }
            // A definition ACK is apply evidence of this device session (G1); devices screens are told to refetch (G10).
            if (event[SyncEvents.type] in setOf("ALARM_UPSERT", "ALARM_DELETE")) {
                val alarm = loadAlarm(event[SyncEvents.aggregateId])
                if (alarm != null) {
                    val revision = event[SyncEvents.aggregateRevision]
                    val applied = if (ack.status == AckStatus.APPLIED) minOf(ack.appliedRevision ?: revision, alarm.revision).takeIf { it > 0 } else null
                    recordAlarmAck(p.deviceId, p.sessionEpoch, alarm.id, ack.status.name, revision, applied, now)
                    definitionAcked = true
                }
            }
            val effectId = event[SyncEvents.effectId]
            if (effectId != null && ack.status != AckStatus.RECEIVED) {
                // Per-device application record; ACK is never a new USER action and never re-fans out (PRD 6.4 반향·확인).
                EffectApplications.insertIgnore {
                    it[EffectApplications.effectId] = effectId; it[deviceId] = p.deviceId; it[consentEpoch] = event[SyncEvents.targetConsentEpoch] ?: 0
                    it[result] = ack.status.name; it[appliedAt] = now
                }
                if (ack.status == AckStatus.APPLIED) {
                    val changed = Effects.update({ (Effects.id eq effectId) and (Effects.status eq "PENDING") }) { it[status] = "APPLIED"; it[updatedAt] = now }
                    if (changed > 0) event[SyncEvents.groupId]?.let { g -> if (activeMembership(g, p.userId)?.shareResponse == true) notifyGroup(g) }
                }
            }
            acked++
        }
        var executions = 0
        val reach = mutableListOf<OccurrenceReach>()
        for (report in batch.executions) {
            val recorded = recordExecution(p, report, now)
            if (recorded == null) { ignored++; continue }
            executions++
            if (report.status == ExecutionStatus.RINGING) groupReach(p, recorded.first, recorded.second, now)?.let { reach += it }
        }
        // Apply reports (after a snapshot there is no event to ACK): readable alarms and revisions that exist only.
        var reported = 0
        for (report in batch.alarms) {
            val alarm = runCatching { UUID.fromString(Uuids.requireCanonical(report.alarmId)) }.getOrNull()?.let { loadAlarm(it) }
            if (alarm == null || !accessible(alarm, p.userId) || report.appliedRevision !in 1..alarm.revision) { ignored++; continue }
            recordAlarmAck(p.deviceId, p.sessionEpoch, alarm.id, AckStatus.APPLIED.name, report.appliedRevision, report.appliedRevision, now)
            reported++
        }
        if (definitionAcked || reported > 0) notifyUserDevices(p.userId)
        return AckBatchResult(acked, executions, ignored, reported, reach.ifEmpty { null })
    }

    /**
     * 개정 10 보류 정확도: whether a group dismiss / snooze of [p] on this occurrence would reach anyone else now, for the ringing
     * screen to hold a group action only when it may ([FanOutPlanner.reaches]: the actor's own standing first, so someone who may
     * not send it learns nothing; then the other members' participation, consent and state, never who or how many). Null for a
     * personal alarm, a member who does not take part in this membership, an occurrence that is not open (a ring is only between
     * its planned time, less the clock skew, and its expiry — no asking about other members ahead of time or afterwards), and past
     * [REACH_PER_MINUTE] answers of the user (a client without one holds as before).
     */
    private fun Transaction.groupReach(p: Principal, alarm: AlarmRecord, o: PlannedOccurrence, now: Instant): OccurrenceReach? {
        val groupId = alarm.groupId ?: return null
        if (now < o.plannedAt - MemberActionGate.CLOCK_SKEW || now >= o.expiresAt) return null
        val membership = activeMembership(groupId, p.userId) ?: return null
        val participation = loadParticipation(alarm.id, p.userId)?.takeIf { it.optedIn && it.membershipEpoch == membership.epoch } ?: return null
        if (!app.limiter.tryHit("reach:${p.userId}", REACH_PER_MINUTE, 1.minutes)) return null
        val occurrence = UUID.fromString(o.id)
        val actor = FanOutPlanner.Actor(p.userId.toString(), participation, membership.active, membership.shareResponse)
        val candidates = fanOutCandidates(alarm, p.userId).map { (part, member) ->
            FanOutPlanner.Candidate(part, member.active, member.epoch, loadOwnState(occurrence, UUID.fromString(part.userId)), ActionGate(), null)
        }
        return OccurrenceReach(o.id, FanOutPlanner.reaches(actor, alarm.scope, ActionType.DISMISS, candidates),
            FanOutPlanner.reaches(actor, alarm.scope, ActionType.SNOOZE, candidates))
    }

    /**
     * Execution report: identity verified by shared planning, reportedAt = server time, older executionSeq discarded. Nothing rings
     * before the planned time (less the clock skew): such a report is ignored. The alarm and occurrence it is about, null when it
     * was ignored.
     */
    private fun Transaction.recordExecution(p: Principal, report: ExecutionReport, now: Instant): Pair<AlarmRecord, PlannedOccurrence>? {
        val alarmId = runCatching { UUID.fromString(Uuids.requireCanonical(report.alarmId)) }.getOrNull() ?: return null
        val alarm = loadAlarm(alarmId) ?: return null
        if (!accessible(alarm, p.userId)) return null
        val o = OccurrencePlanner.verify(alarm.timeline, report.scheduleVersion, report.plannedAt) ?: return null
        if (o.id != report.occurrenceId || now < o.plannedAt - MemberActionGate.CLOCK_SKEW || now >= o.expiresAt + 1.days) return null
        materialize(alarm, o)
        val occurrence = UUID.fromString(o.id)
        sqlUpdate(
            """INSERT INTO device_executions(device_id, occurrence_id, user_id, status, started_at, stopped_at, reason, applied_revision,
                                             execution_seq, ringing_cycle_id, reported_at)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
               ON CONFLICT (device_id, occurrence_id) DO UPDATE SET status = EXCLUDED.status, started_at = EXCLUDED.started_at,
                   stopped_at = EXCLUDED.stopped_at, reason = EXCLUDED.reason, applied_revision = EXCLUDED.applied_revision,
                   execution_seq = EXCLUDED.execution_seq, ringing_cycle_id = EXCLUDED.ringing_cycle_id, reported_at = EXCLUDED.reported_at
               WHERE device_executions.execution_seq < EXCLUDED.execution_seq""",
            p.deviceId, occurrence, p.userId, report.status.name, report.startedAt, report.stoppedAt, report.reason?.take(64), report.appliedRevision,
            report.executionSeq, report.ringingCycleId?.take(64), now,
        )
        return alarm to o
    }
}

private object ExecutionEvidence {
    fun exists(tx: Transaction, occurrenceId: UUID, userId: UUID): Boolean = with(tx) {
        sqlQuery("SELECT 1 FROM device_executions WHERE occurrence_id = ? AND user_id = ? LIMIT 1", occurrenceId, userId) { true }.isNotEmpty()
    }
}
