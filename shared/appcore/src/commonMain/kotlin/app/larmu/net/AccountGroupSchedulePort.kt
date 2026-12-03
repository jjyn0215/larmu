package app.larmu.net

import app.larmu.client.ApiResult
import app.larmu.client.newIdempotencyKey
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.DraftContent
import app.larmu.shared.domain.DraftPolicy
import app.larmu.shared.domain.Outcome
import app.larmu.shared.protocol.AlarmCreate
import app.larmu.shared.protocol.AlarmDto
import app.larmu.shared.protocol.AlarmUpdate
import app.larmu.shared.protocol.ScheduleRuleDto
import app.larmu.sync.AccountChange
import app.larmu.sync.ServerAlarm
import app.larmu.ui.platform.GroupDelete
import app.larmu.ui.platform.GroupSchedulePort
import app.larmu.ui.platform.ScheduleDraft
import app.larmu.ui.platform.ScheduleSave
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.datetime.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * A group alarm's schedule on this device (Android, the desktop; I1, I3-5): online the server takes it — `POST /alarms` for a new one in the group,
 * `PATCH /alarms/{id}` on the revision the edit started from — and its revision is the confirmed one. With no connection the
 * change is kept as a draft in the account's ledger (FR-015: 그룹 정의는 초안으로만 — never applied here, the confirmed schedule
 * keeps ringing) and sent once there is one; a re-edit keeps the draft's base (DraftPolicy). A 409 keeps the change to compare
 * with the latest (design/final 충돌, [app.larmu.ui.platform.ConflictPort]); refused for the role, it is not saved (and a draft
 * refused so is sent again when the role comes back, ROLE_CHANGED). A kept comparison is a kept draft too: 다시 편집 opens the
 * editor on it and its save goes on its original base (DraftPolicy.reedit) — a 409 again compares again.
 */
class AccountGroupSchedulePort(private val network: AppGraph) : GroupSchedulePort {
    override suspend fun draft(alarmId: String): ScheduleDraft? = withContext(Dispatchers.IO) {
        val s = network.store.session.value ?: return@withContext null
        network.ledger.draft(s.userId, alarmId)?.takeIf { it.scope == AlarmScope.GROUP }
            ?.let { ScheduleDraft(it.draft, it.baseRevision, rejected = it.status == DraftPolicy.Status.REJECTED && it.rejectCode != REVISION_CONFLICT) }
    }

    override suspend fun save(alarmId: String?, groupId: String, content: DraftContent, baseRevision: Long, base: DraftContent?): ScheduleSave = withContext(Dispatchers.IO) {
        val s = network.store.session.value ?: return@withContext ScheduleSave.SignedOut
        val r = content.rule
        val rule = ScheduleRuleDto(r.localTime, r.weekdays.bits, r.zoneId, r.startDate, r.endDate, r.enabled)
        val key = newIdempotencyKey()
        val answer = if (alarmId == null) network.api.createAlarm(AlarmCreate(AlarmScope.GROUP, groupId, content.title, rule), key)
            else network.api.updateAlarm(alarmId, AlarmUpdate(content.title, rule, baseRevision), key)
        when (answer) {
            is ApiResult.Ok -> {
                alarmId?.let { network.ledger.dropDraft(s.userId, it) } // a draft kept for it is what was just saved
                taken(s, key, answer.value)
                ScheduleSave.Saved(answer.value.definition.alarmId, answer.value.definition.revision)
            }
            // Not an Owner or Admin any more: ROLE_REQUIRED (403), no longer in the group (404 — the server hides the group or alarm
            // from a non-member, for a new alarm and a change alike), or the group archived (422 GROUP_ARCHIVED). A deleted alarm
            // (410) or anything else: not saved.
            is ApiResult.Failure -> when {
                answer.revokedSession -> ScheduleSave.SignedOut // S1-d5: ended elsewhere
                answer.status == null -> keepDraft(s.userId, alarmId, groupId, content, key, baseRevision, base)
                answer.status == 409 && answer.code == REVISION_CONFLICT && alarmId != null -> {
                    val now = Clock.System.now()
                    val started = network.ledger.draft(s.userId, alarmId)?.takeIf { it.scope == AlarmScope.GROUP }
                        ?: started(s.userId, alarmId, content, key, now, baseRevision, base) ?: return@withContext ScheduleSave.Failed
                    val conflict = started.copy(draft = content, status = DraftPolicy.Status.REJECTED, rejectCode = REVISION_CONFLICT, updatedAt = now)
                    network.ledger.keepConflict(s.userId, conflict, answer.error?.latestAlarm?.definition?.takeIf { it.alarmId == alarmId }?.toDomain())
                    network.shown()
                    ScheduleSave.Conflict(alarmId)
                }
                answer.status == 403 || answer.status == 404 || answer.code == "GROUP_ARCHIVED" -> ScheduleSave.Forbidden
                else -> ScheduleSave.Failed
            }
        }
    }

    /**
     * The server's answer is the alarm as it is now: taken here at once, reported and shown — the server does not push a change
     * back to the device that made it (excludeDevice), so without this a new group alarm reached 오늘 only with the next sync (the
     * app opened again) and this device stayed UNKNOWN for it. The sync's own copy of it later is the same revision (DUPLICATE):
     * no second card; a newer one taken meanwhile stays (newer only) and is not reported for this answer. Not taken (CE locked, the
     * account changed meanwhile, an answer not read as an alarm): it was saved all the same, and the next sync brings it.
     */
    private fun taken(s: SessionStore.Session, key: String, alarm: AlarmDto) {
        val outcome = runCatching {
            val change = AccountChange.AlarmUpserted(ServerAlarm(alarm.definition.toDomain(), participation = alarm.participation?.toDomain(), membershipEpoch = alarm.membershipEpoch))
            network.engine.call { it.applyAccountChange(s.userId, "saved:$key", change) }
        }.getOrNull()
        reported(s, key, alarm.definition.alarmId, alarm.definition.revision, deleted = false, outcome)
        network.shown()
    }

