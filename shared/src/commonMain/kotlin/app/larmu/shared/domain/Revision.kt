package app.larmu.shared.domain

import kotlinx.datetime.Instant

/** Outcome of feeding one message/event into a reducer (PRD 6.4 순서·중복). */
enum class Outcome { APPLIED, DUPLICATE, STALE, REJECTED }

/**
 * alarmRevision, participationRevision and memberStateRevision are compared separately, never merged
 * (PRD 6.4). Lower revision is discarded, the same revision is an idempotent no-op.
 */
object RevisionGuard {
    fun decide(current: Long?, incoming: Long): Outcome = when {
        current == null || incoming > current -> Outcome.APPLIED
        incoming == current -> Outcome.DUPLICATE
        else -> Outcome.STALE
    }
}

/** Bounded, ordered eventId memory for idempotent replays (oldest dropped first). */
data class SeenEvents(val ids: List<String> = emptyList()) {
    operator fun contains(id: String) = id in ids
    operator fun plus(id: String) = if (id in ids) this else SeenEvents((ids + id).takeLast(CAPACITY))
    companion object { const val CAPACITY = 64 }
}

/**
 * Session/membership/consent epochs (PRD 6.4 세션, 3.1 철회, 7.3 봉투). An epoch is an isolation
 * boundary: only an exact match is accepted; older belongs to a revoked/left period, newer means the local
 * view is behind and must sync before applying.
 */
object Epochs {
    enum class Check { MATCH, STALE, AHEAD }
    fun check(current: Long?, incoming: Long?): Check = when {
        current == incoming -> Check.MATCH
        current == null || incoming == null -> Check.STALE
        incoming < current -> Check.STALE
        else -> Check.AHEAD
    }
}

/** Device-side alarm aggregate copy with deletion high-watermark (PRD 6.4: 삭제 high-watermark 보존). */
data class AlarmRecord(
    val alarmId: String,
    val definition: AlarmDefinition?,
    /** Known schedule versions (history for started occurrences and server verification). */
    val versions: List<ScheduleVersion>,
    val revision: Long,
    val deletedAt: Instant? = null,
    val seen: SeenEvents = SeenEvents(),
) {
    val isTombstoned: Boolean get() = deletedAt != null
    /**
     * The plan the [Reconciler] reads. S1-d9: its lower bound is the alarm's `ringableFrom` and, for a group alarm, the member's
     * [optedInAt] (their participation's) — the later of the two ([RingingContract.boundOf]).
     */
    fun timeline(optedInAt: Instant? = null): ScheduleTimeline? =
        if (versions.isEmpty()) null else ScheduleTimeline(alarmId, versions, deletedAt, RingingContract.boundOf(definition?.ringableFrom, optedInAt))
}

object AlarmAggregateReducer {
    data class Result(val record: AlarmRecord, val outcome: Outcome, val reason: String? = null)

    /** ALARM_UPSERT. A tombstoned alarm never comes back, whatever the revision (no partial resurrection). */
    fun upsert(current: AlarmRecord?, eventId: String, incoming: AlarmDefinition): Result {
        val base = current ?: AlarmRecord(incoming.id, null, emptyList(), 0)
        require(base.alarmId == incoming.id)
        if (eventId in base.seen) return Result(base, Outcome.DUPLICATE)
        val seen = base.seen + eventId
        if (base.isTombstoned) return Result(base.copy(seen = seen), Outcome.REJECTED, "GONE")
        if (incoming.isDeleted) return delete(base, eventId, incoming.revision, incoming.deletedAt!!)
        val decision = RevisionGuard.decide(base.revision.takeIf { it > 0 }, incoming.revision)
        if (decision != Outcome.APPLIED) return Result(base.copy(seen = seen), decision)
        val versions = (base.versions.filter { it.version != incoming.scheduleVersion } + incoming.schedule).sortedBy { it.version }
        // A version arriving out of order must not break the effectiveAt ordering of the timeline.
        val consistent = versions.zipWithNext().all { (a, b) -> b.effectiveAt > a.effectiveAt }
        if (!consistent) return Result(base.copy(seen = seen), Outcome.REJECTED, "SCHEDULE_ORDER")
        return Result(base.copy(definition = incoming, versions = versions, revision = incoming.revision, seen = seen), Outcome.APPLIED)
    }

    /** ALARM_DELETE: may arrive before any upsert; the tombstone revision is kept as the high-watermark. */
    fun delete(current: AlarmRecord?, eventId: String, revision: Long, deletedAt: Instant, alarmId: String? = null): Result {
        val base = current ?: AlarmRecord(requireNotNull(alarmId), null, emptyList(), 0)
        if (eventId in base.seen) return Result(base, Outcome.DUPLICATE)
        val seen = base.seen + eventId
        // Deletion is terminal and idempotent: a second delete (any revision) changes nothing.
        if (base.isTombstoned) return Result(base.copy(seen = seen), Outcome.DUPLICATE)
        if (revision <= base.revision) return Result(base.copy(seen = seen), Outcome.STALE)
        return Result(base.copy(revision = revision, deletedAt = deletedAt, definition = base.definition?.copy(revision = revision, deletedAt = deletedAt), seen = seen), Outcome.APPLIED)
    }

    /** Keeps versions that can still own an open occurrence (`upper > now - 60min`) or `retainAfter` for servers. */
    fun prune(record: AlarmRecord, retainAfter: Instant): AlarmRecord {
        val timeline = record.timeline() ?: return record
        val keep = timeline.versions.indices.filter { i ->
            val upper = timeline.window(i).second
            i == timeline.versions.lastIndex || upper == null || upper > retainAfter
        }.map { timeline.versions[it] }
        return record.copy(versions = keep)
    }
}

/** Idempotency-Key receipts (PRD 7.1 ActionReceipt): same key+hash replays, different hash is 409. */
object Receipts {
    sealed interface Check {
        data object New : Check
        data class Replay(val result: String) : Check
        data object Conflict : Check
    }
    data class Receipt(val key: String, val requestHash: String, val result: String)

    fun check(existing: Receipt?, requestHash: String): Check = when {
        existing == null -> Check.New
        existing.requestHash == requestHash -> Check.Replay(existing.result)
        else -> Check.Conflict
    }
}
