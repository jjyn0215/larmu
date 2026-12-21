package app.larmu.core.logic.conformance

import org.junit.Assert.fail
import org.junit.Test
import java.nio.file.Path

/**
 * The new Android app's shared/fixtures runner (native-migration-plan 3.3–3.4, SPEC.md 7): every suite its manifest
 * (android/core/logic/fixture-manifest.json) applies must pass — a release blocker. Gradle passes the repository's
 * shared/fixtures and the manifest as system properties (both are the test task's inputs).
 */
class FixtureConformanceTest {
    @Test fun everyAppliedSuitePasses() {
        val dir = Path.of(System.getProperty("larmu.fixtures") ?: error("larmu.fixtures not set (run through Gradle)"))
        val manifest = Manifest.read(Path.of(System.getProperty("larmu.fixtureManifest") ?: error("larmu.fixtureManifest not set")))
        val failures = runFixtures(dir, manifest, RUNNERS)
        if (failures.isNotEmpty()) fail("${failures.size} fixture failure(s):\n" + failures.joinToString("\n"))
    }
}

/** One runner per suite the manifest applies (whole or in part). */
val RUNNERS: Map<String, SuiteRunner> = mapOf(
    "wallTimeToUtc" to wallTimeToUtc,
    "plan" to plan,
    "occurrenceId" to occurrenceId,
    "sha1" to sha1,
    "recovery" to recovery,
    "stringEscaping" to stringEscaping,
    "memberReducer" to memberReducer,
    "reconcile" to reconcile,
    "revision" to revision,
    "consent" to consent,
    "reconsent" to reconsent,
    "draft" to draft,
    "merge" to merge,
    "sound" to sound,
    "sunTimes" to sunTimes,
    "protocol" to protocol,
)
