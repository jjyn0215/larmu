package app.larmu.shared.conformance

import app.larmu.shared.domain.ActionGate
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.AlarmSound
import app.larmu.shared.domain.AlarmAggregateReducer
import app.larmu.shared.domain.AlarmDefinition
import app.larmu.shared.domain.AlarmEditor
import app.larmu.shared.domain.AlarmRecord
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.ConsentPolicy
import app.larmu.shared.domain.DefinitionMerge
import app.larmu.shared.domain.DraftContent
import app.larmu.shared.domain.DraftPolicy
import app.larmu.shared.domain.DefinitionDraft
import app.larmu.shared.domain.EditResult
import app.larmu.shared.domain.EffectId
import app.larmu.shared.domain.EffectRecord
import app.larmu.shared.domain.Epochs
import app.larmu.shared.domain.FanOutPlanner
import app.larmu.shared.domain.GeoPoint
import app.larmu.shared.domain.LedgerEntry
import app.larmu.shared.domain.LocalConsent
import app.larmu.shared.domain.MemberActionGate
import app.larmu.shared.domain.MemberEvent
import app.larmu.shared.domain.MemberOccurrence
import app.larmu.shared.domain.MemberReducer
import app.larmu.shared.domain.MonotonicSnooze
import app.larmu.shared.domain.MemberStatus
import app.larmu.shared.domain.OccurrenceId
import app.larmu.shared.domain.OccurrencePlanner
import app.larmu.shared.domain.OwnActionRequest
import app.larmu.shared.domain.OwnershipSuccession
import app.larmu.shared.domain.OwnKind
import app.larmu.shared.domain.OwnState
import app.larmu.shared.domain.Participation
import app.larmu.shared.domain.PlannedOccurrence
import app.larmu.shared.domain.Receipts
import app.larmu.shared.domain.ReconsentCas
import app.larmu.shared.domain.ReceiverConsent
import app.larmu.shared.domain.Reconciler
import app.larmu.shared.domain.RecoveryAction
import app.larmu.shared.domain.RecoveryPolicy
import app.larmu.shared.domain.RemoteEffect
import app.larmu.shared.domain.ResponseVisibility
import app.larmu.shared.domain.RevisionGuard
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.ScheduleTimeline
import app.larmu.shared.domain.ScheduleVersion
import app.larmu.shared.domain.ServerMemberReducer
import app.larmu.shared.domain.Sha1
import app.larmu.shared.domain.SunDay
import app.larmu.shared.domain.SunTimes
import app.larmu.shared.domain.Uuids
import app.larmu.shared.domain.WallTime
import app.larmu.shared.domain.WeekdaySet
import app.larmu.shared.domain.ZoneCoordinates
import app.larmu.shared.protocol.AlarmDefinitionDto
import app.larmu.shared.protocol.AlarmUpsert
import app.larmu.shared.protocol.DecimalLongSerializer
import app.larmu.shared.protocol.Envelope
import app.larmu.shared.protocol.EnvelopeValidator
import app.larmu.shared.protocol.MessageType
import app.larmu.shared.protocol.OccurrenceActionRequest
import app.larmu.shared.protocol.OwnStateDto
import app.larmu.shared.protocol.ParticipationDto
import app.larmu.shared.protocol.PayloadBudget
import app.larmu.shared.protocol.ProtocolCodec
import app.larmu.shared.protocol.ProtocolJson
import app.larmu.shared.protocol.ReceiverContext
import app.larmu.shared.protocol.StopOccurrence
import app.larmu.shared.protocol.UtcInstantSerializer
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.time.Duration.Companion.days

/**
 * Executes the shared JSON fixtures (shared/fixtures) against the Kotlin domain: the Kotlin runner of shared/fixtures/SPEC.md
 * (PRD 9.1 fixture 동일성). Lives in commonMain so the server JVM and the Android host run the same judging code on their own
 * classpath; tests only feed fixture text and assert an empty failure list. Unknown suite names fail, so a new fixture file
 * cannot be skipped silently; which suites this runner applies is declared in shared/conformance/fixture-manifest.json
 * ([skippedSections]: every suite, less the few sections whose verdicts are defects of this frozen domain).
 * Every section of a suite (a top-level array or object, SPEC.md 1) is counted on its own (SPEC.md 7.1): a section this runner
 * does not read, an empty one, or an array section whose items did not each run exactly once with at least one check is a
 * failure; an object section needs at least one case that checked something.
 */
object Conformance {
    val SUITES: List<String> = listOf(
        "consent", "consentMatrix", "draft", "memberReducer", "merge", "occurrenceId", "plan", "protocol", "reconcile", "reconsent", "recovery",
        "revision", "sha1", "snoozeGate", "sound", "stringEscaping", "succession", "sunTimes", "wallTimeToUtc",
    )

    /** [sections]: top-level cases run per fixture section; suite-parameter checks (e.g. sunTimes `zoneTable`) count in [cases] only. */
    data class Report(val suite: String, val cases: Int, val checks: Int, val failures: List<String>, val sections: Map<String, Int> = emptyMap()) {
        val passed: Boolean get() = failures.isEmpty()
    }

    /**
     * The sections this runner's manifest skips, by suite (SPEC.md 7.2). This runner applies every suite: an entry is `"apply"`
     * or `{apply, skip}` with sections it does not read; a whole-suite skip is an error.
     */
    fun skippedSections(manifestJson: String): Map<String, Set<String>> =
        Json.parseToJsonElement(manifestJson).jsonObject.getValue("suites").jsonObject.mapValues { (suite, entry) ->
            when {
                entry == JsonPrimitive("apply") -> emptySet()
                entry is JsonObject && entry.keys == setOf("apply", "skip") -> entry.getValue("skip").jsonObject.keys
                else -> throw IllegalArgumentException("$suite: this runner applies every suite, at most skipping sections: $entry")
            }
        }

    /**
     * [data]: the fixture data files a suite names (SPEC.md 1), by path relative to shared/fixtures, e.g. `data/zone-coordinates.json`.
     * [skip]: sections left out ([skippedSections]); each must be in the fixture, and the runner must not read it.
     */
    fun run(suite: String, fixtureJson: String, data: Map<String, String> = emptyMap(), skip: Set<String> = emptySet()): Report {
        val full = Json.parseToJsonElement(fixtureJson).jsonObject
        val root = JsonObject(full.filterKeys { it !in skip })
        val ctx = Ctx()
        (skip - full.keys).forEach { ctx.failures += "$suite/$it: skipped section missing from the fixture" }
        when (suite) {
            "wallTimeToUtc" -> wallTime(ctx, root)
            "recovery" -> recovery(ctx, root)
            "stringEscaping" -> ctx.case("value") { ctx.eq("value", "\$name \${template} \"\"\" \\ 한글\n", root.str("value")) }
            "sha1" -> sha1(ctx, root)
            "occurrenceId" -> occurrenceId(ctx, root)
            "plan" -> plan(ctx, root)
            "reconcile" -> reconcile(ctx, root)
            "memberReducer" -> memberReducer(ctx, root)
            "consent" -> consent(ctx, root)
            "consentMatrix" -> consentMatrix(ctx, root)
            "snoozeGate" -> snoozeGate(ctx, root)
            "revision" -> revision(ctx, root)
            "protocol" -> protocol(ctx, root)
            "reconsent" -> reconsent(ctx, root)
            "succession" -> succession(ctx, root)
            "sound" -> sound(ctx, root)
            "merge" -> merge(ctx, root)
            "draft" -> draft(ctx, root)
            "sunTimes" -> sunTimes(ctx, root, data)
            else -> throw IllegalArgumentException("no conformance runner for fixture '$suite'")
        }
        // SPEC.md 7.1: declared items against items run, section by section.
        for ((name, value) in root) {
            val ran = ctx.perSection[name]
            when {
                value is JsonArray && value.isEmpty() || value is JsonObject && value.isEmpty() -> ctx.failures += "$suite/$name: empty section"
                value !is JsonArray && value !is JsonObject -> if (ran != null) ctx.failures += "$suite/$name: a parameter, not a section"
                ran == null -> ctx.failures += "$suite/$name: unknown section (no runner reads it)"
                value is JsonArray && ran != value.size -> ctx.failures += "$suite/$name: judged $ran of ${value.size} items"
                value is JsonObject && ran < 1 -> ctx.failures += "$suite/$name: object section judged nothing"
            }
        }
        (ctx.perSection.keys - root.keys).forEach { ctx.failures += "$suite/$it: runner section missing from the fixture" }
        return Report(suite, ctx.cases, ctx.checks, ctx.failures, ctx.perSection.toMap())
    }
}

private class Ctx {
    var cases = 0
    var checks = 0
    val failures = mutableListOf<String>()
    private var current = ""
    private var section: String? = null
    /** Top-level cases per fixture section that made at least one check (SPEC.md 7.1). */
    val perSection = linkedMapOf<String, Int>()

    /** Runs [block] with its top-level cases counted for fixture section [name]. */
    fun section(name: String, block: () -> Unit) {
        val previous = section
        section = name
        perSection.getOrPut(name) { 0 }
        try { block() } finally { section = previous }
    }

    /** One case per item of array [name] in [obj] (default: a top-level section of that name). */
    fun items(obj: JsonObject, name: String, section: String = name, block: (JsonObject) -> Unit) = section(section) { obj.objs(name).forEach(block) }
    fun itemsIndexed(obj: JsonObject, name: String, section: String = name, block: (Int, JsonObject) -> Unit) =
        section(section) { obj.objs(name).forEachIndexed(block) }

    /** A single case judging object section [section]. */
    fun sectionCase(section: String, name: String = section, block: () -> Unit) = section(section) { case(name, block) }

    fun case(name: String, block: () -> Unit) {
        cases++
        val top = current.isEmpty()
        val checksBefore = checks
        var threw = false
        val previous = current
        current = if (previous.isEmpty()) name else "$previous/$name"
        try { block() } catch (e: Throwable) { threw = true; failures += "$current: threw ${e::class.simpleName}: ${e.message}" }
        current = previous
        // SPEC.md 7.1: an item counts as run only if it judged something (a case that threw is already a failure).
        if (top && (checks > checksBefore || threw)) section?.let { perSection[it] = perSection.getValue(it) + 1 }
    }

    fun eq(label: String, expected: Any?, actual: Any?) {
        checks++
        if (expected != actual) failures += "$current: $label expected <$expected> but was <$actual>"
    }

