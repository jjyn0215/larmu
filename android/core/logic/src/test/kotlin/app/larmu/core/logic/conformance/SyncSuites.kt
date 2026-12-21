package app.larmu.core.logic.conformance

import app.larmu.core.logic.AlarmScope
import app.larmu.core.logic.plan.ScheduleVersion
import app.larmu.core.logic.sync.AlarmCopy
import app.larmu.core.logic.sync.AlarmDefinition
import app.larmu.core.logic.sync.AlarmEdits
import app.larmu.core.logic.sync.AlarmRule
import app.larmu.core.logic.sync.AlarmVersions
import app.larmu.core.logic.sync.EditResult
import app.larmu.core.logic.sync.EditableAlarm
import app.larmu.core.logic.sync.Epochs
import app.larmu.core.logic.sync.Revisions
import app.larmu.core.logic.time.Instants
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

private val SEOUL = ZoneId.of("Asia/Seoul")
private val RULE_START = LocalDate.of(2026, 10, 1)

/** The fixtures' rule: [time] every day in Asia/Seoul from 2026-10-01 (SPEC.md 5.1). */
private fun dailyRule(time: LocalTime) = AlarmRule(time, DayOfWeek.entries.toSet(), SEOUL, RULE_START)

private fun version(number: Long, effectiveAt: Instant, time: LocalTime) = dailyRule(time).let {
    ScheduleVersion(number, effectiveAt, it.localTime, it.weekdays, it.zone, it.startDate, it.endDate, it.enabled)
}

/** SPEC.md 5.1 (`receipts` is the server's). */
val revision = SuiteRunner(
    mapOf(
        "guard" to { _, value, section ->
            section.each(value) { c -> eq("guard", c.str("expect"), Revisions.guard(c.longOrNull("current"), c.long("incoming")).name) }
        },
        "epochs" to { _, value, section ->
            section.each(value) { c -> eq("epoch", c.str("expect"), Epochs.compare(c.longOrNull("current"), c.longOrNull("incoming")).name) }
        },
        "alarmSequences" to { suite, value, section ->
            val alarm = suite.params.str("alarm")
            section.each(value) { s ->
                val copy = AlarmCopy(alarm)
                s.req("steps").arr.forEachIndexed { i, stepElement ->
                    val step = stepElement.obj
                    if ("check" in step) {
                        step.forEachKey(setOf("check")) { _, _ -> } // a check step carries nothing else
                        step.req("check").obj.forEachKey(setOf("revision", "versions", "tombstoned", "title", "deletedAt")) { key, v ->
                            when (key) {
                                "revision" -> eq("steps[$i] revision", v.dec(), copy.revision)
                                "versions" -> eq("steps[$i] versions", v.arr.map { it.dec() }, copy.versions.map { it.version })
                                "tombstoned" -> eq("steps[$i] tombstoned", v.bool(), copy.tombstoned)
                                "title" -> eq("steps[$i] title", if (v.isNull) null else v.str, copy.title)
                                "deletedAt" -> eq("steps[$i] deletedAt", if (v.isNull) null else v.str, copy.deletedAt?.let(Instants::format))
                            }
                        }
                        return@forEachIndexed
                    }
                    step.forEachKey(setOf("op", "eventId", "revision", "scheduleVersion", "effectiveAt", "localTime", "deletedAt", "expect", "reason")) { _, _ -> }
                    val revision = step.long("revision")
                    val outcome = when (val op = step.str("op")) {
                        "upsert" -> copy.upsert(step.str("eventId"), revision, AlarmDefinition(AlarmScope.GROUP, "rev$revision",
                            version(step.long("scheduleVersion"), step.instant("effectiveAt"), step.time("localTime"))))
                        "delete" -> copy.delete(step.str("eventId"), revision, step.instant("deletedAt"))
                        else -> error("unknown op \"$op\"")
                    }
                    eq("steps[$i] result", step.str("expect"), outcome.result.name)
                    step.strOrNull("reason")?.let { eq("steps[$i] reason", it, outcome.reason) }
                }
            }
        },
        "prune" to { _, value, section ->
            val o = value.obj
            o.forEachKey(setOf("versions", "cases")) { _, _ -> }
            val versions = o.req("versions").arr.map { v -> version(v.obj.long("scheduleVersion"), v.obj.instant("effectiveAt"), LocalTime.of(7, 0)) }
            o.req("cases").arr.forEachIndexed { i, c ->
                section.item("prune/cases[$i]") {
                    val kept = AlarmVersions.prune(versions, null, c.obj.instant("retainAfter"))
                    eq("kept", c.obj.req("expect").arr.map { it.dec() }, kept.map { it.version })
                }
            }
        },
        "edits" to { _, value, section ->
            val o = value.obj
            o.forEachKey(setOf("start", "steps")) { _, _ -> }
            val s = o.req("start").obj
            var current = EditableAlarm(s.long("revision"), s.str("title"), version(s.long("scheduleVersion"), s.instant("effectiveAt"), s.time("localTime")))
            o.req("steps").arr.forEachIndexed { i, stepElement ->
                val step = stepElement.obj
                section.item("edits/steps[$i]") {
                    step.forEachKey(setOf("op", "baseRevision", "title", "localTime", "acceptedAt", "expect", "revision", "scheduleVersion",
                        "effectiveAt", "newScheduleVersion", "currentRevision", "deletedAt", "note")) { _, _ -> }
                    // The inputs are read first: a value this runner cannot read is the fixture's error, not a refusal.
                    val op = step.str("op")
                    val base = step.long("baseRevision"); val at = step.instant("acceptedAt")
                    val apply: () -> EditResult = when (op) {
                        "edit" -> { val title = step.str("title"); val rule = dailyRule(step.time("localTime")); { AlarmEdits.edit(current, base, title, rule, at) } }
                        "delete" -> { { AlarmEdits.delete(current, base, at) } }
                        else -> error("unknown op \"$op\"")
                    }
                    // SPEC.md 5.1: a title outside 1..80 code points is refused, and the alarm stays as it was.
                    if (step.str("expect") == "ERROR") {
                        refusesInput(op) { apply() }
                        return@item
                    }
                    val result = apply()
                    val name = when (result) { is EditResult.Accepted -> "ACCEPTED"; is EditResult.Conflict -> "CONFLICT"; EditResult.Gone -> "GONE" }
                    eq("result", step.str("expect"), name)
                    when (result) {
                        is EditResult.Accepted -> {
                            current = result.alarm
                            step.longOrNull("revision")?.let { eq("revision", it, current.revision) }
                            step.longOrNull("scheduleVersion")?.let { eq("scheduleVersion", it, current.version.version) }
                            step.strOrNull("effectiveAt")?.let { eq("effectiveAt", it, Instants.format(current.version.effectiveAt)) }
                            step["newScheduleVersion"]?.let { eq("newScheduleVersion", it.bool(), result.newScheduleVersion) }
                            step.strOrNull("deletedAt")?.let { eq("deletedAt", it, current.deletedAt?.let(Instants::format)) }
                            if ("title" in step) eq("title", step.str("title"), current.title)
                        }
                        is EditResult.Conflict -> step.longOrNull("currentRevision")?.let { eq("currentRevision", it, result.currentRevision) }
                        EditResult.Gone -> Unit
                    }
                }
            }
        },
    ),
)
