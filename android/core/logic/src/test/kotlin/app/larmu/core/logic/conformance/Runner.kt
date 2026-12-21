package app.larmu.core.logic.conformance

import app.larmu.core.logic.protocol.Decimal64
import app.larmu.core.logic.time.Instants
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import java.nio.file.Files
import java.nio.file.Path
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * The shared/fixtures runner's frame (SPEC.md 7.1): every failure is collected as `suite/case: what 기대 <x> 실제 <y>`, an item
 * counts once it made at least one judgment, and each applied section's count is compared with the fixture's.
 */
class Report {
    val failures = mutableListOf<String>()
    fun fail(path: String, message: String) { failures += "$path: $message" }
}

/** One applied section: its items and how many of them made a judgment. */
class Section(val suite: String, val name: String, private val report: Report) {
    var judged = 0
        private set

    /** Judges one item; it counts when it made a judgment (a comparison or an expected error), once. */
    fun item(label: String, block: Item.() -> Unit) {
        val item = Item("$suite/$label", report)
        try {
            item.block()
        } catch (e: Throwable) {
            report.fail(item.path, "stopped: ${e::class.simpleName}: ${e.message}")
        }
        if (item.checks > 0) judged++
    }

    /** Each element of an array section, named by its `name` or its index. */
    fun each(value: JsonElement, block: Item.(JsonObject) -> Unit) {
        value.arr.forEachIndexed { i, e ->
            val o = e.obj
            item(o.label("$name[$i]")) { block(o) }
        }
    }
}

class Item(val path: String, private val report: Report) {
    var checks = 0
        private set

    fun eq(what: String, expected: Any?, actual: Any?) {
        checks++
        if (expected != actual) report.fail(path, "$what 기대 <$expected> 실제 <$actual>")
    }

    fun truth(what: String, condition: Boolean) {
        checks++
        if (!condition) report.fail(path, what)
    }

    /** The operation must be refused (an exception): SPEC.md 2.5. */
    fun refuses(what: String, block: () -> Unit) {
        checks++
        val outcome = runCatching(block)
        if (outcome.isSuccess) report.fail(path, "$what 기대 <오류> 실제 <${outcome.getOrNull()}>")
    }

    /**
     * Bad input must be refused with IllegalArgumentException, as the logic does with `require` (SPEC.md 3.2 query limits,
     * 5.1 title limit). Any other exception is a bug that happened to stop the operation, not a refusal, so it fails.
     */
    fun refusesInput(what: String, block: () -> Unit) {
        checks++
        val outcome = runCatching(block)
        val error = outcome.exceptionOrNull()
        when {
            error == null -> report.fail(path, "$what 기대 <IllegalArgumentException> 실제 <${outcome.getOrNull()}>")
            error !is IllegalArgumentException ->
                report.fail(path, "$what 기대 <IllegalArgumentException> 실제 <${error::class.simpleName}: ${error.message}>")
        }
    }

    fun fail(message: String) { checks++; report.fail(path, message) }
}

/** A suite as fixtures give it: its parameters (top-level scalars) and sections (arrays and objects). */
class Suite(val name: String, val root: JsonObject, val dir: Path) {
    val params: JsonObject get() = root
    val sections: Set<String> = root.filter { (k, v) -> k != "description" && (v is JsonArray || v is JsonObject) }.keys
}

/** A runner for one suite: its section judges and the judgments of its parameters (counted in no section). */
class SuiteRunner(
    val sections: Map<String, (Suite, JsonElement, Section) -> Unit>,
    val params: ((Suite, Item) -> Unit)? = null,
)

/** The runner's manifest (SPEC.md 7.2). */
class Manifest(val runner: String, val suites: Map<String, Entry>) {
    sealed interface Entry
    data object ApplyAll : Entry
    data class SkipAll(val reason: String) : Entry
    data class Split(val apply: List<String>, val skip: Map<String, String>) : Entry

