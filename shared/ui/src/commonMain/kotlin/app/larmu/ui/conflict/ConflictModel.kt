package app.larmu.ui.conflict

import androidx.compose.runtime.Immutable
import app.larmu.shared.domain.DefinitionMerge
import app.larmu.shared.domain.DefinitionMerge.Field
import app.larmu.shared.domain.DefinitionMerge.Side
import app.larmu.shared.domain.DraftContent
import kotlinx.datetime.Instant

/**
 * A 409 on a group schedule (design/final `conflict`, A3): the confirmed definition the edit started from ([base] at
 * [baseRevision]), my edit ([mine]) and what the server has now ([latest] at [latestRevision], saved by [latestBy] at
 * [latestAt]; null name = 다른 관리자). [fromDraft]: an offline draft sent after reconnecting, not an editor save. The
 * comparison itself is the shared [DefinitionMerge] (no automatic merge, no last-writer-wins). The server write and the
 * draft outbox that lead here are I3's.
 */
@Immutable
data class ConflictCase(
    val alarmId: String,
    val base: DraftContent,
    val baseRevision: Long,
    val mine: DraftContent,
    val latest: DraftContent,
    val latestRevision: Long,
    val latestBy: String?,
    val latestAt: Instant,
    val fromDraft: Boolean,
    /** The group whose orb carries the author's initial (A6: the colour stored on the server, else the rule). */
    val groupId: String? = null,
    val groupColor: Int? = null,
) {
    val merge: DefinitionMerge.Merge get() = DefinitionMerge.threeWay(base, mine, latest)
}

/**
 * The rows the design compares (시각 · 반복 · 이름 · 시간대). 반복 carries the start date too: a one-time alarm's day is
 * part of when it repeats. The enabled flag is not a row; it keeps the shared default side.
 */
enum class ConflictRowField(internal val fields: List<Field>) {
    TIME(listOf(Field.TIME)),
    REPEAT(listOf(Field.REPEAT, Field.START_DATE)),
    TITLE(listOf(Field.TITLE)),
    ZONE(listOf(Field.ZONE)),
}

/**
 * One compared row: who changed it, whether the two changes collide, and the side used — a pick, the default (a collision
 * keeps the latest), or null while [mustChoose] and not picked yet (the default combination is not a valid rule).
 */
@Immutable
data class ConflictRow(val field: ConflictRowField, val mineChanged: Boolean, val latestChanged: Boolean, val conflict: Boolean, val side: Side?, val mustChoose: Boolean) {
    /** Both changed it to the same value (design `cf.same`). */
    val same: Boolean get() = mineChanged && latestChanged && !conflict
}

/** Rows changed on either side, in the design's order, with [picks] (row → MINE/LATEST) applied where there is a choice. */
fun conflictRows(case: ConflictCase, picks: Map<ConflictRowField, Side>): List<ConflictRow> {
    val merge = case.merge
    // Collisions alone default to the latest (design); only an invalid default combination forces explicit picks.
    val needs = if (merge.defaultValid) emptySet() else merge.needsChoice.toSet()
    return ConflictRowField.entries.mapNotNull { row ->
        val parts = merge.fields.filter { it.field in row.fields }
        val mineChanged = parts.any { it.mineChanged }
        val latestChanged = parts.any { it.latestChanged }
        if (!mineChanged && !latestChanged) return@mapNotNull null
        val conflict = parts.any { it.conflict }
        val mustChoose = parts.any { it.field in needs }
        // A collision keeps the latest until picked (design: default 최신 유지); a one-sided row has no choice; when the
        // defaults make no valid rule, the rows that differ wait for an explicit pick (no automatic merge).
        val default = if (conflict || latestChanged) Side.LATEST else Side.MINE
        val side = when {
            mustChoose -> picks[row]
            conflict -> picks[row] ?: default
            else -> default
        }
        ConflictRow(row, mineChanged, latestChanged, conflict, side, mustChoose)
    }
}

/**
 * The content to save for these [picks], or null when the combination is not a valid rule (the user picks again). A row
 * with a choice applies it to all of its fields; every other field keeps the shared default (one-sided changes win).
 */
fun resolveConflict(case: ConflictCase, picks: Map<ConflictRowField, Side>): DraftContent? {
    val rows = conflictRows(case, picks)
    if (rows.any { it.mustChoose && it.side == null }) return null
    val choices = rows.filter { it.conflict || it.mustChoose }.flatMap { row -> row.field.fields.map { it to row.side!! } }.toMap()
    return case.merge.resolve(choices)
}

/** The revision a save makes on top of the latest (design: +1 unless the result is the latest itself). */
fun nextRevision(case: ConflictCase, merged: DraftContent?): Long = case.latestRevision + if (merged == null || merged == case.latest) 0 else 1
