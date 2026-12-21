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
    private val skipped = Conformance.skippedSections(conformanceManifest)

    @Test fun everyFixtureHasARunnerAndViceVersa() {
        assertEquals(Conformance.SUITES.toSet(), allFixtures.keys)
    }

    /**
     * shared/fixtures/SPEC.md 7: the manifest names every suite, and this runner applies all of them, leaving out only the two
     * sections whose verdicts are defects of this frozen domain (a revoked effect delivered again loses `applied`; a group
     * message without its epoch is taken with no membership). Another skip must be a new decision, not a quiet manifest edit.
     */
    @Test fun manifestMatchesFixturesAndRunner() {
        assertEquals(allFixtures.keys, skipped.keys, "fixture set and manifest differ")
        assertEquals(mapOf("memberReducer" to setOf("revokedRedelivery"), "protocol" to setOf("leftGroup")), skipped.filterValues { it.isNotEmpty() })
        assertEquals(Conformance.SUITES.toSet(), skipped.keys)
    }

    @Test fun allSuitesPass() {
        val reports = Conformance.SUITES.map { Conformance.run(it, allFixtures.getValue(it), allFixtureData, skipped.getValue(it)) }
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
            return Conformance.run(suite, JsonObject(root).toString(), allFixtureData, skipped.getValue(suite))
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
        val scenarioCount = Json.parseToJsonElement(allFixtures.getValue("memberReducer")).jsonObject.getValue("scenarios").jsonArray.size
        val noSteps = mutated("memberReducer") { root ->
            val scenarios = root.getValue("scenarios").jsonArray
            root["scenarios"] = JsonArray(listOf(JsonObject(scenarios[0].jsonObject + ("steps" to JsonArray(emptyList())))) + scenarios.drop(1))
        }
        assertTrue(noSteps.failures.any { it.endsWith("memberReducer/scenarios: judged ${scenarioCount - 1} of $scenarioCount items") }, noSteps.failures.toString())
        // A skip names a section of the fixture; a skipped section the fixture lacks is a failure, not a quiet pass.
        val ghost = Conformance.run("plan", allFixtures.getValue("plan"), allFixtureData, setOf("notASection"))
        assertTrue(ghost.failures.any { it.endsWith("plan/notASection: skipped section missing from the fixture") }, ghost.failures.toString())
        val intact = Conformance.run("revision", allFixtures.getValue("revision"), allFixtureData)
        assertTrue(intact.failures.isEmpty(), intact.failures.toString())
    }

    /**
     * A fixture this runner cannot read fails its case; it never passes as the domain's expected refusal (R1 review): the
     * inputs are read before an expected failure or a merge side the domain refuses.
     */
    @Test fun brokenInputsFailInsteadOfPassingAsRefusals() {
        fun run(suite: String, change: (MutableMap<String, JsonElement>) -> Unit): List<String> {
            val root = Json.parseToJsonElement(allFixtures.getValue(suite)).jsonObject.toMutableMap()
            change(root)
            return Conformance.run(suite, JsonObject(root).toString(), allFixtureData, skipped.getValue(suite)).failures
        }
        val missed = mutableListOf<String>()
        fun List<String>.expect(vararg parts: String) { if (none { f -> parts.all { it in f } }) missed += "no failure with ${parts.toList()} in $this" }
        fun JsonElement.withItem(name: String, f: (JsonObject) -> JsonObject) =
            JsonArray(jsonArray.map { if (it.jsonObject["name"] == JsonPrimitive(name)) f(it.jsonObject) else it })

        for (key in listOf("notAnObject", "notJson")) {
            run("protocol") { it["forwardCompat"] = JsonObject(it.getValue("forwardCompat").jsonObject - key) }.expect("forward-compat", "threw")
        }
        run("merge") { it["cases"] = it.getValue("cases").withItem("offset-zone-is-not-a-rule") { c -> JsonObject(c - "mine") } }
            .expect("offset-zone-is-not-a-rule", "threw")
        run("reconsent") { root ->
            root["local"] = root.getValue("local").withItem("empty-grant-is-an-error") { c ->
                JsonObject(c + ("steps" to JsonArray(c.getValue("steps").jsonArray.map { s ->
                    val o = s.jsonObject
                    if (o["op"] == JsonPrimitive("grantLocally")) JsonObject(o + ("types" to JsonArray(listOf(JsonPrimitive("NAP"))))) else o
                })))
            }
        }.expect("local empty-grant-is-an-error", "threw")
        run("occurrenceId") { root ->
            val invalid = root.getValue("invalid").jsonArray
            root["invalid"] = JsonArray(listOf(JsonObject(invalid[0].jsonObject - "scheduleVersion")) + invalid.drop(1))
        }.expect("invalid not a UUID", "threw")
        assertTrue(missed.isEmpty(), missed.joinToString("\n"))
    }

    @Test fun aWholeSuiteSkipIsAnError() {
        assertFailsWith<IllegalArgumentException> { Conformance.skippedSections("""{"suites": {"plan": {"skip": "no"}}}""") }
    }

    @Test fun unknownSuiteIsAnError() {
        assertFailsWith<IllegalArgumentException> { Conformance.run("notAFixture", "{}") }
    }
}
