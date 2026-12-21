package app.larmu.core.logic.draft

/** The fields of the 3-way comparison, in this order. REPEAT is the weekdays and the end date together. */
enum class MergeField { TITLE, TIME, REPEAT, ZONE, START_DATE, ENABLED }

enum class MergeSide { BASE, MINE, LATEST }

/**
 * The 409 comparison of base, my draft and the latest definition (P8, design/final 충돌; SPEC.md 5.7). A field one side
 * changed takes that side; both changed to the same value is no conflict; both changed differently is a conflict that takes
 * the latest until chosen. Nothing is merged beyond that.
 */
class Merge(val base: AlarmContent, val mine: AlarmContent, val latest: AlarmContent) {
    private fun value(c: AlarmContent, f: MergeField): Any? = when (f) {
        MergeField.TITLE -> c.title
        MergeField.TIME -> c.time
        MergeField.REPEAT -> c.weekdays to c.endDate
        MergeField.ZONE -> c.zone
        MergeField.START_DATE -> c.startDate
        MergeField.ENABLED -> c.enabled
    }

    private fun mineChanged(f: MergeField) = value(mine, f) != value(base, f)
    private fun latestChanged(f: MergeField) = value(latest, f) != value(base, f)

    val conflicts: List<MergeField> = MergeField.entries.filter { mineChanged(it) && latestChanged(it) && value(mine, it) != value(latest, it) }
    val mineOnly: List<MergeField> = MergeField.entries.filter { mineChanged(it) && !latestChanged(it) }
    val latestOnly: List<MergeField> = MergeField.entries.filter { latestChanged(it) && !mineChanged(it) }

    /** Each field from its side: [choices] where given, else the default (a conflict: latest; one side changed: that side). */
    fun resolve(choices: Map<MergeField, MergeSide> = emptyMap()): AlarmContent? {
        fun side(f: MergeField): AlarmContent = when (choices[f]) {
            MergeSide.BASE -> base
            MergeSide.MINE -> mine
            MergeSide.LATEST -> latest
            null -> when {
                f in conflicts -> latest
                mineChanged(f) -> mine
                latestChanged(f) -> latest
                else -> base
            }
        }
        val repeat = side(MergeField.REPEAT)
        val result = AlarmContent(
            title = side(MergeField.TITLE).title,
            time = side(MergeField.TIME).time,
            weekdays = repeat.weekdays,
            zone = side(MergeField.ZONE).zone,
            startDate = side(MergeField.START_DATE).startDate,
            endDate = repeat.endDate,
            enabled = side(MergeField.ENABLED).enabled,
        )
        return result.takeIf { it.isValidRule }
    }

    /** The default merge (null: not a valid rule). */
    val merged: AlarmContent? = resolve()

    /** What the person must choose: the conflicts, or, when the default is not valid, every field where mine and latest differ. */
    val needsChoice: List<MergeField> =
        if (merged != null) conflicts else MergeField.entries.filter { value(mine, it) != value(latest, it) }
}
