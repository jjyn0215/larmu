package app.larmu.shared.domain

import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** The editable part of an alarm definition: what `PATCH /alarms/{id}` and `POST /alarms` send. */
data class DraftContent(val title: String, val rule: ScheduleRule) {
    companion object {
        fun of(d: AlarmDefinition) = DraftContent(d.title, d.schedule.rule)
    }
}

/**
 * 409 three-way comparison (design/final 충돌: base / 내 초안 / 최신). Per field: changed on one side only → that side;
 * changed on both sides to different values → a conflict whose default is the latest value until the user picks. If the
 * default combination is not a valid rule, nothing is merged automatically ([Merge.merged] is null, [Merge.needsChoice]).
 * Weekdays and end date form one field ([Field.REPEAT]) because a one-time rule has no end date.
 */
object DefinitionMerge {
    enum class Field { TITLE, TIME, REPEAT, ZONE, START_DATE, ENABLED }
    enum class Side { BASE, MINE, LATEST }

    data class Repeat(val weekdays: WeekdaySet, val endDate: LocalDate?)

    data class FieldMerge(val field: Field, val base: Any?, val mine: Any?, val latest: Any?) {
        val mineChanged: Boolean get() = mine != base
        val latestChanged: Boolean get() = latest != base
        val conflict: Boolean get() = mineChanged && latestChanged && mine != latest
        /** The side used when nobody chose: one-sided changes win, a conflict keeps the latest. */
        val defaultSide: Side get() = when {
            conflict -> Side.LATEST
            mineChanged -> Side.MINE
            latestChanged -> Side.LATEST
            else -> Side.BASE
        }
        fun value(side: Side): Any? = when (side) { Side.BASE -> base; Side.MINE -> mine; Side.LATEST -> latest }
    }

    data class Merge(val fields: List<FieldMerge>) {
        val conflicts: List<Field> get() = fields.filter { it.conflict }.map { it.field }
        val mineOnly: List<Field> get() = fields.filter { it.mineChanged && !it.latestChanged }.map { it.field }
        val latestOnly: List<Field> get() = fields.filter { it.latestChanged && !it.mineChanged }.map { it.field }
        /** Whether the default sides form a valid rule. */
        val defaultValid: Boolean get() = resolve() != null
        /**
         * What the user must decide (no automatic merge beyond this): the conflicts; when the default combination is not a valid
         * rule, every field on which mine and latest differ, one-sided changes included.
         */
        val needsChoice: List<Field> get() = if (defaultValid) conflicts else fields.filter { it.mine != it.latest }.map { it.field }

        /**
         * The content for [choices] (others take their default side), or null if the combination is not a valid rule
         * (e.g. a start date after the other side's end date): the user must choose differently.
         */
        fun resolve(choices: Map<Field, Side> = emptyMap()): DraftContent? {
            fun pick(f: Field): Any? = fields.first { it.field == f }.let { it.value(choices[f] ?: it.defaultSide) }
            val repeat = pick(Field.REPEAT) as Repeat
            return runCatching {
                DraftContent(pick(Field.TITLE) as String, ScheduleRule(pick(Field.TIME) as LocalTime, repeat.weekdays, pick(Field.ZONE) as String,
                    pick(Field.START_DATE) as LocalDate, repeat.endDate, pick(Field.ENABLED) as Boolean))
            }.getOrNull()
        }

        /** The default result, or null when the default combination is not a valid rule and the user must choose ([needsChoice]). */
        val merged: DraftContent? get() = resolve()
    }

    private fun fields(c: DraftContent): Map<Field, Any?> = mapOf(
        Field.TITLE to c.title, Field.TIME to c.rule.localTime, Field.REPEAT to Repeat(c.rule.weekdays, c.rule.endDate),
        Field.ZONE to c.rule.zoneId, Field.START_DATE to c.rule.startDate, Field.ENABLED to c.rule.enabled,
    )

    fun threeWay(base: DraftContent, mine: DraftContent, latest: DraftContent): Merge {
        val b = fields(base); val m = fields(mine); val l = fields(latest)
        return Merge(Field.entries.map { f -> FieldMerge(f, b[f], m[f], l[f]) })
    }
}

/**
 * A pending definition draft (design/final 대기 초안). [baseRevision]/[base] are a deep copy of the confirmed definition the
 * edit started from and never move to the latest on re-edit or resend; a new group draft has revision 0 and no base and is
 * never armed. [idempotencyKey] is reused for every resend of the same content (POST receipts make a lost 201 safe).
 * A new draft's [alarmId] is a local placeholder until the server answers the create with the real ID.
 */
