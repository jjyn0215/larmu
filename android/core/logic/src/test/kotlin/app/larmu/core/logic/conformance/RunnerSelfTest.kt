package app.larmu.core.logic.conformance

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path

/**
 * The runner fails on a broken fixture instead of passing over it (SPEC.md 7.1): each test breaks one suite on purpose and
 * expects the failure that names it. A runner that skips a broken fixture would skip a broken implementation the same way.
 */
class RunnerSelfTest {
    @get:Rule val tmp = TemporaryFolder()

    private val dir = Path.of(System.getProperty("larmu.fixtures") ?: error("larmu.fixtures not set (run through Gradle)"))
    private val manifest = Manifest.read(Path.of(System.getProperty("larmu.fixtureManifest") ?: error("larmu.fixtureManifest not set")))

    /** [suite] alone, changed by [change], under this runner's manifest entry for it. */
    private fun failures(suite: String, change: (MutableMap<String, JsonElement>) -> Unit = {}): List<String> {
        val root = Json.parseToJsonElement(Files.readString(dir.resolve("$suite.json"))).jsonObject.toMutableMap()
        change(root)
        val copy = tmp.newFolder().toPath()
        Files.writeString(copy.resolve("$suite.json"), JsonObject(root).toString())
        return runFixtures(copy, Manifest(manifest.runner, mapOf(suite to manifest.suites.getValue(suite))), RUNNERS)
    }

    private fun List<String>.expect(vararg parts: String) =
        assertTrue("no failure with ${parts.toList()} in $this", any { f -> parts.all { it in f } })

    @Test fun theCopiesPassUnchanged() {
        for (suite in listOf("plan", "memberReducer", "draft", "consent", "reconsent", "occurrenceId")) assertEquals(suite, emptyList<String>(), failures(suite))
    }

    @Test fun anAppliedSectionGoneFromTheFixtureFails() {
        failures("plan") { it.remove("cases") }.expect("plan/cases: applied section missing from the fixture")
        failures("memberReducer") { it.remove("revokedRedelivery") }.expect("memberReducer/revokedRedelivery", "the manifest names a section the fixture does not have")
    }

    @Test fun aPlanOccurrenceWithoutItsIdFails() {
        failures("plan") { root ->
            root["cases"] = root.getValue("cases").editAt(0) { case ->
                case.edit("expected") { expected -> expected.editAt(0) { JsonObject(it.jsonObject - "id") } }
            }
        }.expect("plan/seoul-weekdays-0700", "missing keys [id]")
    }

    /** An op written beside a check would otherwise never run. */
    @Test fun anOpBesideACheckFails() {
        fun opBesideFirstCheck(root: MutableMap<String, JsonElement>, section: String) {
            root[section] = root.getValue(section).editAt(0) { item ->
                item.edit("steps") { steps ->
                    val i = steps.jsonArray.indexOfFirst { "check" in it.jsonObject }
                    steps.editAt(i) { JsonObject(it.jsonObject + ("op" to JsonPrimitive("frobnicate"))) }
                }
            }
        }
        failures("draft") { opBesideFirstCheck(it, "flows") }.expect("draft/", "unknown keys [op]")
        failures("consent") { opBesideFirstCheck(it, "localConsent") }.expect("consent/", "unknown keys [op]")
        failures("reconsent") { opBesideFirstCheck(it, "local") }.expect("reconsent/", "unknown keys [op]")
    }

    /** A type name the runner cannot read is the fixture's mistake, not the implementation refusing the grant. */
    @Test fun anUnknownTypeInAnExpectedErrorFails() {
        failures("reconsent") { root ->
            root["local"] = JsonArray(root.getValue("local").jsonArray.map { item ->
                if (item.jsonObject["name"] != JsonPrimitive("empty-grant-is-an-error")) item
                else item.jsonObject.edit("steps") { steps ->
                    JsonArray(steps.jsonArray.map { s ->
                        val o = s.jsonObject
                        if (o["op"] == JsonPrimitive("grantLocally")) JsonObject(o + ("types" to JsonArray(listOf(JsonPrimitive("NAP"))))) else o
                    })
                }
            })
        }.expect("reconsent/empty-grant-is-an-error", "stopped")
    }

    /** The same for an occurrence ID input that must be refused: a missing input is not a refusal. */
    @Test fun anInvalidOccurrenceCaseMissingAnInputFails() {
        failures("occurrenceId") { root ->
            root["invalid"] = root.getValue("invalid").editAt(0) { JsonObject(it.jsonObject - "scheduleVersion") }
        }.expect("occurrenceId/", "stopped", "scheduleVersion")
    }

    private fun JsonElement.editAt(i: Int, f: (JsonElement) -> JsonElement): JsonArray =
        JsonArray(jsonArray.mapIndexed { j, e -> if (j == i) f(e) else e })

    private fun JsonElement.edit(key: String, f: (JsonElement) -> JsonElement): JsonObject =
        JsonObject(jsonObject + (key to f(jsonObject.getValue(key))))
}