    fun fails(label: String, block: () -> Unit) {
        checks++
        if (runCatching(block).isSuccess) failures += "$current: $label expected failure but succeeded"
    }

    // SPEC.md 3.2 query limits and 5.1 title limit: the domain refuses bad input with require, an IllegalArgumentException
    // (Occurrence.kt OccurrencePlanner, Schedule.kt AlarmDefinition). Any other throwable is a bug that happened to stop the
    // operation, not a refusal, so it fails the case.
    fun rejects(label: String, block: () -> Unit) {
        checks++
        val error = runCatching(block).exceptionOrNull()
        when {
            error == null -> failures += "$current: $label expected IllegalArgumentException but succeeded"
            error !is IllegalArgumentException ->
                failures += "$current: $label expected IllegalArgumentException but threw ${error::class.simpleName}: ${error.message}"
        }
    }
}

// ---- JSON helpers ----
private fun JsonObject.has(k: String) = containsKey(k)
private fun JsonObject.opt(k: String): JsonElement? = get(k)?.takeUnless { it is JsonNull }
private fun JsonObject.str(k: String) = getValue(k).jsonPrimitive.content
private fun JsonObject.optStr(k: String) = opt(k)?.jsonPrimitive?.content
// SPEC.md 2.2: 64-bit integers are canonical decimal strings, 32-bit counts/minutes/bytes are JSON numbers. Read strictly so a
// fixture drifting back to mixed notation fails here as well as in tools/lint.py.
private val DECIMAL = Regex("0|[1-9][0-9]*")
private fun JsonElement.decimal(k: String): Long = jsonPrimitive.let { p ->
    require(p.isString && DECIMAL.matches(p.content)) { "$k must be a decimal string, was ${p}" }
    p.content.toLong()
}
private fun JsonElement.number(k: String): Int = jsonPrimitive.let { p ->
    require(!p.isString && p !is JsonNull) { "$k must be a JSON number, was ${p}" }
    p.content.toInt()
}
private fun JsonObject.long(k: String) = getValue(k).decimal(k)
private fun JsonObject.optLong(k: String) = opt(k)?.decimal(k)
private fun JsonObject.int(k: String) = getValue(k).number(k)
private fun JsonObject.optInt(k: String) = opt(k)?.number(k)
private fun JsonObject.double(k: String) = getValue(k).jsonPrimitive.let { p ->
    require(!p.isString && p !is JsonNull) { "$k must be a JSON number, was ${p}" }
    p.content.toDouble()
}
private fun JsonObject.bool(k: String) = getValue(k).jsonPrimitive.booleanOrNull ?: error("$k not boolean")
private fun JsonObject.optBool(k: String) = opt(k)?.jsonPrimitive?.booleanOrNull
private fun JsonObject.instant(k: String) = Instant.parse(str(k))
private fun JsonObject.optInstant(k: String) = optStr(k)?.let(Instant::parse)
private fun JsonObject.obj(k: String) = getValue(k).jsonObject
private fun JsonObject.optObj(k: String) = opt(k)?.jsonObject
private fun JsonObject.arr(k: String) = getValue(k).jsonArray
private fun JsonObject.objs(k: String) = arr(k).map { it.jsonObject }
private fun fmt(i: Instant?) = i?.let(UtcInstantSerializer::format)
private fun minute(text: String) = LocalTime(text.substring(0, 2).toInt(), text.substring(3, 5).toInt())
private fun hex(bytes: ByteArray) = bytes.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
private val DAY_NAMES = listOf("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN")
private fun weekdays(names: JsonArray?) = if (names == null) WeekdaySet.EVERY_DAY
    else WeekdaySet.of(*names.map { DayOfWeek.entries[DAY_NAMES.indexOf(it.jsonPrimitive.content)] }.toTypedArray())

/** Epoch field: missing key → [default], explicit null → null. */
private fun JsonObject.epoch(k: String, default: Long?) = if (has(k)) optLong(k) else default

// ---- suites ----
private fun wallTime(ctx: Ctx, root: JsonObject) = ctx.items(root, "cases") { c ->
    ctx.case(c.str("name")) {
        ctx.eq("utc", c.instant("utc"), WallTime.toInstant(LocalDateTime.parse(c.str("local")), TimeZone.of(c.str("zone"))))
    }
}

private fun sunTimes(ctx: Ctx, root: JsonObject, data: Map<String, String>) {
    val tolerance = root.int("toleranceMinutes")
    ctx.items(root, "cases") { c ->
        ctx.case(c.str("name")) {
            val zone = TimeZone.of(c.str("zone"))
            val date = LocalDate.parse(c.str("date"))
            val place = if (c.has("lat")) GeoPoint(c.double("lat"), c.double("lon")) else null
            val day = if (place != null) SunTimes.of(date, zone, place) else SunTimes.ofZone(date, c.str("zone"))
            when (c.optStr("polar")) {
                "day" -> ctx.eq("polar", SunDay.PolarDay, day)
                "night" -> ctx.eq("polar", SunDay.PolarNight, day)
                null -> {
                    val rises = day as? SunDay.Rises
                    ctx.eq("rises", true, rises != null)
                    if (rises != null) {
                        for ((key, at) in listOf("sunrise" to rises.sunrise, "sunset" to rises.sunset)) {
                            val expected = LocalDateTime.parse(c.str(key)).let { WallTime.toInstant(it, zone) }
                            val off = (at - expected).inWholeSeconds
                            ctx.eq("$key within ${tolerance}m (${at.toLocalDateTime(zone)})", true, kotlin.math.abs(off) <= tolerance * 60L)
                        }
                    }
                }
                else -> error("unknown polar ${c.str("polar")}")
            }
        }
    }
    // Places: the table lookup and the ISO 6709 reading against hand-computed degrees (SPEC.md 6.2, 1e-6°).
    fun near(expected: Double, actual: Double?) = actual != null && kotlin.math.abs(expected - actual) <= 1e-6
    ctx.items(root, "places") { p ->
        ctx.case("place ${p.str("zone")}") {
            val found = ZoneCoordinates.of(p.str("zone"))
            val position = p.optStr("position")
            if (position == null) {
                ctx.eq("no place", null, found)
            } else {
                val read = ZoneCoordinates.iso6709(position)
                ctx.eq("iso6709 $position lat", true, near(p.double("lat"), read.latitude))
                ctx.eq("iso6709 $position lon", true, near(p.double("lon"), read.longitude))
                ctx.eq("lookup lat", true, near(p.double("lat"), found?.latitude))
                ctx.eq("lookup lon", true, near(p.double("lon"), found?.longitude))
            }
            ctx.eq("country", p.optStr("country"), ZoneCoordinates.country(p.str("zone")))
        }
    }
    // The whole table is the language-neutral one in shared/fixtures/data (no zone more, none less).
    ctx.case("zoneTable") {
        val path = root.str("zoneTable")
        val zones = Json.parseToJsonElement(data[path] ?: error("fixture data $path not provided")).jsonObject.obj("zones")
        ctx.eq("zones", zones.keys, ZoneCoordinates.zones)
        zones.forEach { (zone, row) ->
            val r = row.jsonObject
            ctx.eq("$zone country", r.str("country"), ZoneCoordinates.country(zone))
            ctx.eq("$zone position", ZoneCoordinates.iso6709(r.str("position")), ZoneCoordinates.of(zone))
        }
    }
}

private fun recovery(ctx: Ctx, root: JsonObject) {
    val planned = root.instant("plannedAt")
    ctx.case("covers-all-actions") { ctx.eq("actions", RecoveryAction.entries.toSet(), root.objs("cases").map { RecoveryAction.valueOf(it.str("action")) }.toSet()) }
    ctx.items(root, "cases") { c ->
        ctx.case(c.str("now")) { ctx.eq("action", c.str("action"), RecoveryPolicy.decide(planned, c.instant("now"), c.bool("handled")).name) }
    }
}

private fun sha1(ctx: Ctx, root: JsonObject) = ctx.items(root, "cases") { c ->
    ctx.case(c.str("name")) {
        val input = c.optStr("utf8")?.encodeToByteArray() ?: c.str("repeat").repeat(c.int("times")).encodeToByteArray()
        ctx.eq("sha1", c.str("sha1"), hex(Sha1.digest(input)))
    }
}

private fun occurrenceId(ctx: Ctx, root: JsonObject) {
    ctx.sectionCase("namespace") {
        val ns = root.obj("namespace")
        ctx.eq("derived", ns.str("uuid"), Uuids.v5(ns.str("base"), ns.str("name").encodeToByteArray()))
        ctx.eq("constant", ns.str("uuid"), OccurrenceId.NAMESPACE)
    }
    ctx.sectionCase("effectNamespace") {
        val effect = root.obj("effectNamespace")
        ctx.eq("effect derived", effect.str("uuid"), Uuids.v5(effect.str("base"), effect.str("name").encodeToByteArray()))
        ctx.eq("effect constant", effect.str("uuid"), EffectId.NAMESPACE)
    }
    ctx.items(root, "rfcExamples") { c ->
        ctx.case("rfc ${c.str("name")}") { ctx.eq("uuid", c.str("uuid"), Uuids.v5(c.str("namespace"), c.str("name").encodeToByteArray())) }
    }
    ctx.items(root, "cases") { c ->
        ctx.case(c.str("note")) {
            val version = c.long("scheduleVersion")
            val at = c.instant("plannedAt")
            val name = OccurrenceId.canonicalName(c.str("alarmId"), version, at)
            ctx.eq("name", c.str("name"), name)
            ctx.eq("nameHex", c.str("nameHex"), hex(name.encodeToByteArray()))
            ctx.eq("id", c.str("id"), OccurrenceId.of(c.str("alarmId"), version, at))
        }
    }
    ctx.items(root, "invalid") { c ->
        ctx.case("invalid ${c.str("note")}") {
            // The inputs are read first: a fixture value this runner cannot read is a failure of the case, not the refusal.
            val alarmId = c.str("alarmId"); val version = c.long("scheduleVersion"); val at = c.instant("plannedAt")
            ctx.fails("of") { OccurrenceId.of(alarmId, version, at) }
        }
    }
    ctx.items(root, "effects") { c ->
        ctx.case("effect ${c.str("type")} ${c.str("targetUserId")}") {
            ctx.eq("id", c.str("id"), EffectId.of(c.str("originActionId"), c.str("targetUserId"), ActionType.valueOf(c.str("type"))))
        }
    }
}