    companion object {
        fun read(path: Path): Manifest {
            val o = Json.parseToJsonElement(Files.readString(path, Charsets.UTF_8)).obj
            require(o.keys.all { it in setOf("runner", "description", "suites") }) { "manifest keys: ${o.keys}" }
            val suites = o.getValue("suites").obj.mapValues { (name, v) ->
                when {
                    v is JsonPrimitive && v.isString && v.content == "apply" -> ApplyAll
                    v is JsonObject && v.keys == setOf("skip") && v.getValue("skip") is JsonPrimitive ->
                        SkipAll(v.getValue("skip").str.also { require(it.isNotBlank()) { "$name: empty reason" } })
                    v is JsonObject && v.keys == setOf("apply", "skip") -> Split(
                        v.getValue("apply").arr.map { it.str },
                        v.getValue("skip").obj.mapValues { (_, r) -> r.str.also { require(it.isNotBlank()) { "$name: empty reason" } } },
                    )
                    else -> error("$name: not apply, skip or a section split: $v")
                }
            }
            return Manifest(o.getValue("runner").str, suites)
        }
    }
}

/** Runs [runners] over [dir] as [manifest] says; the failures (empty: all passed). */
fun runFixtures(dir: Path, manifest: Manifest, runners: Map<String, SuiteRunner>): List<String> {
    val report = Report()
    val onDisk = Files.list(dir).use { s -> s.map { it.fileName.toString() }.filter { it.endsWith(".json") }.map { it.removeSuffix(".json") }.toList() }.toSet()
    if (onDisk != manifest.suites.keys) {
        report.fail("manifest", "fixture suites and the manifest differ: only in fixtures ${onDisk - manifest.suites.keys}, only in the manifest ${manifest.suites.keys - onDisk}")
    }
    for ((name, entry) in manifest.suites.toSortedMap()) {
        if (entry is Manifest.SkipAll || name !in onDisk) continue
        val root = Json.parseToJsonElement(String(Files.readAllBytes(dir.resolve("$name.json")), Charsets.UTF_8)).obj
        val suite = Suite(name, root, dir)
        val runner = runners[name]
        if (runner == null) { report.fail(name, "no runner for an applied suite"); continue }
        val applied: List<String> = when (entry) {
            // The whole suite: every section the fixture has and every section this runner reads (one gone from the fixture fails).
            Manifest.ApplyAll -> (suite.sections + runner.sections.keys).sorted()
            is Manifest.Split -> entry.apply
            is Manifest.SkipAll -> emptyList()
        }
        val skipped = (entry as? Manifest.Split)?.skip?.keys.orEmpty()
        (suite.sections - applied.toSet() - skipped).forEach { report.fail("$name/$it", "a section neither applied nor skipped") }
        (applied.toSet() + skipped - suite.sections).forEach { report.fail("$name/$it", "the manifest names a section the fixture does not have") }
        runner.params?.let { judge ->
            val item = Item("$name/(parameters)", report)
            try { judge(suite, item) } catch (e: Throwable) { report.fail(item.path, "stopped: ${e::class.simpleName}: ${e.message}") }
        }
        for (sectionName in applied) {
            val value = root[sectionName]
            if (value == null) {
                if (entry == Manifest.ApplyAll) report.fail("$name/$sectionName", "applied section missing from the fixture")
                continue // a split names it: reported above
            }
            val judge = runner.sections[sectionName]
            if (judge == null) { report.fail("$name/$sectionName", "unknown section: this runner does not read it"); continue }
            val section = Section(name, sectionName, report)
            try { judge(suite, value, section) } catch (e: Throwable) { report.fail("$name/$sectionName", "stopped: ${e::class.simpleName}: ${e.message}") }
            when (value) {
                is JsonArray -> if (value.isEmpty() || section.judged != value.size) {
                    report.fail("$name/$sectionName", "judged ${section.judged} of ${value.size} items")
                }
                else -> if (section.judged < 1 || (value as JsonObject).isEmpty()) report.fail("$name/$sectionName", "judged no item")
            }
        }
    }
    return report.failures
}

// ---- JSON reading with the notation of SPEC.md 2.2 (a 64-bit value only as a decimal string, a 32-bit one only as a number).

val JsonElement.obj: JsonObject get() = this as? JsonObject ?: error("not an object: $this")
val JsonElement.arr: JsonArray get() = this as? JsonArray ?: error("not an array: $this")
val JsonElement.str: String get() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content ?: error("not a string: $this")
val JsonElement.isNull: Boolean get() = this is JsonNull

