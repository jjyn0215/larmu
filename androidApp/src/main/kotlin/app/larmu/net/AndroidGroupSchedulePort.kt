package app.larmu.net

import app.larmu.client.ApiResult
import app.larmu.client.newIdempotencyKey
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.DraftContent
import app.larmu.shared.protocol.AlarmCreate
import app.larmu.shared.protocol.AlarmUpdate
import app.larmu.shared.protocol.ScheduleRuleDto
import app.larmu.ui.platform.GroupSchedulePort
import app.larmu.ui.platform.ScheduleDraft
import app.larmu.ui.platform.ScheduleSave

/**
 * A group alarm's schedule on Android (I1): online the server takes it — `POST /alarms` for a new one in the group,
 * `PATCH /alarms/{id}` on the confirmed revision — and its revision is the confirmed one. A group alarm's local copy, its
 * pending draft offline and the 409 comparison live in the account's ledger namespace, which comes with I3's sync: until
 * then no draft is kept here (an offline save fails and the confirmed schedule stays as it is) and a 409 fails the same way.
 */
class AndroidGroupSchedulePort(private val network: AndroidNetwork.Graph) : GroupSchedulePort {
    override suspend fun draft(alarmId: String): ScheduleDraft? = null

    override suspend fun save(alarmId: String?, groupId: String, content: DraftContent, baseRevision: Long): ScheduleSave {
        if (network.store.session.value == null) return ScheduleSave.SignedOut
        val r = content.rule
        val rule = ScheduleRuleDto(r.localTime, r.weekdays.bits, r.zoneId, r.startDate, r.endDate, r.enabled)
        val answer = if (alarmId == null) network.api.createAlarm(AlarmCreate(AlarmScope.GROUP, groupId, content.title, rule), newIdempotencyKey())
            else network.api.updateAlarm(alarmId, AlarmUpdate(content.title, rule, baseRevision), newIdempotencyKey())
        return when (answer) {
            is ApiResult.Ok -> ScheduleSave.Saved(answer.value.definition.alarmId, answer.value.definition.revision)
            // Not an Owner or Admin any more: ROLE_REQUIRED (403), no longer in the group (404 — the server hides the group or alarm
            // from a non-member, for a new alarm and a change alike), or the group archived (422 GROUP_ARCHIVED). A deleted alarm
            // (410) or anything else: not saved.
            is ApiResult.Failure -> when {
                answer.revokedSession -> ScheduleSave.SignedOut // S1-d5: ended elsewhere
                answer.status == 403 || answer.status == 404 || answer.code == "GROUP_ARCHIVED" -> ScheduleSave.Forbidden
                else -> ScheduleSave.Failed
            }
        }
    }

    override suspend fun dropDraft(alarmId: String): Boolean = false
}