private fun version(o: JsonObject, zoneId: String? = null, startDate: String? = null) = versionFields(o, zoneId, startDate)()

/** Reads a plan version's fields now; the returned function builds the [ScheduleVersion], whose [ScheduleRule] checks may refuse it. */
private fun versionFields(o: JsonObject, zoneId: String? = null, startDate: String? = null): () -> ScheduleVersion {
    val version = o.long("version"); val effectiveAt = o.instant("effectiveAt")
    val localTime = minute(o.str("localTime")); val days = weekdays(o.opt("weekdays")?.jsonArray); val zone = zoneId ?: o.str("zoneId")
    val start = LocalDate.parse(startDate ?: o.str("startDate")); val end = o.optStr("endDate")?.let(LocalDate::parse)
    val enabled = o.optBool("enabled") ?: true
    return { ScheduleVersion(version, effectiveAt, ScheduleRule(localTime, days, zone, start, end, enabled)) }
}

private fun plan(ctx: Ctx, root: JsonObject) {
    planCases(ctx, root)
    // SPEC.md 3.2 query limits: a window over 366 days or reversed, a next count outside 0..100 is refused.
    ctx.items(root, "invalid") { c ->
        ctx.case("invalid ${c.str("name")}") {
            // The inputs are read first: a fixture value this runner cannot read is a failure of the case, not the refusal.
            val timeline = ScheduleTimeline(c.str("alarmId"), c.objs("versions").map { v -> version(v) }, c.optInstant("deletedAt"))
            val q = c.obj("query")
            when (q.str("kind")) {
                "plan" -> { val from = q.instant("from"); val until = q.instant("until"); ctx.rejects("plan") { OccurrencePlanner.plan(timeline, from, until) } }
                "next" -> { val after = q.instant("after"); val count = q.int("count"); ctx.rejects("next") { OccurrencePlanner.next(timeline, after, count) } }
                else -> error("unknown query kind ${q.str("kind")}")
            }
        }
    }
    // SPEC.md 3.2 규칙 검사: a one-time version with an endDate, or an endDate before startDate, cannot be built (Schedule.kt ScheduleRule).
    ctx.items(root, "invalidRules") { c ->
        ctx.case("invalidRules ${c.str("name")}") {
            // The fixture's values are read first; only building the versions and the timeline from them may be refused.
            val alarm = c.str("alarmId"); val deletedAt = c.optInstant("deletedAt")
            val builds = c.objs("versions").map { v -> versionFields(v) }
            ctx.rejects("timeline") { ScheduleTimeline(alarm, builds.map { it() }, deletedAt) }
        }
    }
}

private fun planCases(ctx: Ctx, root: JsonObject) = ctx.items(root, "cases") { c ->
    ctx.case(c.str("name")) {
        val versions = c.objs("versions").map { v -> version(v) }
        val timeline = ScheduleTimeline(c.str("alarmId"), versions, c.optInstant("deletedAt"))
        val q = c.obj("query")
        val actual = when (q.str("kind")) {
            "plan" -> OccurrencePlanner.plan(timeline, q.instant("from"), q.instant("until"))
            "next" -> OccurrencePlanner.next(timeline, q.instant("after"), q.int("count"))
            else -> error("unknown query kind ${q.str("kind")}")
        }
        val displayZones = c.opt("display")?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
        fun render(id: String, v: Long, at: String, date: String, display: Map<String, String>) = "$id v$v $at $date $display"
        val expected = c.objs("expected").map { e ->
            render(e.str("id"), e.long("scheduleVersion"), e.str("plannedAt"), e.str("localDate"),
                e.optObj("display")?.mapValues { it.value.jsonPrimitive.content }.orEmpty())
        }
        ctx.eq("occurrences", expected, actual.map { o ->
            render(o.id, o.scheduleVersion, fmt(o.plannedAt)!!, o.localDate.toString(), displayZones.associateWith { z ->
                o.plannedAt.toLocalDateTime(TimeZone.of(z)).toString().take(16)
            })
        })
        actual.forEach { o ->
            ctx.eq("verify ${o.id}", o, OccurrencePlanner.verify(timeline, o.scheduleVersion, o.plannedAt))
            ctx.eq("verify wrong version ${o.id}", null, OccurrencePlanner.verify(timeline, o.scheduleVersion + 1, o.plannedAt))
        }
    }
}

// ---- member reducer ----
private const val SELF = "11111111-1111-4111-8111-111111111111"

private fun ownState(o: JsonObject?) = if (o == null) OwnState() else OwnState(
    kind = o.optStr("kind")?.let(OwnKind::valueOf) ?: OwnKind.NONE,
    snoozeUntil = o.optInstant("snoozeUntil"),
    ownSnoozeCount = o.optInt("ownSnoozeCount") ?: 0,
    remoteSnoozeCount = o.optInt("remoteSnoozeCount") ?: 0,
    revision = o.optLong("revision") ?: 0,
    actionAt = o.optInstant("actionAt"),
    lastActionId = o.optStr("lastActionId"),
)

private fun memberEvent(e: JsonObject, occurrenceId: String, user: String, epoch: Long?): MemberEvent = when (val kind = e.str("event")) {
    "ringStarted" -> MemberEvent.RingStarted(e.str("cycleId"), e.instant("at"))
    "ringTimedOut" -> MemberEvent.RingTimedOut(e.str("cycleId"), e.instant("at"))
    "recoveryMissed" -> MemberEvent.RecoveryMissed(e.instant("at"))
    "dismissedHere" -> MemberEvent.DismissedHere(e.instant("at"))
    "localAction" -> MemberEvent.LocalAction(e.str("actionId"), ActionType.valueOf(e.str("type")),
        e.optStr("scope")?.let(ActionScope::valueOf) ?: ActionScope.SELF_DEVICES, e.instant("at"), e.optInt("snoozeMinutes"))
    "actionResult" -> MemberEvent.ActionResult(e.str("actionId"), e.bool("accepted"), e.optObj("state")?.let(::ownState), e.instant("at"))
    "serverState" -> MemberEvent.ServerState(e.str("eventId"), e.epoch("membershipEpoch", epoch), ownState(e.obj("state")), e.instant("at"))
    "effect" -> {
        val f = e.obj("effect")
        val effect = RemoteEffect(
            f.str("effectId"), f.optStr("originActionId") ?: "origin", f.optStr("occurrenceId") ?: occurrenceId,
            f.optStr("targetUserId") ?: user, ActionType.valueOf(f.str("type")), f.long("targetConsentEpoch"),
            f.epoch("membershipEpoch", epoch), f.instant("expiresAt"), f.optInstant("snoozeUntil"), f.optInt("snoozeCount"),
            f.optInt("remoteSnoozeCount"), f.optStr("ringingCycleId"),
        )
        val c = e.optObj("consent") ?: JsonObject(emptyMap())
        val consent = ReceiverConsent(c.optBool("allow") ?: true, c.optLong("epoch") ?: effect.targetConsentEpoch,
            c.optBool("pendingRevoke") ?: false, c.epoch("membershipEpoch", epoch))
        MemberEvent.EffectDelivered(e.str("eventId"), effect, consent, e.instant("at"))
    }
    "effectRevoked" -> MemberEvent.EffectRevoked(e.str("eventId"), e.str("effectId"), e.instant("at"))
    else -> error("unknown event $kind")
}

private fun checkMember(ctx: Ctx, s: MemberOccurrence, c: JsonObject) {
    val at = c.instant("at")
    if (c.has("status")) ctx.eq("status@${fmt(at)}", c.str("status"), s.status(at).name)
    if (c.has("nextRingAt")) ctx.eq("nextRingAt@${fmt(at)}", c.optStr("nextRingAt"), fmt(s.nextRingAt(at)))
    if (c.has("totalSnoozeCount")) ctx.eq("totalSnoozeCount", c.int("totalSnoozeCount"), s.totalSnoozeCount)
    if (c.has("canSnooze")) {
        val minutes = c.optInt("canSnooze")
        ctx.eq("canSnooze(${minutes ?: 5})", minutes != null, s.canSnooze(at, minutes ?: 5))
    }
    if (c.has("dismissSource")) ctx.eq("dismissSource", c.optStr("dismissSource"), s.dismissSource?.name)
    if (c.has("ownKind")) ctx.eq("ownKind", c.str("ownKind"), s.confirmed.kind.name)
    if (c.has("dismissedHere")) ctx.eq("dismissedHere", c.bool("dismissedHere"), s.dismissedHere)
    c.optObj("journal")?.forEach { (id, status) -> ctx.eq("journal $id", status.jsonPrimitive.content, s.journal.firstOrNull { it.actionId == id }?.status?.name) }
    c.optObj("effects")?.forEach { (id, applied) -> ctx.eq("effect $id applied", applied.jsonPrimitive.booleanOrNull, s.effects.firstOrNull { it.effectId == id }?.applied) }
}

private fun memberReducer(ctx: Ctx, root: JsonObject) {
    val occurrenceId = root.str("occurrenceId")
    val user = root.str("self")
    val planned = root.instant("plannedAt")
    ctx.items(root, "scenarios") { sc ->
        ctx.case(sc.str("name")) {
            val epoch = sc.optLong("membershipEpoch")
            var state = MemberOccurrence(occurrenceId, user, planned, epoch)
            sc.objs("steps").forEachIndexed { i, step ->
                val check = step.optObj("check")
                if (check != null) { checkMember(ctx, state, check); return@forEachIndexed }
                val result = MemberReducer.reduce(state, memberEvent(step, occurrenceId, user, epoch))
                state = result.state
                ctx.eq("step$i ${step.str("event")} outcome", step.str("expect"), result.outcome.name)
                if (step.has("reason")) ctx.eq("step$i reason", step.str("reason"), result.reason)
            }
        }
    }
    // Server projection (SPEC.md 4.2 serverView): the confirmed own state and the applied group effects in the order they were
    // applied, no device marks or journal — built the way the server builds a member's row for the group view and history.
    ctx.items(root, "serverView") { c ->
        ctx.case("serverView ${c.str("name")}") {
            val own = ownState(c.optObj("own"))
            val applied = c.objs("applied").mapIndexed { i, e ->
                EffectRecord("applied$i", ActionType.valueOf(e.str("type")), applied = true, rejection = null, revoked = false,
                    snoozeUntil = e.optInstant("snoozeUntil"), snoozeCount = null, remoteSnoozeCount = null, seq = i + 1L, learnedAt = e.instant("appliedAt"))
            }
            val member = MemberOccurrence(occurrenceId, user, planned, null, confirmed = own, confirmedSeq = applied.size + 1L,
                confirmedLearnedAt = own.actionAt, effects = applied, seq = applied.size + 1L)
            val views = c.objs("views")
            require(views.isNotEmpty()) { "serverView case without views" }
            views.forEach { v ->
                val now = v.instant("now")
                ctx.eq("status@${fmt(now)}", v.str("status"), member.status(now).name)
                ctx.eq("dismissSource@${fmt(now)}", v.optStr("dismissSource"), member.dismissSource?.name)
            }
        }
    }
}