data class DefinitionDraft(
    val alarmId: String,
    val scope: AlarmScope,
    val groupId: String?,
    val baseRevision: Long,
    val base: DraftContent?,
    val draft: DraftContent,
    val status: DraftPolicy.Status,
    val rejectCode: String?,
    val idempotencyKey: String,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    init {
        require((scope == AlarmScope.GROUP) == (groupId != null)) { "a group draft names its group, a personal one does not" }
        require(baseRevision >= 0) { "baseRevision must not be negative" }
        require((baseRevision == 0L) == (base == null)) { "a draft has a base exactly when it edits a confirmed definition" }
        require((status == DraftPolicy.Status.REJECTED) == (rejectCode != null)) { "a rejected draft keeps its reason" }
    }
    val isNew: Boolean get() = baseRevision == 0L
}

/** Draft transitions shared by the app (storage) and the fixtures; the web keeps no persistent drafts (design/final). */
object DraftPolicy {
    enum class Status { PENDING, REJECTED }
    enum class Request { CREATE, UPDATE }

    sealed interface Outcome {
        /** Accepted: the draft is dropped, the server definition becomes the confirmed one. */
        data object Confirmed : Outcome
        /** 409 REVISION_CONFLICT: keep draft and base, compare base / mine / latest ([DefinitionMerge]). */
        data object Conflict : Outcome
        /** Terminal answer: keep the draft and its base, show "보내지 못했어요 · 확정 일정 그대로". */
        data class Rejected(val code: String) : Outcome
        /** Transport/server trouble or re-authentication: send the same draft again later. */
        data object Retry : Outcome
    }

    /** Editing [confirmed] (its scope/group win), or a new draft of [scope]/[groupId] when there is none. */
    fun start(alarmId: String, confirmed: AlarmDefinition?, draft: DraftContent, idempotencyKey: String, now: Instant,
              scope: AlarmScope = confirmed?.scope ?: AlarmScope.GROUP, groupId: String? = confirmed?.groupId) = DefinitionDraft(
        alarmId, confirmed?.scope ?: scope, if (confirmed != null) confirmed.groupId else groupId, confirmed?.revision ?: 0,
        confirmed?.let(DraftContent::of), draft, Status.PENDING, null, idempotencyKey, now, now,
    )

    /** Editing again keeps the original base; new content needs a new key. */
    fun reedit(d: DefinitionDraft, draft: DraftContent, idempotencyKey: String, now: Instant) =
        d.copy(draft = draft, status = Status.PENDING, rejectCode = null, idempotencyKey = idempotencyKey, updatedAt = now)

    /** What a resend sends: create for a new draft, otherwise an update on the unchanged original base. */
    fun request(d: DefinitionDraft): Request = if (d.isNew) Request.CREATE else Request.UPDATE

    /** A rejected draft may be sent again unchanged (same base and key) once the reason is gone, e.g. the role came back. */
    fun retry(d: DefinitionDraft, now: Instant) = d.copy(status = Status.PENDING, rejectCode = null, updatedAt = now)

    /** After a 3-way choice the user saves on the latest revision (checked again by the server). */
    fun resolved(d: DefinitionDraft, latest: AlarmDefinition, merged: DraftContent, idempotencyKey: String, now: Instant) =
        d.copy(baseRevision = latest.revision, base = DraftContent.of(latest), draft = merged, status = Status.PENDING, rejectCode = null,
            idempotencyKey = idempotencyKey, updatedAt = now)

    /** Maps a write answer (HTTP status and error code; null status = no answer) to the draft outcome (PRD 6.4 큐·삭제). */
    fun outcome(status: Int?, code: String?): Outcome = when {
        status == null || status == 401 || status == 408 || status == 429 || status >= 500 -> Outcome.Retry
        status in 200..299 -> Outcome.Confirmed
        status == 409 && code == "REVISION_CONFLICT" -> Outcome.Conflict
        status == 409 && code == "IDEMPOTENCY_IN_PROGRESS" -> Outcome.Retry
        status == 404 -> Outcome.Rejected("NOT_FOUND")
        else -> Outcome.Rejected(code ?: "HTTP_$status")
    }

    fun apply(d: DefinitionDraft, outcome: Outcome, now: Instant): DefinitionDraft? = when (outcome) {
        Outcome.Confirmed -> null
        Outcome.Conflict, Outcome.Retry -> d
        is Outcome.Rejected -> d.copy(status = Status.REJECTED, rejectCode = outcome.code, updatedAt = now)
    }
}
