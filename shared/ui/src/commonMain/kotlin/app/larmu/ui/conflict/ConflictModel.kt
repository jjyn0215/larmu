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
 * [latestAt]; null name = 다른 관리자, null time = not known here, the line says no time). [fromDraft]: an offline draft sent after reconnecting, not an editor save. The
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
    val latestAt: Instant?,
    val fromDraft: Boolean,
    /** The group whose orb carries the author's initial (A6: the colour stored on the server, else the rule). */
    val groupId: String? = null,
    val groupColor: Int? = null,
    /** A personal alarm of the account (I3-5): the latest came from another device or the web, not another admin. */
    val personal: Boolean = false,
) {
    val merge: DefinitionMerge.Merge get() = DefinitionMerge.threeWay(base, mine, latest)
}

/**
 * The rows the design compares (시각 · 반복 · 이름 · 시간대), plus the start date and the on/off switch: one row per shared
 * [Field], as the web's W2 dialog shows them (I3 start condition, A3 review M-a). A row of its own for the start date keeps a
 * collision on the days from taking my start date with it (a one-sided change wins); the switch gets a row because the user
 * may have to choose it.
 */
enum class ConflictRowField(internal val field: Field) {
    TIME(Field.TIME),
    REPEAT(Field.REPEAT),
    START_DATE(Field.START_DATE),
    TITLE(Field.TITLE),
    ZONE(Field.ZONE),
    ENABLED(Field.ENABLED),
}

/**
 * One compared row: who changed it, whether the two changes collide, and the side used — a pick, else the default (a
 * collision keeps the latest, a one-sided change wins). [mustChoose]: the default combination is not a valid rule and the two
 * differ here, so this row offers the choice too; nothing is saved until the picks make a rule.
 */
@Immutable
data class ConflictRow(val field: ConflictRowField, val mineChanged: Boolean, val latestChanged: Boolean, val conflict: Boolean, val side: Side, val mustChoose: Boolean) {
    /** Both changed it to the same value (design `cf.same`). */
    val same: Boolean get() = mineChanged && latestChanged && !conflict
}

/** Rows changed on either side, in the design's order, with [picks] (row → MINE/LATEST) applied where there is a choice. */
fun conflictRows(case: ConflictCase, picks: Map<ConflictRowField, Side>): List<ConflictRow> {
    val merge = case.merge
    // Collisions alone default to the latest (design); an invalid default combination offers every differing field (web W2).
    val needs = if (merge.defaultValid) emptySet() else merge.needsChoice.toSet()
    return ConflictRowField.entries.mapNotNull { row ->
        val part = merge.fields.first { it.field == row.field }
        if (!part.mineChanged && !part.latestChanged) return@mapNotNull null
        val mustChoose = part.field in needs
        val default = if (part.defaultSide == Side.MINE) Side.MINE else Side.LATEST
        val side = if (part.conflict || mustChoose) picks[row] ?: default else default
        ConflictRow(row, part.mineChanged, part.latestChanged, part.conflict, side, mustChoose)
    }
}

/**
 * The content to save for these [picks], or null when the combination is not a valid rule (the user picks again). A row
 * with a choice applies it; every other field keeps the shared default (one-sided changes win).
 */
fun resolveConflict(case: ConflictCase, picks: Map<ConflictRowField, Side>): DraftContent? =
    case.merge.resolve(conflictRows(case, picks).filter { it.conflict || it.mustChoose }.associate { it.field.field to it.side })

/** The revision a save makes on top of the latest (design: +1 unless the result is the latest itself). */
fun nextRevision(case: ConflictCase, merged: DraftContent?): Long = case.latestRevision + if (merged == null || merged == case.latest) 0 else 1