// ---- reconcile ----
private fun reconcile(ctx: Ctx, root: JsonObject) {
    val alarm = root.str("alarm")
    val self = root.str("self")
    val zoneId = root.str("zoneId")
    val zone = TimeZone.of(zoneId)
    ctx.items(root, "scenarios") { sc ->
        ctx.case(sc.str("name")) {
            val versions = sc.opt("versions")?.jsonArray?.map { version(it.jsonObject, zoneId, root.str("startDate")) }
            val timeline = versions?.let { ScheduleTimeline(alarm, it, sc.optInstant("deletedAt"), sc.optInstant("ringableFrom")) }
            val ledger = sc.objs("ledger").map { e ->
                val v = e.long("version")
                val at = e.instant("plannedAt")
                val occurrence = PlannedOccurrence(OccurrenceId.of(alarm, v, at), alarm, v, at, at.toLocalDateTime(zone).date)
                val events = e.opt("events")?.jsonArray?.map { memberEvent(it.jsonObject, occurrence.id, self, null) }.orEmpty()
                val member = if (events.isEmpty()) null else MemberReducer.reduceAll(MemberOccurrence(occurrence.id, self, at, null), events).first
                LedgerEntry(occurrence, e.optBool("cancelled") ?: false, e.optBool("finalized") ?: false, member)
            }
            val pinned = sc.optBool("pinned") ?: false
            if (pinned) require(timeline == null) { "pinned scenarios have no rule" }
            sc.objs("runs").forEach { run ->
                val now = run.instant("now")
                ctx.case("now=${fmt(now)}") {
                    val clock = run.optObj("monotonicSnooze")?.entries?.associate { (key, v) ->
                        val e = ledger.single { "v${it.occurrence.scheduleVersion}@${fmt(it.occurrence.plannedAt)}" == key }
                        e.occurrence.id to MonotonicSnooze(v.jsonObject.instant("snoozeUntil"), v.jsonObject.instant("dueAt"))
                    } ?: emptyMap()
                    val decisions = if (pinned) Reconciler.reconcilePinned(ledger, now, clock)
                        else Reconciler.reconcile(timeline, ledger, now, snoozeClock = clock)
                    val actual = decisions.associate { d ->
                        "v${d.occurrence.scheduleVersion}@${fmt(d.occurrence.plannedAt)}" to "${d.action} at=${fmt(d.at)} until=${fmt(d.ringUntil)} reason=${d.cancelReason}"
                    }
                    val expected = run.obj("expected").mapValues { (_, v) ->
                        val o = v.jsonObject
                        "${o.str("action")} at=${o.optStr("at")} until=${o.optStr("until")} reason=${o.optStr("reason")}"
                    }
                    ctx.eq("decisions", expected, actual)
                }
            }
        }
    }
}

// ---- consent / fan-out ----
private fun participation(o: JsonObject, alarm: String) = Participation(
    alarmId = o.optStr("alarmId") ?: alarm,
    userId = o.str("userId"),
    optedIn = o.optBool("optedIn") ?: true,
    revision = o.optLong("revision") ?: 1,
    membershipEpoch = o.epoch("membershipEpoch", 7),
    snoozeMinutes = o.optInt("snoozeMinutes") ?: Participation.DEFAULT_SNOOZE_MINUTES,
    dismissScope = o.optStr("dismissScope")?.let(ActionScope::valueOf) ?: ActionScope.SELF_DEVICES,
    snoozeScope = o.optStr("snoozeScope")?.let(ActionScope::valueOf) ?: ActionScope.SELF_DEVICES,
    allowRemoteDismiss = o.optBool("allowRemoteDismiss") ?: false,
    allowRemoteSnooze = o.optBool("allowRemoteSnooze") ?: false,
    dismissConsentEpoch = o.optLong("dismissConsentEpoch") ?: 0,
    snoozeConsentEpoch = o.optLong("snoozeConsentEpoch") ?: 0,
)

private fun gate(o: JsonObject?) = if (o == null) ActionGate() else ActionGate(
    o.optLong("actionRevision") ?: 0, o.optInt("snoozeCount") ?: 0, o.optInt("remoteSnoozeCount") ?: 0,
    o.optObj("lastRemoteByActor")?.mapValues { Instant.parse(it.value.jsonPrimitive.content) }.orEmpty(),
)

private fun renderGate(g: ActionGate) = "rev=${g.actionRevision} total=${g.snoozeCount} remote=${g.remoteSnoozeCount} last=${g.lastRemoteByActor.mapValues { fmt(it.value) }.toList().sortedBy { it.first }}"

private fun consent(ctx: Ctx, root: JsonObject) {
    val alarm = root.str("alarm")
    ctx.items(root, "policy") { c ->
        ctx.case("policy ${c.str("name")}") {
            var p = participation(c.obj("start"), alarm)
            c.objs("ops").forEach { op ->
                val type = op.optStr("type")?.let(ActionType::valueOf)
                when (op.str("op")) {
                    "setAllow" -> p = ConsentPolicy.setAllow(p, type!!, op.bool("allow"))
                    "revoke" -> p = ConsentPolicy.revoke(p, op.arr("types").map { ActionType.valueOf(it.jsonPrimitive.content) }.toSet())
                    "setScope" -> when (val r = ConsentPolicy.setScope(p, type!!, ActionScope.valueOf(op.str("scope")), AlarmScope.valueOf(op.str("alarmScope")))) {
                        is ConsentPolicy.Result.Ok -> { ctx.eq("setScope", op.str("expect"), "OK"); p = r.participation }
                        is ConsentPolicy.Result.Rejected -> ctx.eq("setScope", op.str("expect"), r.code)
                    }
                    else -> error("unknown op ${op.str("op")}")
                }
            }
            val actual = mapOf(
                "allowRemoteDismiss" to p.allowRemoteDismiss.toString(), "dismissConsentEpoch" to p.dismissConsentEpoch.toString(), "dismissScope" to p.dismissScope.name,
                "allowRemoteSnooze" to p.allowRemoteSnooze.toString(), "snoozeConsentEpoch" to p.snoozeConsentEpoch.toString(), "snoozeScope" to p.snoozeScope.name,
                "revision" to p.revision.toString(),
            )
            c.obj("expected").forEach { (k, v) -> ctx.eq(k, v.jsonPrimitive.content, actual[k]) }
        }
    }
    ctx.items(root, "localConsent") { c ->
        ctx.case("local ${c.str("name")}") {
            var local = LocalConsent(participation(c.obj("confirmed"), alarm))
            c.objs("steps").forEachIndexed { i, step ->
                val check = step.optObj("check")
                if (check != null) {
                    check.optObj("allows")?.forEach { (t, v) -> ctx.eq("step$i allows $t", v.jsonPrimitive.booleanOrNull, local.allows(ActionType.valueOf(t))) }
                    if (check.has("pending")) ctx.eq("step$i pending", check.arr("pending").map { it.jsonPrimitive.content }.toSet(), local.pendingRevoke.map { it.name }.toSet())
                    check.optObj("receiver")?.let { r ->
                        val actual = local.receiver(ActionType.valueOf(r.str("type")))
                        ctx.eq("step$i receiver", "${r.bool("allow")} ${r.long("epoch")} ${r.bool("pendingRevoke")}", "${actual.allow} ${actual.epoch} ${actual.pendingRevoke}")
                    }
                    check.optLong("revision")?.let { ctx.eq("step$i revision", it, local.confirmed.revision) }
                    return@forEachIndexed
                }
                // `expect: "ERROR"`: the operation refuses (an answer for another row) and the copy stays as it was.
                val error = step.optStr("expect") == "ERROR"
                when (step.str("op")) {
                    "revokeLocally" -> local = local.revokeLocally(step.arr("types").map { ActionType.valueOf(it.jsonPrimitive.content) }.toSet())
                    "applyServer" -> {
                        val server = participation(step.obj("server"), alarm)
                        if (error) ctx.fails("step$i applyServer") { local.applyServer(server) } else {
                            val (next, outcome) = local.applyServer(server)
                            local = next
                            ctx.eq("step$i outcome", step.str("expect"), outcome.name)
                        }
                    }
                    "revokeSettled" -> {
                        val types = actionTypes(step.arr("types")); val answer = participation(step.obj("answer"), alarm)
                        if (error) ctx.fails("step$i revokeSettled") { local.revokeSettled(types, answer) } else local = local.revokeSettled(types, answer)
                    }
                    "revokeDropped" -> local = local.revokeDropped(actionTypes(step.arr("types")))
                    else -> error("unknown op ${step.str("op")}")
                }
            }
        }
    }
    val planned = root.instant("plannedAt")
    val occurrence = PlannedOccurrence(OccurrenceId.of(alarm, 1, planned), alarm, 1, planned, planned.toLocalDateTime(TimeZone.UTC).date)
    val actionId = root.str("actionId")
    ctx.items(root, "fanOut") { c ->
        ctx.case("fanOut ${c.str("name")}") {
            val a = c.obj("actor")
            val actorId = a.str("userId")
            val actor = FanOutPlanner.Actor(actorId, participation(JsonObject(a.obj("participation") + ("userId" to JsonPrimitive(actorId))), alarm),
                a.optBool("membershipActive") ?: true, a.optBool("shareResponse") ?: false)
            val r = c.obj("request")
            val request = OwnActionRequest(actionId, ActionType.valueOf(r.str("type")), ActionScope.valueOf(r.str("requestedScope")), 0, r.instant("clientActionAt"))
            val candidates = c.objs("candidates").map { k ->
                FanOutPlanner.Candidate(
                    participation(k.obj("participation"), alarm), k.optBool("membershipActive") ?: true, k.epoch("currentMembershipEpoch", 7),
                    ownState(k.optObj("own")), gate(k.optObj("gate")),
                    k.optObj("ringing")?.let { FanOutPlanner.RingingEvidence(it.instant("reportedAt"), it.bool("ringing"), it.str("cycleId")) },
                )
            }
            val plan = FanOutPlanner.plan(actor, AlarmScope.valueOf(c.str("alarmScope")), occurrence, request, c.instant("serverReceivedAt"), candidates)
            val e = c.obj("expected")
            ctx.eq("noFanOut", e.optStr("noFanOut"), plan.noFanOut)
            ctx.eq("effects", e.objs("effects").map { x ->
                "${x.str("targetUserId")} ${x.str("type")} epoch=${x.long("targetConsentEpoch")} m=${x.optLong("membershipEpoch")} exp=${x.str("expiresAt")} " +
                    "until=${x.optStr("snoozeUntil")} sc=${x.optInt("snoozeCount")} rsc=${x.optInt("remoteSnoozeCount")} cyc=${x.optStr("ringingCycleId")} actor=${x.optStr("visibleActorId")}"
            }, plan.effects.map { x ->
                "${x.targetUserId} ${x.type} epoch=${x.targetConsentEpoch} m=${x.membershipEpoch} exp=${fmt(x.expiresAt)} " +
                    "until=${fmt(x.snoozeUntil)} sc=${x.snoozeCount} rsc=${x.remoteSnoozeCount} cyc=${x.ringingCycleId} actor=${x.visibleActorId}"
            })
            plan.effects.forEach { x -> ctx.eq("effectId ${x.targetUserId}", EffectId.of(actionId, x.targetUserId, x.type), x.effectId) }
            ctx.eq("skipped", e.obj("skipped").mapValues { it.value.jsonPrimitive.content }, plan.skipped.mapValues { it.value.name })
            ctx.eq("gates", e.obj("gates").mapValues { renderGate(gate(it.value.jsonObject)) }, plan.gates.mapValues { renderGate(it.value) })
        }
    }
    ctx.itemsIndexed(root, "visibility") { i, c ->
        ctx.case("visibility $i") {
            val view = ResponseVisibility.project(c.str("viewer"), ResponseVisibility.MemberResponse(c.str("member"), MemberStatus.valueOf(c.str("status")),
                c.optStr("source")?.let(ResponseVisibility.Source::valueOf)), c.bool("shareResponse"))
            val x = c.obj("expected")
            ctx.eq("view", "${x.bool("visible")} ${x.optStr("status")} ${x.optStr("source")}", "${view.visible} ${view.status?.name} ${view.source?.name}")
        }
    }
    ctx.items(root, "groupView") { c ->
        ctx.case("groupView ${c.str("name")}") {
            val rows = c.objs("rows").map { r ->
                ResponseVisibility.GroupRow(r.str("userId"), r.bool("shareResponse"), MemberStatus.valueOf(r.str("status")),
                    r.optStr("source")?.let(ResponseVisibility.Source::valueOf), r.optInstant("respondedAt"))
            }
            val view = ResponseVisibility.groupView(c.str("viewer"), rows)
            val x = c.obj("expected")
            ctx.eq("rows", x.arr("rows").map { it.jsonPrimitive.content }, view.rows.map { "${it.userId} ${it.status.name} ${it.source?.name} ${fmt(it.respondedAt)}" })
            ctx.eq("hiddenCount", x.int("hiddenCount"), view.hiddenCount)
            ctx.eq("publicUpdatedAt", x.optStr("publicUpdatedAt"), fmt(view.publicUpdatedAt))
        }
    }
}