    /**
     * s1-verification 3.1 자기가 저장한 변경: [revision] of [alarmId], the answer to the write [key] of the session [s], said to the
     * server at once — only when it was taken here (applied, or held already); never for an answer not taken (null, stale,
     * refused) nor for another session's.
     */
    private fun reported(s: SessionStore.Session, key: String, alarmId: String, revision: Long, deleted: Boolean, outcome: Outcome?) {
        if (outcome in TAKEN && network.ledger.queueSaved(s.userId, s.epoch, alarmId, revision, deleted, key)) network.send()
    }

    /**
     * No connection: the change is kept (a re-edit on the kept draft's base — a kept comparison's too) and goes once there is
     * one.
     */
    private fun keepDraft(userId: String, alarmId: String?, groupId: String, content: DraftContent, key: String, baseRevision: Long, base: DraftContent?): ScheduleSave {
        val now = Clock.System.now()
        val kept = alarmId?.let { network.ledger.draft(userId, it) }?.takeIf { it.scope == AlarmScope.GROUP }
        val draft = kept?.let { DraftPolicy.reedit(it, content, key, now) } ?: if (alarmId == null) {
            DraftPolicy.start(newAlarmId(), null, content, key, now, scope = AlarmScope.GROUP, groupId = groupId)
        } else {
            started(userId, alarmId, content, key, now, baseRevision, base) ?: return ScheduleSave.Failed
        }
        if (!network.ledger.queueGroupDraft(userId, draft)) return ScheduleSave.Failed
        return ScheduleSave.Drafted(draft.alarmId, isNew = alarmId == null)
    }

    /**
     * A new draft of the confirmed [alarmId] on what the edit was sent on ([baseRevision], its content [base]) — not on what this
     * device has confirmed since (the sync may have taken the newer one already).
     */
    private fun started(userId: String, alarmId: String, content: DraftContent, key: String, now: kotlinx.datetime.Instant, baseRevision: Long, base: DraftContent?) =
        network.ledger.confirmed(userId, alarmId)?.let { confirmed ->
            DraftPolicy.start(alarmId, confirmed, content, key, now).let { if (base != null && baseRevision > 0) it.copy(baseRevision = baseRevision, base = base) else it }
        }

    override suspend fun dropDraft(alarmId: String): Boolean = withContext(Dispatchers.IO) {
        val s = network.store.session.value ?: return@withContext false
        network.ledger.dropDraft(s.userId, alarmId)
    }

    /**
     * `DELETE /alarms/{id}` on the revision confirmed here; a 409 (changed elsewhere meanwhile) is sent again once on the latest
     * the answer carries — a deletion wins, as the outbox does for a personal alarm. The answer's tombstone is applied here at once
     * (the server does not push it back to the device that asked) and reported, and a draft kept for it goes. No connection:
     * nothing is kept.
     */
    override suspend fun delete(alarmId: String): GroupDelete = withContext(Dispatchers.IO) {
        val s = network.store.session.value ?: return@withContext GroupDelete.SignedOut
        val confirmed = network.ledger.confirmed(s.userId, alarmId)?.takeIf { it.scope == AlarmScope.GROUP && !it.isDeleted } ?: return@withContext GroupDelete.Failed
        var base = confirmed.revision
        repeat(2) { attempt ->
            val key = newIdempotencyKey()
            when (val answer = network.api.deleteAlarm(alarmId, base, key)) {
                is ApiResult.Ok -> {
                    val d = answer.value.definition
                    val at = d.deletedAt ?: Clock.System.now()
                    val outcome = network.engine.call { it.applyAccountChange(s.userId, "deleted:$key", AccountChange.AlarmDeleted(alarmId, d.revision, at)) }
                    network.ledger.dropDraft(s.userId, alarmId)
                    reported(s, key, alarmId, d.revision, deleted = true, outcome) // the tombstone's revision, as an ALARM_DELETE's ACK says it
                    network.shown()
                    return@withContext GroupDelete.Deleted
                }
                is ApiResult.Failure -> when {
                    answer.revokedSession -> return@withContext GroupDelete.SignedOut
                    answer.status == null -> return@withContext GroupDelete.NeedsConnection
                    // Gone already (deleted elsewhere): a draft kept for it goes now; the tombstone comes with the sync.
                    answer.status == 410 -> { network.ledger.dropDraft(s.userId, alarmId); network.sync(); return@withContext GroupDelete.Deleted }
                    answer.status == 409 && attempt == 0 -> {
                        base = answer.error?.latestAlarm?.definition?.takeIf { it.alarmId == alarmId }?.revision ?: return@withContext GroupDelete.Failed
                    }
                    answer.status == 403 || answer.status == 404 || answer.code == "GROUP_ARCHIVED" -> return@withContext GroupDelete.Forbidden
                    else -> return@withContext GroupDelete.Failed
                }
            }
        }
        GroupDelete.Failed
    }

    private companion object {
        const val REVISION_CONFLICT = "REVISION_CONFLICT"
        val TAKEN = setOf(Outcome.APPLIED, Outcome.DUPLICATE)
    }
}

/** A new alarm's ID: a random UUID in its canonical lowercase form (java.util.UUID's, in common code). */
@OptIn(ExperimentalUuidApi::class)
internal fun newAlarmId(): String = Uuid.random().toString()
