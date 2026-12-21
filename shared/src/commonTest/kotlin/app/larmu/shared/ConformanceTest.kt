package app.larmu.shared

import app.larmu.shared.conformance.Conformance
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Runs every shared fixture on this target (JVM, Android unit, future Native) through the common runner. */
class ConformanceTest {
    @Test fun everyFixtureHasARunnerAndViceVersa() {
        assertEquals(Conformance.SUITES.toSet(), allFixtures.keys)
    }

    /** shared/fixtures/SPEC.md 7: the manifest names every suite, and this runner applies all of them in full. */
    @Test fun manifestMatchesFixturesAndRunner() {
        val suites = Json.parseToJsonElement(conformanceManifest).jsonObject.getValue("suites").jsonObject
        assertEquals(allFixtures.keys, suites.keys, "fixture set and manifest differ")
        val partial = suites.filterValues { it != JsonPrimitive("apply") }.keys
        assertTrue(partial.isEmpty(), "the Kotlin runner applies every suite in full: $partial")
        assertEquals(Conformance.SUITES.toSet(), suites.keys)
    }

    @Test fun allSuitesPass() {
        val reports = Conformance.SUITES.map { Conformance.run(it, allFixtures.getValue(it), allFixtureData) }
        reports.forEach { println("conformance ${it.suite}: cases=${it.cases} checks=${it.checks} failures=${it.failures.size} sections=${it.sections}") }
        val failures = reports.flatMap { r -> r.failures.map { "${r.suite}: $it" } }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
        reports.forEach { assertTrue(it.cases > 0 && it.checks > 0, "${it.suite} ran nothing") }
    }

    /** shared/fixtures/SPEC.md 7.1: an unknown or empty section, an item that judges nothing and an unknown op fail instead of passing. */
    @Test fun sectionsAndOpsAreChecked() {
        fun mutated(suite: String, change: (MutableMap<String, JsonElement>) -> Unit): Conformance.Report {
            val root = Json.parseToJsonElement(allFixtures.getValue(suite)).jsonObject.toMutableMap()
            change(root)
            return Conformance.run(suite, JsonObject(root).toString(), allFixtureData)
        }
        val extra = mutated("plan") { it["extraCases"] = it.getValue("cases") }
        assertTrue(extra.failures.any { it.endsWith("plan/extraCases: unknown section (no runner reads it)") }, extra.failures.toString())
        val empty = mutated("sound") { it["resolve"] = JsonArray(emptyList()) }
        assertTrue(empty.failures.any { it.endsWith("sound/resolve: empty section") }, empty.failures.toString())
        val renamed = mutated("revision") { root ->
            root["alarmSequences"] = JsonArray(root.getValue("alarmSequences").jsonArray.map { sc ->
                val steps = sc.jsonObject.getValue("steps").jsonArray.map { step ->
                    val o = step.jsonObject
                    if (o["op"] == JsonPrimitive("delete")) JsonObject(o + ("op" to JsonPrimitive("remove"))) else o
                }
                JsonObject(sc.jsonObject + ("steps" to JsonArray(steps)))
            })
        }
        assertTrue(renamed.failures.any { "unknown op remove" in it }, renamed.failures.toString())
        // Entering a section is not judging it: an object section whose steps are empty, or an item with no steps, checks nothing.
        val noEdits = mutated("revision") { root ->
            root["edits"] = JsonObject(root.getValue("edits").jsonObject + ("steps" to JsonArray(emptyList())))
        }
        assertTrue(noEdits.failures.any { it.endsWith("revision/edits: object section judged nothing") }, noEdits.failures.toString())
        val noSteps = mutated("memberReducer") { root ->
            val scenarios = root.getValue("scenarios").jsonArray
            root["scenarios"] = JsonArray(listOf(JsonObject(scenarios[0].jsonObject + ("steps" to JsonArray(emptyList())))) + scenarios.drop(1))
        }
        assertTrue(noSteps.failures.any { it.endsWith("memberReducer/scenarios: judged 22 of 23 items") }, noSteps.failures.toString())
        val intact = Conformance.run("revision", allFixtures.getValue("revision"), allFixtureData)
        assertTrue(intact.failures.isEmpty(), intact.failures.toString())
    }

    @Test fun unknownSuiteIsAnError() {
        assertFailsWith<IllegalArgumentException> { Conformance.run("notAFixture", "{}") }
    }
}