private fun actionTypes(a: JsonArray) = a.map { ActionType.valueOf(it.jsonPrimitive.content) }.toSet()
private fun typeNames(types: Set<ActionType>) = types.map { it.name }.sorted()

private fun reconsent(ctx: Ctx, root: JsonObject) {
    val alarm = root.str("alarm")
    val user = root.str("user")
    fun part(o: JsonObject) = participation(JsonObject(mapOf("userId" to JsonPrimitive(user)) + o), alarm)
    fun render(b: ReconsentCas.Base) = when (b) {
        is ReconsentCas.Base.Use -> "USE" to b.participation
        is ReconsentCas.Base.Rejected -> "REJECTED" to b.server
    }
    ctx.items(root, "base") { c ->
        ctx.case("base ${c.str("name")}") {
            val confirmed = part(c.obj("confirmed"))
            val revoked = actionTypes(c.arr("revoked"))
            val response = c.optObj("response")?.let(::part)
            val x = c.obj("expected")
            if (x.optBool("error") == true) {
                ctx.fails("base") { ReconsentCas.base(confirmed, revoked, response) }
                return@case
            }
            ctx.eq("turnedOff", x.arr("turnedOff").map { it.jsonPrimitive.content }.sorted(), typeNames(ReconsentCas.turnedOff(confirmed, revoked)))
            ctx.eq("expectedRevision", x.long("expectedRevision"), ReconsentCas.expectedRevision(confirmed, revoked))
            val (kind, p) = render(ReconsentCas.base(confirmed, revoked, response))
            ctx.eq("decision", "${x.str("decision")} ${x.long("revision")}", "$kind ${p.revision}")
        }
    }
    // The server side is simulated with the same ConsentPolicy the server uses, so the revision arithmetic is tied to it.
    ctx.items(root, "simulated") { c ->
        ctx.case("simulated ${c.str("name")}") {
            val confirmed = part(c.obj("confirmed"))
            var server = confirmed
            c.objs("otherWrites").forEach { op ->
                server = when (op.str("op")) {
                    "setAllow" -> ConsentPolicy.setAllow(server, ActionType.valueOf(op.str("type")), op.bool("allow"))
                    "bump" -> server.copy(revision = server.revision + 1)
                    else -> error("unknown write ${op.str("op")}")
                }
            }
            val revoked = actionTypes(c.arr("revoked"))
            val (kind, p) = render(ReconsentCas.base(confirmed, revoked, ConsentPolicy.revoke(server, revoked)))
            val x = c.obj("expected")
            ctx.eq("result", "${x.str("decision")} rev=${x.long("revision")} d=${x.long("dismissConsentEpoch")} s=${x.long("snoozeConsentEpoch")}",
                "$kind rev=${p.revision} d=${p.dismissConsentEpoch} s=${p.snoozeConsentEpoch}")
        }
    }
    ctx.items(root, "local") { c ->
        ctx.case("local ${c.str("name")}") {
            var local = LocalConsent(part(c.obj("confirmed")))
            c.objs("steps").forEachIndexed { i, step ->
                val check = step.optObj("check")
                if (check != null) {
                    check.optObj("allows")?.forEach { (t, v) -> ctx.eq("step$i allows $t", v.jsonPrimitive.booleanOrNull, local.allows(ActionType.valueOf(t))) }
                    if (check.has("pendingRevoke")) ctx.eq("step$i pendingRevoke", check.arr("pendingRevoke").map { it.jsonPrimitive.content }.sorted(), typeNames(local.pendingRevoke))
                    if (check.has("pendingGrant")) ctx.eq("step$i pendingGrant", check.opt("pendingGrant")?.jsonArray?.map { it.jsonPrimitive.content }?.sorted(),
                        local.pendingGrant?.types?.let(::typeNames))
                    check.optLong("grantBase")?.let { ctx.eq("step$i grantBase", it, local.pendingGrant?.baseRevision) }
                    if (check.has("baseAllowed")) ctx.eq("step$i baseAllowed", check.arr("baseAllowed").map { it.jsonPrimitive.content }.sorted(), local.pendingGrant?.baseAllowed?.let(::typeNames))
                    if (check.has("revokedSince")) ctx.eq("step$i revokedSince", check.arr("revokedSince").map { it.jsonPrimitive.content }.sorted(), local.pendingGrant?.revokedSince?.let(::typeNames))
                    check.optStr("source")?.let { ctx.eq("step$i source", it, local.source.name) }
                    if (check.has("unmet")) ctx.eq("step$i unmet", check.arr("unmet").map { it.jsonPrimitive.content }.sorted(), typeNames(local.unmet))
                    check.optLong("revision")?.let { ctx.eq("step$i revision", it, local.confirmed.revision) }
                    check.optLong("dismissConsentEpoch")?.let { ctx.eq("step$i dismissConsentEpoch", it, local.confirmed.dismissConsentEpoch) }
                    check.optObj("receiver")?.let { r ->
                        val actual = local.receiver(ActionType.valueOf(r.str("type")))
                        ctx.eq("step$i receiver", "${r.bool("allow")} ${r.long("epoch")} ${r.bool("pendingRevoke")}", "${actual.allow} ${actual.epoch} ${actual.pendingRevoke}")
                    }
                    return@forEachIndexed
                }
                when (step.str("op")) {
                    "revokeLocally" -> local = local.revokeLocally(actionTypes(step.arr("types")))
                    "revokeSettled" -> local = local.revokeSettled(actionTypes(step.arr("types")), part(step.obj("answer")))
                    "revokeDropped" -> local = local.revokeDropped(actionTypes(step.arr("types")))
                    "grantLocally" -> actionTypes(step.arr("types")).let { types ->
                        // The types are read before the call: an unknown name is the fixture's error, not the refusal.
                        if (step.optStr("expect") == "ERROR") ctx.fails("step$i grantLocally") { local.grantLocally(types) } else local = local.grantLocally(types)
                    }
                    "applyServer" -> {
                        val (next, outcome) = local.applyServer(part(step.obj("server")))
                        local = next
                        ctx.eq("step$i outcome", step.str("expect"), outcome.name)
                    }
                    "base" -> {
                        val response = step.optObj("response")?.let(::part)
                        val actual = runCatching { render(local.reconsentBase(response)) }
                            .fold({ (kind, p) -> "$kind ${p.revision}" }, { "ERROR" })
                        ctx.eq("step$i base", step.str("expect"), actual)
                    }
                    "accept" -> part(step.obj("response")).let { r ->
                        if (step.optStr("expect") == "ERROR") ctx.fails("step$i accept") { local.acceptGrant(r) } else local = local.acceptGrant(r)
                    }
                    "reject" -> part(step.obj("server")).let { r ->
                        if (step.optStr("expect") == "ERROR") ctx.fails("step$i reject") { local.rejectGrant(r) } else local = local.rejectGrant(r)
                    }
                    "clearUnmet" -> local = local.clearUnmet()
                    else -> error("unknown op ${step.str("op")}")
                }
            }
        }
    }
    ctx.items(root, "adopt") { c ->
        ctx.case("adopt ${c.str("name")}") {
            val server = part(c.obj("server"))
            val pending = actionTypes(c.arr("pendingGrant"))
            val a = when (c.str("result")) {
                "ACCEPTED" -> ReconsentCas.accepted(server, pending)
                "REJECTED" -> ReconsentCas.adopt(server, pending)
                else -> error("unknown result ${c.str("result")}")
            }
            val x = c.obj("expected")
            ctx.eq("source", x.str("source"), a.source.name)
            ctx.eq("unmet", x.arr("unmet").map { it.jsonPrimitive.content }.sorted(), typeNames(a.unmet))
            ctx.eq("dismiss", "${x.bool("allowRemoteDismiss")} ${x.long("dismissConsentEpoch")} ${x.str("dismissScope")} rev=${x.long("revision")}",
                "${a.participation.allowRemoteDismiss} ${a.participation.dismissConsentEpoch} ${a.participation.dismissScope.name} rev=${a.participation.revision}")
        }
    }
}

