package app.larmu.core.logic.conformance

import app.larmu.core.logic.draft.AlarmContent
import app.larmu.core.logic.draft.BaseDefinition
import app.larmu.core.logic.draft.DraftAnswer
import app.larmu.core.logic.draft.DraftStatus
import app.larmu.core.logic.draft.Merge
import app.larmu.core.logic.draft.MergeField
import app.larmu.core.logic.draft.MergeSide
import app.larmu.core.logic.draft.PendingDraft
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.time.LocalDate
import java.time.LocalTime

/** The fixtures' default content (SPEC.md 5.6): `Wake`, 07:00, every day (127), Asia/Seoul, from 2026-10-20, no end, on. */
private val DEFAULT_CONTENT = AlarmContent("Wake", LocalTime.of(7, 0), 127, "Asia/Seoul", LocalDate.of(2026, 10, 20), null, true)

private fun JsonObject.confirmedDefinition(): BaseDefinition {
    forEachKey(setOf("revision", "title")) { _, _ -> }
    return BaseDefinition(long("revision"), DEFAULT_CONTENT.copy(title = str("title")))
}

private fun DraftAnswer.render(): String = when (this) {
    DraftAnswer.Confirmed -> "CONFIRMED"
    DraftAnswer.Conflict -> "CONFLICT"
    DraftAnswer.Retry -> "RETRY"
    is DraftAnswer.Rejected -> "REJECTED $code"
}

/** SPEC.md 5.6. */
val draft = SuiteRunner(
    mapOf(
        "outcomes" to { _, value, section ->
            section.each(value) { c -> eq("answer", c.str("expected"), DraftAnswer.of(c.intOrNull("status"), c.strOrNull("code")).render()) }
        },
        "flows" to { _, value, section ->
            section.each(value) { f ->
                var d: PendingDraft? = null
                f.req("steps").arr.forEachIndexed { i, stepElement ->
                    val step = stepElement.obj
                    val where = "steps[$i]"
                    if ("check" in step) {
                        step.forEachKey(setOf("check")) { _, _ -> } // a check step carries nothing else (an op beside it would be skipped)
                        step.req("check").obj.forEachKey(setOf("request", "baseRevision", "baseTitle", "draftTitle", "status", "rejectCode", "key", "dropped")) { key, v ->
                            if (key == "dropped") { eq("$where dropped", v.bool(), d == null); return@forEachKey }
                            val x = d ?: error("$where: no draft to check $key")
                            when (key) {
                                "request" -> eq("$where request", v.str, x.request.name)
                                "baseRevision" -> eq("$where baseRevision", v.dec(), x.baseRevision)
                                "baseTitle" -> eq("$where baseTitle", if (v.isNull) null else v.str, x.base?.content?.title)
                                "draftTitle" -> eq("$where draftTitle", v.str, x.content.title)
                                "status" -> eq("$where status", v.enum<DraftStatus>(), x.status)
                                "rejectCode" -> eq("$where rejectCode", if (v.isNull) null else v.str, x.rejectCode)
                                "key" -> eq("$where key", v.str, x.key)
                            }
                        }
                        return@forEachIndexed
                    }
                    step.forEachKey(setOf("op", "confirmed", "title", "key", "status", "code", "latest")) { _, _ -> }
                    d = when (val op = step.str("op")) {
                        "start" -> {
                            val confirmed = step.req("confirmed").takeUnless { it.isNull }?.obj?.confirmedDefinition()
                            PendingDraft.start(confirmed, (confirmed?.content ?: DEFAULT_CONTENT).copy(title = step.str("title")), step.str("key"))
                        }
                        "reedit" -> d!!.let { it.reedit(it.content.copy(title = step.str("title")), step.str("key")) }
                        "retry" -> d!!.retry()
                        "answer" -> d!!.answer(step.intOrNull("status"), step.strOrNull("code"))
                        "resolved" -> d!!.resolved(step.req("latest").obj.confirmedDefinition(), DEFAULT_CONTENT.copy(title = step.str("title")), step.str("key"))
                        else -> error("unknown op \"$op\"")
                    }
                }
            }
        },
    ),
)

/** A content change on top of [base]: a key present takes its value (`endDate: null` clears it). */
private fun JsonObject.over(base: AlarmContent): AlarmContent {
    forEachKey(setOf("title", "time", "weekdays", "zone", "startDate", "endDate", "enabled")) { _, _ -> }
    return AlarmContent(
        title = strOrNull("title") ?: base.title,
        time = if ("time" in this) time("time") else base.time,
        weekdays = intOrNull("weekdays") ?: base.weekdays,
        zone = strOrNull("zone") ?: base.zone,
        startDate = dateOrNull("startDate") ?: base.startDate,
        endDate = if ("endDate" in this) dateOrNull("endDate") else base.endDate,
        enabled = this["enabled"]?.bool() ?: base.enabled,
    )
}

private fun AlarmContent?.render(): String? = this?.let {
    "${it.title}|${it.time.hour.toString().padStart(2, '0')}:${it.time.minute.toString().padStart(2, '0')}|${it.weekdays}|${it.zone}|${it.startDate}|${it.endDate ?: "null"}|${it.enabled}"
}

private fun JsonElement.fields(): List<String> = arr.map { it.enum<MergeField>().name }

/** SPEC.md 5.7. */
val merge = SuiteRunner(mapOf("cases" to { _, value, section ->
    section.each(value) { c ->
        c.forEachKey(setOf("name", "note", "base", "mine", "latest", "expected", "resolve")) { _, _ -> }
        val base = c.req("base").obj.over(DEFAULT_CONTENT)
        val m = Merge(base, c.req("mine").obj.over(base), c.req("latest").obj.over(base))
        val e = c.req("expected").obj
        e.forEachKey(setOf("merged", "valid", "conflicts", "mineOnly", "latestOnly", "needsChoice")) { _, _ -> }
        eq("merged", e.req("merged").let { if (it.isNull) null else it.str }, m.merged.render())
        eq("valid", e["valid"]?.bool() ?: true, m.merged != null)
        eq("conflicts", e.req("conflicts").fields(), m.conflicts.map { it.name })
        eq("mineOnly", e.req("mineOnly").fields(), m.mineOnly.map { it.name })
        eq("latestOnly", e.req("latestOnly").fields(), m.latestOnly.map { it.name })
        eq("needsChoice", (e["needsChoice"] ?: e.req("conflicts")).fields(), m.needsChoice.map { it.name })
        c["resolve"]?.arr?.forEachIndexed { i, r ->
            val o = r.obj
            o.forEachKey(setOf("choices", "expected")) { _, _ -> }
            val choices = o.req("choices").obj.map { (k, v) -> MergeField.valueOf(k) to v.enum<MergeSide>() }.toMap()
            eq("resolve[$i]", o.req("expected").let { if (it.isNull) null else it.str }, m.resolve(choices).render())
        }
    }
}))
