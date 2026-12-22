package app.larmu.core.logic.conformance

import app.larmu.core.logic.ActionType
import app.larmu.core.logic.plan.AlarmPlan
import app.larmu.core.logic.plan.OccurrenceIds
import app.larmu.core.logic.plan.ScheduleVersion
import app.larmu.core.logic.plan.Sha1
import app.larmu.core.logic.plan.Uuids
import app.larmu.core.logic.plan.toHex
import app.larmu.core.logic.ring.Recovery
import app.larmu.core.logic.ring.RecoveryAction
import app.larmu.core.logic.time.Instants
import app.larmu.core.logic.time.WallClock
import kotlinx.serialization.json.JsonObject
import java.time.ZoneId

/** SPEC.md 3.1. */
val wallTimeToUtc = SuiteRunner(mapOf("cases" to { _, value, section ->
    section.each(value) { c ->
        eq("utc", c.str("utc"), Instants.format(WallClock.toInstant(c.localDateTime("local"), c.zone("zone"))))
    }
}))

/**
 * SPEC.md 3.2: the plan, its order, and each occurrence found again by (version, moment) but not by the next version; `invalid`
 * queries (outside the 366-day window or the 0..100 count) are refused, and so are the `invalidRules` versions (규칙 검사).
 */
val plan = SuiteRunner(mapOf("cases" to { _, value, section ->
    section.each(value) { c ->
        val alarm = AlarmPlan(c.str("alarmId"), c.req("versions").arr.map { scheduleVersion(it.obj) }, c.instantOrNull("deletedAt"))
        val query = c.req("query").obj
        val found = when (val kind = query.str("kind")) {
            "plan" -> { query.forEachKey(setOf("kind", "from", "until")) { _, _ -> }; alarm.between(query.instant("from"), query.instant("until")) }
            "next" -> { query.forEachKey(setOf("kind", "after", "count")) { _, _ -> }; alarm.next(query.instant("after"), query.int("count")) }
            else -> error("unknown query kind \"$kind\"")
        }
        val display = c["display"]?.takeUnless { it.isNull }?.arr?.map { ZoneId.of(it.str) }
        val expected = c.req("expected").arr.map { it.obj }
        eq("count", expected.size, found.size)
        expected.zip(found).forEachIndexed { i, (e, o) ->
            e.requireKeys("id", "scheduleVersion", "plannedAt", "localDate")
            e.forEachKey(setOf("id", "scheduleVersion", "plannedAt", "localDate", "display")) { key, v ->
                when (key) {
                    "id" -> eq("[$i].id", v.str, o.id)
                    "scheduleVersion" -> eq("[$i].scheduleVersion", v.dec(), o.scheduleVersion)
                    "plannedAt" -> eq("[$i].plannedAt", v.str, Instants.format(o.plannedAt))
                    "localDate" -> eq("[$i].localDate", v.str, o.localDate.toString())
                    "display" -> {
                        val zones = display ?: error("expected display without the case's display zones")
                        eq("[$i].display zones", zones.map { it.id }.toSet(), v.obj.keys)
                        zones.forEach { z -> eq("[$i].display[${z.id}]", v.obj.str(z.id), WallClock.minuteLabel(o.plannedAt, z)) }
                    }
                }
            }
            if (display != null && "display" !in e) fail("[$i]: display zones given but no display expected")
            eq("[$i] found again", o, alarm.find(o.scheduleVersion, o.plannedAt))
            eq("[$i] not under the next version", null, alarm.find(o.scheduleVersion + 1, o.plannedAt))
        }
    }
}, "invalid" to { _, value, section ->
    section.each(value) { c ->
        c.forEachKey(setOf("name", "note", "alarmId", "versions", "deletedAt", "query")) { _, _ -> }
        // The inputs are read first: a value this runner cannot read is the fixture's error, not the refusal.
        val alarm = AlarmPlan(c.str("alarmId"), c.req("versions").arr.map { scheduleVersion(it.obj) }, c.instantOrNull("deletedAt"))
        val query = c.req("query").obj
        when (val kind = query.str("kind")) {
            "plan" -> {
                query.forEachKey(setOf("kind", "from", "until")) { _, _ -> }
                val from = query.instant("from"); val until = query.instant("until")
                refusesInput("plan window") { alarm.between(from, until) }
            }
            "next" -> {
                query.forEachKey(setOf("kind", "after", "count")) { _, _ -> }
                val after = query.instant("after"); val count = query.int("count")
                refusesInput("next count") { alarm.next(after, count) }
            }
            else -> error("unknown query kind \"$kind\"")
        }
    }
}, "invalidRules" to { _, value, section ->
    section.each(value) { c ->
        c.forEachKey(setOf("name", "note", "alarmId", "versions", "deletedAt")) { _, _ -> }
        // The fixture's values are read first; building the versions and the plan from them is what must be refused.
        val alarmId = c.str("alarmId"); val deletedAt = c.instantOrNull("deletedAt")
        val builds = c.req("versions").arr.map { scheduleVersionFields(it.obj) }
        refusesInput("schedule versions") { AlarmPlan(alarmId, builds.map { it() }, deletedAt) }
    }
}))

