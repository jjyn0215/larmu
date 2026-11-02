package app.larmu.shared.protocol

import kotlinx.serialization.Serializable

/**
 * I3-5: the payload of an ALARM_WRITE outbox row — this device's own record of a write to an account alarm, not an API body as
 * a whole. [op] picks the route (`POST /alarms`, `PATCH /alarms/{id}`, `DELETE /alarms/{id}?baseRevision=`, `PUT /alarms/{id}/
 * participation`); [baseRevision] is the server revision the change was made on, [base] the content it started from (the 409
 * comparison's base, design/final 충돌 — never moved to the latest), [content] what it changes the alarm to. [baseScheduleVersion]
 * and [baseEnabled] are this device's own (never sent): the schedule version [base] is here, and a binding's switch before the
 * change — what a change refused for good goes back to.
 */
@Serializable
data class AlarmWrite(
    val op: Op,
    val alarmId: String,
    @Serializable(DecimalLongSerializer::class) val baseRevision: Long,
    val content: Content? = null,
    val base: Content? = null,
    /** CREATE of a group alarm: its group. */
    val groupId: String? = null,
    val participation: ParticipationUpdate? = null,
    /** BINDING: the device whose binding it sets (this one) and to what (`PUT /devices/{id}/alarm-bindings/{alarmId}`). */
    val deviceId: String? = null,
    val enabled: Boolean? = null,
    @Serializable(DecimalLongSerializer::class) val baseScheduleVersion: Long? = null,
    val baseEnabled: Boolean? = null,
    /** PARTICIPATION: this write is joining, not my settings changed while joined: only a join goes again after a 409 (this device's own, never sent). */
    val join: Boolean = false,
) {
    enum class Op { CREATE, UPDATE, DELETE, PARTICIPATION, BINDING }

    @Serializable
    data class Content(val title: String, val schedule: ScheduleRuleDto)

    init {
        require(op == Op.DELETE || op == Op.PARTICIPATION || op == Op.BINDING || content != null) { "$op carries its content" }
        require(op != Op.BINDING || (deviceId != null && enabled != null)) { "a binding write names its device and value" }
        require(op != Op.PARTICIPATION || participation != null) { "a participation write carries it" }
        require(op != Op.CREATE || (baseRevision == 0L && groupId != null)) { "a create is a new group alarm on revision 0" }
    }
}