private fun sound(ctx: Ctx, root: JsonObject) {
    ctx.sectionCase("constants") {
        val k = root.obj("constants")
        ctx.eq("default", k.str("default"), AlarmSound.DEFAULT)
        ctx.eq("fallback", k.str("fallback"), AlarmSound.FALLBACK)
        ctx.eq("systemDefault", k.str("systemDefault"), AlarmSound.SYSTEM_DEFAULT)
        ctx.eq("bundled", k.arr("bundled").map { it.jsonPrimitive.content }, AlarmSound.BUNDLED)
    }
    ctx.items(root, "ids") { c ->
        ctx.case("id '${c.str("id")}'") {
            ctx.eq("known", c.bool("known"), AlarmSound.isKnown(c.str("id")))
            ctx.eq("wellFormed", c.bool("wellFormed"), AlarmSound.isWellFormed(c.str("id")))
        }
    }
    ctx.items(root, "resolve") { c ->
        ctx.case("resolve ${c.str("id")} system=${c.bool("hasSystemAlarmSound")}") {
            val plays = when (val p = AlarmSound.resolve(c.str("id"), c.bool("hasSystemAlarmSound"))) {
                AlarmSound.Playable.System -> "SYSTEM"
                is AlarmSound.Playable.Bundled -> p.id
            }
            ctx.eq("plays", c.str("plays"), plays)
        }
    }
    ctx.items(root, "resourcePath") { c -> ctx.case("resourcePath ${c.str("id")}") { ctx.eq("path", c.str("path"), AlarmSound.resourcePath(c.str("id"))) } }
}

private fun succession(ctx: Ctx, root: JsonObject) {
    val now = root.instant("now")
    ctx.case("inactiveAfter") { ctx.eq("inactiveAfter", root.int("inactiveAfterDays").days, OwnershipSuccession.INACTIVE_AFTER) }
    ctx.items(root, "cases") { c ->
        ctx.case(c.str("name")) {
            val candidates = c.objs("candidates").map { k ->
                OwnershipSuccession.Candidate(k.str("userId"), k.str("role") == "ADMIN", k.instant("joinedAt"), k.optInstant("lastActiveAt"), k.optBool("leaving") ?: false)
            }
            ctx.eq("successor", c.optStr("expected"), OwnershipSuccession.pick(candidates, now))
        }
    }
}

private fun consentMatrix(ctx: Ctx, root: JsonObject) {
    val alarm = root.str("alarm")
    val actorId = root.str("actor")
    val targetId = root.str("target")
    val planned = root.instant("plannedAt")
    val occurrence = PlannedOccurrence(OccurrenceId.of(alarm, 1, planned), alarm, 1, planned, planned.toLocalDateTime(TimeZone.UTC).date)
    ctx.itemsIndexed(root, "cases") { i, c ->
        val type = ActionType.valueOf(c.str("type"))
        ctx.case("$i ${c.str("type")} actor=${c.str("actor")} req=${c.str("requested")} rd=${c.bool("recipientAllowDismiss")} rs=${c.bool("recipientAllowSnooze")} share=${c.bool("shareResponse")}") {
            val allow = c.bool("actorAllow")
            val scope = ActionScope.valueOf(c.str("actorScope"))
            val actorParticipation = if (type == ActionType.DISMISS) Participation(alarm, actorId, true, 1, 7, allowRemoteDismiss = allow, dismissScope = scope)
                else Participation(alarm, actorId, true, 1, 7, allowRemoteSnooze = allow, snoozeScope = scope)
            val target = Participation(alarm, targetId, true, 1, 7, allowRemoteDismiss = c.bool("recipientAllowDismiss"),
                allowRemoteSnooze = c.bool("recipientAllowSnooze"), dismissConsentEpoch = 1, snoozeConsentEpoch = 1)
            val plan = FanOutPlanner.plan(
                FanOutPlanner.Actor(actorId, actorParticipation, true, c.bool("shareResponse")), AlarmScope.GROUP, occurrence,
                OwnActionRequest("0f8fad5b-d9cb-469f-a165-70867728950e", type, ActionScope.valueOf(c.str("requested")), 0, root.instant("clientActionAt")),
                root.instant("serverReceivedAt"),
                listOf(FanOutPlanner.Candidate(target, true, 7, OwnState(), ActionGate(), FanOutPlanner.RingingEvidence(root.instant("ringingReportedAt"), true, "c1"))),
            )
            ctx.eq("noFanOut", c.optStr("noFanOut"), plan.noFanOut)
            ctx.eq("targeted", c.bool("targeted"), plan.effects.any { it.targetUserId == targetId && it.type == type })
            ctx.eq("skipped", c.optStr("skipped"), plan.skipped[targetId]?.name)
            ctx.eq("visibleActorId", c.optStr("visibleActorId"), plan.effects.firstOrNull()?.visibleActorId)
        }
    }
}