fun scheduleVersion(v: JsonObject, zone: ZoneId? = null, startDate: java.time.LocalDate? = null): ScheduleVersion =
    scheduleVersionFields(v, zone, startDate)()

/** Reads a version's fields now; the returned function builds the [ScheduleVersion], whose checks may refuse it. */
fun scheduleVersionFields(v: JsonObject, zone: ZoneId? = null, startDate: java.time.LocalDate? = null): () -> ScheduleVersion {
    val version = v.long("version")
    val effectiveAt = v.instant("effectiveAt")
    val localTime = v.time("localTime")
    val weekdays = v.req("weekdays").weekdayNames()
    val z = zone ?: v.zone("zoneId")
    val start = startDate ?: v.date("startDate")
    val endDate = v.dateOrNull("endDate")
    val enabled = v.bool("enabled")
    return { ScheduleVersion(version, effectiveAt, localTime, weekdays, z, start, endDate, enabled) }
}

/** SPEC.md 3.3. */
val occurrenceId = SuiteRunner(
    mapOf(
        "namespace" to { _, value, section -> namespace(section, "namespace", value.obj, OccurrenceIds.OCCURRENCE_NAMESPACE) },
        "effectNamespace" to { _, value, section -> namespace(section, "effectNamespace", value.obj, OccurrenceIds.EFFECT_NAMESPACE) },
        "rfcExamples" to { _, value, section ->
            section.each(value) { c -> eq("uuid", c.str("uuid"), Uuids.v5(c.str("namespace"), c.str("name"))) }
        },
        "cases" to { _, value, section ->
            section.each(value) { c ->
                val alarmId = c.str("alarmId"); val version = c.long("scheduleVersion"); val at = c.instant("plannedAt")
                val name = OccurrenceIds.name(alarmId, version, at)
                eq("name", c.str("name"), name)
                eq("nameHex", c.str("nameHex"), name.toByteArray(Charsets.UTF_8).toHex())
                eq("id", c.str("id"), OccurrenceIds.occurrenceId(alarmId, version, at))
            }
        },
        "invalid" to { _, value, section ->
            section.each(value) { c ->
                // The inputs are read first: a value this runner cannot read is the fixture's error, not the refusal.
                val alarmId = c.str("alarmId"); val version = c.long("scheduleVersion"); val at = c.instant("plannedAt")
                refuses("occurrence ID") { OccurrenceIds.occurrenceId(alarmId, version, at) }
            }
        },
        "effects" to { _, value, section ->
            section.each(value) { c ->
                eq("id", c.str("id"), OccurrenceIds.effectId(c.str("originActionId"), c.str("targetUserId"), c.enum<ActionType>("type")))
            }
        },
    ),
)

private fun namespace(section: Section, label: String, o: JsonObject, constant: String) = section.item(label) {
    eq("uuid5(base, name)", o.str("uuid"), Uuids.v5(o.str("base"), o.str("name")))
    eq("the implementation's constant", o.str("uuid"), constant)
}

/** SPEC.md 3.4: the platform SHA-1 UUIDv5 is built on. */
val sha1 = SuiteRunner(mapOf("cases" to { _, value, section ->
    section.each(value) { c ->
        val bytes = when {
            "utf8" in c -> c.str("utf8").toByteArray(Charsets.UTF_8)
            "repeat" in c -> c.str("repeat").repeat(c.int("times")).toByteArray(Charsets.UTF_8)
            else -> error("neither utf8 nor repeat")
        }
        eq("sha1", c.str("sha1"), Sha1.hex(bytes))
    }
}))

/** SPEC.md 4.1, and the cases cover all five actions (a parameter judgment). */
val recovery = SuiteRunner(
    sections = mapOf("cases" to { suite, value, section ->
        val plannedAt = suite.params.instant("plannedAt")
        section.each(value) { c ->
            eq("action", c.enum<RecoveryAction>("action"), Recovery.decide(plannedAt, c.instant("now"), c.bool("handled")))
        }
    }),
    params = { suite, item ->
        val covered = suite.root.req("cases").arr.map { it.obj.enum<RecoveryAction>("action") }.toSet()
        item.eq("covers-all-actions", RecoveryAction.entries.toSet(), covered)
    },
)

/** SPEC.md 6.4: the value as this language writes it. */
val stringEscaping = SuiteRunner(
    sections = emptyMap(),
    params = { suite, item -> item.eq("value", "\$name \${template} \"\"\" \\ 한글\n", suite.root.str("value")) },
)