fun JsonObject.label(fallback: String): String = (this["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: fallback

fun JsonObject.req(key: String): JsonElement = this[key] ?: error("missing \"$key\"")
fun JsonObject.str(key: String): String = req(key).str
fun JsonObject.strOrNull(key: String): String? = this[key]?.let { if (it.isNull) null else it.str }

/** A 64-bit value: a decimal string; a JSON number is refused (SPEC.md 2.2). */
fun JsonElement.dec(): Long = Decimal64.parse(str)
fun JsonObject.long(key: String): Long = req(key).dec()
fun JsonObject.longOrNull(key: String): Long? = this[key]?.let { if (it.isNull) null else it.dec() }

/** A 32-bit value: a JSON integer; a string is refused. */
fun JsonElement.int(): Int {
    val p = this as? JsonPrimitive ?: error("not a number: $this")
    require(!p.isString) { "a 32-bit value written as a string: $this" }
    return p.intOrNull ?: error("not an integer: $this")
}
fun JsonObject.int(key: String): Int = req(key).int()
fun JsonObject.intOrNull(key: String): Int? = this[key]?.let { if (it.isNull) null else it.int() }

fun JsonElement.bool(): Boolean {
    val p = this as? JsonPrimitive ?: error("not a boolean: $this")
    require(!p.isString) { "a boolean written as a string: $this" }
    return p.booleanOrNull ?: error("not a boolean: $this")
}
fun JsonObject.bool(key: String): Boolean = req(key).bool()
fun JsonObject.boolOr(key: String, default: Boolean): Boolean = this[key]?.bool() ?: default

fun JsonObject.instant(key: String): Instant = Instants.parse(str(key))
fun JsonObject.instantOrNull(key: String): Instant? = strOrNull(key)?.let(Instants::parse)
fun JsonObject.date(key: String): LocalDate = LocalDate.parse(str(key))
fun JsonObject.dateOrNull(key: String): LocalDate? = strOrNull(key)?.let(LocalDate::parse)
fun JsonObject.time(key: String): LocalTime = LocalTime.parse(str(key))
fun JsonObject.zone(key: String): ZoneId = ZoneId.of(str(key))
fun JsonObject.localDateTime(key: String): LocalDateTime = LocalDateTime.parse(str(key))

/** `["MON", …]` (plan, reconcile). */
fun JsonElement.weekdayNames(): Set<DayOfWeek> = arr.map { name ->
    WEEKDAYS[name.str] ?: error("unknown weekday ${name.str}")
}.toSet()

private val WEEKDAYS = mapOf(
    "MON" to DayOfWeek.MONDAY, "TUE" to DayOfWeek.TUESDAY, "WED" to DayOfWeek.WEDNESDAY, "THU" to DayOfWeek.THURSDAY,
    "FRI" to DayOfWeek.FRIDAY, "SAT" to DayOfWeek.SATURDAY, "SUN" to DayOfWeek.SUNDAY,
)

/** An enum input: an unknown name fails (SPEC.md 7.1-5), never another value. */
inline fun <reified E : Enum<E>> JsonElement.enum(): E = enumValues<E>().firstOrNull { it.name == str } ?: error("unknown ${E::class.simpleName} \"$str\"")
inline fun <reified E : Enum<E>> JsonObject.enum(key: String): E = req(key).enum()

/** Keys of a `check`/`expected` object must all be judged: an unknown key fails (SPEC.md 7.1-5, recommended). */
fun JsonObject.forEachKey(known: Set<String>, block: (String, JsonElement) -> Unit) {
    val unknown = keys - known
    require(unknown.isEmpty()) { "unknown keys $unknown" }
    forEach { (k, v) -> block(k, v) }
}

/** Keys an `expected` must carry (a missing one would silently drop that comparison). */
fun JsonObject.requireKeys(vararg required: String) {
    val missing = required.filter { it !in this }
    require(missing.isEmpty()) { "missing keys $missing" }
}

/** An epoch field where a missing key (the default) and `null` (no value) differ (SPEC.md 2.5). */
sealed interface Field<out T> {
    data object Absent : Field<Nothing>
    data class Present<T>(val value: T?) : Field<T>
}

fun JsonObject.epochField(key: String): Field<Long> = if (key !in this) Field.Absent else Field.Present(longOrNull(key))

fun <T> Field<T>.or(default: T?): T? = when (this) { Field.Absent -> default; is Field.Present -> value }