// ---- snooze gate ----
private fun snoozeGate(ctx: Ctx, root: JsonObject) {
    val actor = root.str("actor")
    val planned = root.instant("plannedAt")
    val now = planned
    ctx.items(root, "matrix") { c ->
        ctx.case("own=${c.int("ownSnoozeCount")} remote=${c.int("remoteSnoozeCount")}") {
            val g = ActionGate(snoozeCount = c.int("ownSnoozeCount") + c.int("remoteSnoozeCount"), remoteSnoozeCount = c.int("remoteSnoozeCount"))
            ctx.eq("remoteSkip", c.optStr("remoteSkip"), MemberActionGate.remoteSkip(g, actor, now)?.name)
            ctx.eq("ownAllowed", c.bool("ownAllowed"), g.snoozeCount < MemberActionGate.MAX_TOTAL_SNOOZES)
        }
    }
    ctx.itemsIndexed(root, "cooldown") { i, c ->
        ctx.case("cooldown $i") {
            ctx.eq("skip", c.optStr("expect"), MemberActionGate.remoteSkip(gate(JsonObject(mapOf("lastRemoteByActor" to c.obj("lastRemoteByActor")))), actor, c.instant("now"))?.name)
        }
    }
    val occurrence = PlannedOccurrence(OccurrenceId.of("7c9e6679-7425-40de-944b-e07fc1f90ae7", 1, planned), "7c9e6679-7425-40de-944b-e07fc1f90ae7", 1, planned,
        planned.toLocalDateTime(TimeZone.UTC).date)
    ctx.items(root, "ownActions") { c ->
        ctx.case(c.str("name")) {
            val r = c.obj("request")
            val request = OwnActionRequest(r.str("actionId"), ActionType.valueOf(r.str("type")), ActionScope.SELF_DEVICES, r.long("baseMemberRevision"),
                r.instant("clientActionAt"), r.optInstant("snoozeUntil"))
            val result = ServerMemberReducer.acceptOwn(ownState(c.optObj("own")), gate(c.optObj("gate")), request, occurrence, c.instant("now"))
            val e = c.obj("expected")
            val (kind, code, own, g) = when (result) {
                is ServerMemberReducer.Result.Accepted -> listOf("ACCEPTED", null, result.own, result.gate)
                is ServerMemberReducer.Result.AlreadyDismissed -> listOf("ALREADY_DISMISSED", null, result.own, null)
                is ServerMemberReducer.Result.Conflict -> listOf("CONFLICT", result.code, result.own, null)
                is ServerMemberReducer.Result.Rejected -> listOf("REJECTED", result.code, null, null)
            }
            ctx.eq("result", e.str("result"), kind)
            if (e.has("code")) ctx.eq("code", e.str("code"), code)
            e.optObj("own")?.forEach { (k, v) ->
                val s = own as OwnState
                val actual = when (k) {
                    "kind" -> s.kind.name; "snoozeUntil" -> fmt(s.snoozeUntil); "ownSnoozeCount" -> s.ownSnoozeCount.toString()
                    "remoteSnoozeCount" -> s.remoteSnoozeCount.toString(); "revision" -> s.revision.toString(); "lastActionId" -> s.lastActionId
                    else -> error("unknown own field $k")
                }
                ctx.eq("own.$k", (v as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content, actual)
            }
            e.optObj("gate")?.let { x ->
                val actual = g as ActionGate
                ctx.eq("gate", "${x.long("actionRevision")} ${x.int("snoozeCount")} ${x.int("remoteSnoozeCount")}",
                    "${actual.actionRevision} ${actual.snoozeCount} ${actual.remoteSnoozeCount}")
            }
        }
    }
}

// ---- revision ----
private fun revision(ctx: Ctx, root: JsonObject) {
    val alarm = root.str("alarm")
    ctx.itemsIndexed(root, "guard") { i, c -> ctx.case("guard $i") { ctx.eq("decision", c.str("expect"), RevisionGuard.decide(c.optLong("current"), c.long("incoming")).name) } }
    ctx.itemsIndexed(root, "epochs") { i, c -> ctx.case("epoch $i") { ctx.eq("check", c.str("expect"), Epochs.check(c.optLong("current"), c.optLong("incoming")).name) } }
    fun definition(op: JsonObject) = AlarmDefinition(alarm, AlarmScope.GROUP, null, "99999999-9999-4999-8999-999999999999", "rev${op.long("revision")}", op.long("revision"),
        ScheduleVersion(op.long("scheduleVersion"), op.instant("effectiveAt"), ScheduleRule(minute(op.str("localTime")), WeekdaySet.EVERY_DAY, "Asia/Seoul", LocalDate(2026, 10, 1))))
    ctx.items(root, "alarmSequences") { sc ->
        ctx.case(sc.str("name")) {
            var record: AlarmRecord? = null
            sc.objs("steps").forEachIndexed { i, step ->
                val check = step.optObj("check")
                if (check != null) {
                    val r = record!!
                    ctx.eq("step$i revision", check.long("revision"), r.revision)
                    ctx.eq("step$i versions", check.arr("versions").map { it.decimal("versions") }, r.versions.map { it.version })
                    ctx.eq("step$i tombstoned", check.bool("tombstoned"), r.isTombstoned)
                    if (check.has("title")) ctx.eq("step$i title", check.str("title"), r.definition?.title)
                    if (check.has("deletedAt")) ctx.eq("step$i deletedAt", check.str("deletedAt"), fmt(r.deletedAt))
                    return@forEachIndexed
                }
                val result = when (step.str("op")) {
                    "upsert" -> AlarmAggregateReducer.upsert(record, step.str("eventId"), definition(step))
                    "delete" -> AlarmAggregateReducer.delete(record, step.str("eventId"), step.long("revision"), step.instant("deletedAt"), alarm)
                    else -> error("unknown op ${step.str("op")}")
                }
                record = result.record
                ctx.eq("step$i outcome", step.str("expect"), result.outcome.name)
                if (step.has("reason")) ctx.eq("step$i reason", step.str("reason"), result.reason)
            }
        }
    }
    val prune = root.obj("prune")
    val pruneVersions = prune.objs("versions").map { v ->
        ScheduleVersion(v.long("scheduleVersion"), v.instant("effectiveAt"), ScheduleRule(LocalTime(7, 0), WeekdaySet.EVERY_DAY, "Asia/Seoul", LocalDate(2026, 10, 1)))
    }
    ctx.items(prune, "cases", section = "prune") { c ->
        ctx.case("prune ${c.str("retainAfter")}") {
            val pruned = AlarmAggregateReducer.prune(AlarmRecord(alarm, null, pruneVersions, 3), c.instant("retainAfter"))
            ctx.eq("versions", c.arr("expect").map { it.decimal("expect") }, pruned.versions.map { it.version })
        }
    }
    val edits = root.obj("edits")
    ctx.sectionCase("edits") {
        val s = edits.obj("start")
        fun rule(time: String) = ScheduleRule(minute(time), WeekdaySet.EVERY_DAY, "Asia/Seoul", LocalDate(2026, 10, 1))
        var current = AlarmDefinition(alarm, AlarmScope.PERSONAL, SELF, null, s.str("title"), s.long("revision"),
            ScheduleVersion(s.long("scheduleVersion"), s.instant("effectiveAt"), rule(s.str("localTime"))))
        edits.objs("steps").forEachIndexed { i, step ->
            // The inputs are read first: a fixture value this runner cannot read is a failure, not a refusal.
            val base = step.long("baseRevision")
            val at = step.instant("acceptedAt")
            val apply: () -> EditResult = when (val op = step.str("op")) {
                "edit" -> { val title = step.str("title"); val r = rule(step.str("localTime")); { AlarmEditor.edit(current, base, title, r, at) } }
                "delete" -> { { AlarmEditor.delete(current, base, at) } }
                else -> error("unknown op $op")
            }
            // SPEC.md 5.1: a title outside 1..80 code points is refused, and the alarm stays as it was.
            if (step.str("expect") == "ERROR") {
                ctx.rejects("step$i refused") { apply() }
                return@forEachIndexed
            }
            val result = apply()
            when (result) {
                is EditResult.Accepted -> {
                    ctx.eq("step$i result", step.str("expect"), "ACCEPTED")
                    current = result.definition
                    ctx.eq("step$i revision", step.long("revision"), current.revision)
                    ctx.eq("step$i scheduleVersion", step.long("scheduleVersion"), current.scheduleVersion)
                    if (step.has("effectiveAt")) ctx.eq("step$i effectiveAt", step.str("effectiveAt"), fmt(current.effectiveAt))
                    if (step.has("newScheduleVersion")) ctx.eq("step$i newScheduleVersion", step.bool("newScheduleVersion"), result.newScheduleVersion)
                    if (step.has("deletedAt")) ctx.eq("step$i deletedAt", step.str("deletedAt"), fmt(current.deletedAt))
                }
                is EditResult.Conflict -> {
                    ctx.eq("step$i result", step.str("expect"), "CONFLICT")
                    ctx.eq("step$i currentRevision", step.long("currentRevision"), result.currentRevision)
                }
                EditResult.Gone -> ctx.eq("step$i result", step.str("expect"), "GONE")
            }
        }
    }
    ctx.itemsIndexed(root, "receipts") { i, c ->
        ctx.case("receipt $i") {
            val existing = c.optObj("existing")?.let { Receipts.Receipt(it.str("key"), it.str("requestHash"), it.str("result")) }
            val actual = when (val r = Receipts.check(existing, c.str("requestHash"))) {
                Receipts.Check.New -> "NEW"
                Receipts.Check.Conflict -> "CONFLICT"
                is Receipts.Check.Replay -> "REPLAY ${r.result}"
            }
            ctx.eq("check", listOfNotNull(c.str("expect"), c.optStr("result")).joinToString(" "), actual)
        }
    }
}

// ---- protocol ----
private fun protocol(ctx: Ctx, root: JsonObject) {
    val json = ProtocolJson.strict
    val forward = root.obj("forwardCompat")
    ctx.sectionCase("forwardCompat", "forward-compat") {
        val base = ProtocolCodec.decodeForClient(forward.str("base")) as ProtocolCodec.ClientDecode.Ok
        val extended = ProtocolCodec.decodeForClient(forward.str("withUnknownFields"))
        ctx.eq("unknown fields ignored by client", base.payload, (extended as? ProtocolCodec.ClientDecode.Ok)?.payload)
        ctx.eq("envelope ignoring payload text", base.envelope, (extended as? ProtocolCodec.ClientDecode.Ok)?.envelope?.copy(payload = base.envelope.payload))
        val withUnknownFields = forward.str("withUnknownFields")
        ctx.fails("strict envelope decode rejects unknown fields") { ProtocolJson.strict.decodeFromString(Envelope.serializer(), withUnknownFields) }
        val fcm = ProtocolCodec.decodeFcmForClient(forward.obj("fcmWithUnknownKey").mapValues { it.value.jsonPrimitive.content })
        ctx.eq("fcm unknown key ignored", base.envelope, (fcm as? ProtocolCodec.ClientDecode.Ok)?.envelope)
        ctx.eq("newer schema", ProtocolCodec.ClientDecode.Unsupported("aaaaaaaa-0000-4000-8000-000000000009", "SCHEMA_VERSION"), ProtocolCodec.decodeForClient(forward.str("newerSchema")))
        ctx.eq("unknown type in same schema", ProtocolCodec.ClientDecode.Failed("aaaaaaaa-0000-4000-8000-000000000009", "MALFORMED"), ProtocolCodec.decodeForClient(forward.str("unknownTypeSameSchema")))
        // SPEC.md 6.3: an array and text that is not JSON (a missing key fails the case).
        for (key in listOf("notAnObject", "notJson")) {
            ctx.eq(key, ProtocolCodec.ClientDecode.Failed(null, "NOT_JSON_OBJECT"), ProtocolCodec.decodeForClient(forward.str(key)))
        }
    }
    ctx.items(root, "golden") { g ->
        ctx.case(g.str("name")) {
            val wire = g.str("wire")
            val envelope = ProtocolCodec.decodeEnvelope(wire)
            ctx.eq("re-encoded wire", wire, ProtocolCodec.encodeEnvelope(envelope))
            val payload = ProtocolCodec.decodePayload(envelope)
            ctx.eq("payload re-encoded", envelope.payload, ProtocolCodec.encodePayload(payload))
            val data = ProtocolCodec.toFcmData(envelope)
            ctx.eq("fcm data", g.obj("fcmData").mapValues { it.value.jsonPrimitive.content }, data)
            ctx.eq("fcm bytes", g.int("fcmBytes"), PayloadBudget.measure(data))
            ctx.eq("fcm round trip", envelope, ProtocolCodec.fromFcmData(data))
            ctx.eq("fits", true, PayloadBudget.fits(data))
            when (payload) {
                is AlarmUpsert -> {
                    val definition = payload.definition.toDomain()
                    ctx.eq("definition round trip", payload.definition, AlarmDefinitionDto.from(definition))
                    payload.participation?.let { ctx.eq("participation round trip", it, ParticipationDto.from(it.toDomain())) }
                    payload.ownStates.forEach { ctx.eq("own round trip", it, OwnStateDto.from(it.occurrenceId, it.toDomain())) }
                    payload.effects.forEach { ctx.eq("effect target", envelope.targetUserId, it.toDomain(envelope.targetUserId, envelope.membershipEpoch).targetUserId) }
                }
                is StopOccurrence -> {
                    ctx.eq("compact command", true, PayloadBudget.measure(data) <= PayloadBudget.COMPACT_COMMAND_TARGET_BYTES)
                    ctx.eq("type", MessageType.STOP_OCCURRENCE, envelope.type)
                }
                else -> Unit
            }
        }
    }
    ctx.sectionCase("oversize", "oversize-downgrades-to-fetch-hint") {
        val o = root.obj("oversize")
        val envelope = ProtocolCodec.decodeEnvelope(o.str("wire"))
        val delivery = PayloadBudget.forRecipient(envelope, o.long("cursor"))
        val hint = delivery as? PayloadBudget.Delivery.Hint ?: error("expected hint, got $delivery")
        ctx.eq("original bytes", o.int("fcmBytes"), hint.originalBytes)
        ctx.eq("hint data", ProtocolCodec.toFcmData(ProtocolCodec.decodeEnvelope(o.str("hintWire"))), hint.data)
        ctx.eq("hint bytes", o.int("hintBytes"), hint.bytes)
        ctx.eq("command downgraded", false, hint.commandDowngraded)
    }
    ctx.items(root, "sizeBoundary") { b ->
        ctx.case("size ${b.str("label")} ${b.int("count")}${b.str("suffix")}") {
            val data = mapOf("k" to b.str("char").repeat(b.int("count")) + b.str("suffix"))
            ctx.eq("bytes", b.int("bytes"), PayloadBudget.measure(data))
            ctx.eq("fits", b.bool("fits"), PayloadBudget.fits(data))
        }
    }
    val decimal = root.obj("decimal")
    ctx.section("decimal") {
        decimal.arr("valid").forEach { v ->
            val text = v.jsonPrimitive.content
            ctx.case("decimal ok $text") { ctx.eq("round trip", "\"$text\"", json.encodeToString(DecimalLongSerializer, json.decodeFromString(DecimalLongSerializer, "\"$text\""))) }
        }
        decimal.arr("invalid").forEach { v ->
            val text = v.jsonPrimitive.content
            ctx.case("decimal bad '$text'") { ctx.fails("decode") { json.decodeFromString(DecimalLongSerializer, "\"$text\"") } }
        }
    }
    val validator = root.obj("validator")
    val base = validator.obj("base")
    val baseCtx = validator.obj("ctx")
    ctx.items(validator, "cases", section = "validator") { c ->
        ctx.case("validate ${c.str("name")}") {
            val mutated = (base + c.optObj("set").orEmpty()).filterKeys { it !in (c.opt("remove")?.jsonArray?.map { k -> k.jsonPrimitive.content }.orEmpty()) }
            val envelope = ProtocolJson.tolerant.decodeFromJsonElement(Envelope.serializer(), JsonObject(mutated))
            val ctxObj = JsonObject(baseCtx + c.optObj("ctx").orEmpty())
            val receiver = ReceiverContext(ctxObj.str("userId"), ctxObj.str("deviceId"), ctxObj.long("sessionEpoch"),
                ctxObj.obj("membershipEpochs").mapValues { it.value.decimal("membershipEpochs") })
            val verdict = EnvelopeValidator.validate(envelope, receiver, c.instant("now"))
            ctx.eq("verdict", "${c.optStr("expect")} ${c.optStr("reason")}", "${verdict.ack?.name} ${verdict.reason}")
        }
    }
    ctx.items(root, "priority") { c ->
        ctx.case("priority ${c.str("type")} ${c.bool("ringing")}") {
            ctx.eq("priority", c.str("expect"), ProtocolCodec.priority(MessageType.valueOf(c.str("type")), c.bool("ringing")).name)
        }
    }
    val requests = root.obj("actionRequests")
    ctx.section("actionRequests") {
        requests.arr("valid").forEach { r ->
            ctx.case("request ok") { json.decodeFromString(OccurrenceActionRequest.serializer(), r.jsonPrimitive.content).also { ctx.eq("type", ActionType.SNOOZE, it.type) } }
        }
        requests.arr("invalid").forEachIndexed { i, r ->
            ctx.case("request rejected $i") {
                val text = r.jsonPrimitive.content
                ctx.fails("strict decode") { json.decodeFromString(OccurrenceActionRequest.serializer(), text) }
            }
        }
        ctx.case("smuggled target list only passes a tolerant decoder") {
            // Server request decoding must use strict: the tolerant decoder would silently drop targetUserIds.
            val smuggled = requests.arr("invalid")[0].jsonPrimitive.content
            ctx.eq("tolerant drops it", ActionType.SNOOZE, ProtocolJson.tolerant.decodeFromString(OccurrenceActionRequest.serializer(), smuggled).type)
            ctx.fails("strict rejects it") { ProtocolJson.strict.decodeFromString(OccurrenceActionRequest.serializer(), smuggled) }
        }
    }
    ctx.items(root, "instants") { c ->
        ctx.case("instant ${c.str("in")}") { ctx.eq("format", c.str("out"), UtcInstantSerializer.format(Instant.parse(c.str("in")))) }
    }
}

private fun JsonObject?.orEmpty(): JsonObject = this ?: JsonObject(emptyMap())

/** Content fields read from a fixture (5.6 defaults); [build] is the domain's content, which refuses a rule that is not valid. */
private class ContentInput(val title: String, val time: LocalTime, val weekdays: Int, val zone: String, val start: LocalDate, val end: LocalDate?, val enabled: Boolean) {
    fun build() = DraftContent(title, ScheduleRule(time, WeekdaySet(weekdays), zone, start, end, enabled))
}

private fun contentInput(o: JsonObject, defaults: JsonObject = JsonObject(emptyMap())): ContentInput {
    fun pick(k: String) = if (o.containsKey(k)) o[k] else defaults[k]
    fun str(k: String, d: String) = pick(k)?.takeUnless { it is JsonNull }?.jsonPrimitive?.content ?: d
    val end = pick("endDate")?.takeUnless { it is JsonNull }?.jsonPrimitive?.content
    return ContentInput(str("title", "Wake"), LocalTime.parse(str("time", "07:00")), str("weekdays", "127").toInt(), str("zone", "Asia/Seoul"),
        LocalDate.parse(str("startDate", "2026-10-20")), end?.let(LocalDate::parse), str("enabled", "true").toBooleanStrict())
}

private fun content(o: JsonObject, defaults: JsonObject = JsonObject(emptyMap())): DraftContent = contentInput(o, defaults).build()

private fun renderContent(c: DraftContent?) = c?.let { "${it.title}|${it.rule.localTime.toString().take(5)}|${it.rule.weekdays.bits}|${it.rule.zoneId}|" +
    "${it.rule.startDate}|${it.rule.endDate}|${it.rule.enabled}" }

private fun merge(ctx: Ctx, root: JsonObject) = ctx.items(root, "cases") { c ->
    ctx.case(c.str("name")) {
        // mine/latest describe changes on top of the base (a key present with null clears it).
        // The fixture is read first (a missing side or a value this runner cannot parse fails the case).
        val baseObj = c.obj("base")
        val inputs = listOf(contentInput(baseObj), contentInput(c.obj("mine"), baseObj), contentInput(c.obj("latest"), baseObj))
        val x = c.obj("expected")
        // This domain cannot even hold a side that is not a rule (ScheduleRule and WeekdaySet refuse it with
        // IllegalArgumentException: SPEC.md 5.7's list). The verdict it can give is the fixture's "no valid merge"; the field
        // lists are not its to judge. Only that refusal is taken.
        val sides = try { inputs.map { it.build() } } catch (_: IllegalArgumentException) { null }
        if (sides == null) {
            ctx.eq("merged", x.optStr("merged"), null)
            ctx.eq("valid", x.optBool("valid") ?: true, false)
            return@case
        }
        val m = DefinitionMerge.threeWay(sides[0], sides[1], sides[2])
        ctx.eq("merged", x.optStr("merged"), renderContent(m.merged))
        ctx.eq("valid", x.optBool("valid") ?: true, m.defaultValid)
        ctx.eq("conflicts", x.arr("conflicts").map { it.jsonPrimitive.content }, m.conflicts.map { it.name })
        ctx.eq("needsChoice", (x.opt("needsChoice") ?: x.getValue("conflicts")).jsonArray.map { it.jsonPrimitive.content }, m.needsChoice.map { it.name })
        ctx.eq("mineOnly", x.arr("mineOnly").map { it.jsonPrimitive.content }, m.mineOnly.map { it.name })
        ctx.eq("latestOnly", x.arr("latestOnly").map { it.jsonPrimitive.content }, m.latestOnly.map { it.name })
        c.opt("resolve")?.jsonArray?.forEachIndexed { i, r ->
            val choices = r.jsonObject.obj("choices").map { (k, v) -> DefinitionMerge.Field.valueOf(k) to DefinitionMerge.Side.valueOf(v.jsonPrimitive.content) }.toMap()
            ctx.eq("resolve$i", r.jsonObject.optStr("expected"), renderContent(m.resolve(choices)))
        }
    }
}

private fun draft(ctx: Ctx, root: JsonObject) {
    val alarm = root.str("alarm"); val group = root.str("group"); val now = root.instant("now")
    ctx.itemsIndexed(root, "outcomes") { i, c ->
        ctx.case("outcome $i ${c.optInt("status")} ${c.optStr("code")}") {
            val actual = when (val o = DraftPolicy.outcome(c.optInt("status"), c.optStr("code"))) {
                DraftPolicy.Outcome.Confirmed -> "CONFIRMED"
                DraftPolicy.Outcome.Conflict -> "CONFLICT"
                DraftPolicy.Outcome.Retry -> "RETRY"
                is DraftPolicy.Outcome.Rejected -> "REJECTED ${o.code}"
            }
            ctx.eq("outcome", c.str("expected"), actual)
        }
    }
    fun definition(o: JsonObject) = AlarmDefinition(alarm, AlarmScope.GROUP, null, group, o.str("title"), o.long("revision"),
        ScheduleVersion(1, Instant.parse("2026-10-19T00:00:00Z"), content(JsonObject(emptyMap())).rule))
    fun titled(title: String) = content(JsonObject(mapOf("title" to JsonPrimitive(title))))
    ctx.items(root, "flows") { c ->
        ctx.case("flow ${c.str("name")}") {
            var d: DefinitionDraft? = null
            c.objs("steps").forEachIndexed { i, step ->
                val check = step.optObj("check")
                if (check != null) {
                    if (check.optBool("dropped") == true) { ctx.eq("step$i dropped", null, d); return@forEachIndexed }
                    val x = d ?: error("no draft at step $i")
                    check.optStr("request")?.let { ctx.eq("step$i request", it, DraftPolicy.request(x).name) }
                    check.optLong("baseRevision")?.let { ctx.eq("step$i baseRevision", it, x.baseRevision) }
                    if (check.has("baseTitle")) ctx.eq("step$i baseTitle", check.optStr("baseTitle"), x.base?.title)
                    check.optStr("draftTitle")?.let { ctx.eq("step$i draftTitle", it, x.draft.title) }
                    check.optStr("status")?.let { ctx.eq("step$i status", it, x.status.name) }
                    if (check.has("rejectCode")) ctx.eq("step$i rejectCode", check.optStr("rejectCode"), x.rejectCode)
                    check.optStr("key")?.let { ctx.eq("step$i key", it, x.idempotencyKey) }
                    return@forEachIndexed
                }
                d = when (step.str("op")) {
                    "start" -> DraftPolicy.start(alarm, step.optObj("confirmed")?.let(::definition), titled(step.str("title")), step.str("key"), now, groupId = group)
                    "reedit" -> DraftPolicy.reedit(d!!, titled(step.str("title")), step.str("key"), now)
                    "retry" -> DraftPolicy.retry(d!!, now)
                    "answer" -> DraftPolicy.apply(d!!, DraftPolicy.outcome(step.optInt("status"), step.optStr("code")), now)
                    "resolved" -> DraftPolicy.resolved(d!!, definition(step.obj("latest")), titled(step.str("title")), step.str("key"), now)
                    else -> error("unknown op ${step.str("op")}")
                }
            }
        }
    }
}
