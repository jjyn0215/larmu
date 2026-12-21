package app.larmu.server

import app.larmu.shared.conformance.Conformance
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * PRD 9.1 KMP 동일성 on the server JVM: the shared/fixtures originals (not copies) run through the common runner
 * with the server's dependency versions (Ktor/Exposed may pull different kotlinx versions than :shared alone).
 */
class SharedConformanceTest {
    private val dir = File(requireNotNull(System.getProperty("larmu.fixtures")) { "larmu.fixtures not set" })
    private val manifest = File(requireNotNull(System.getProperty("larmu.conformanceManifest")) { "larmu.conformanceManifest not set" })

    @Test fun everySharedFixturePassesOnServerClasspath() {
        val files = dir.listFiles { f -> f.extension == "json" }!!.sortedBy { it.name }
        assertEquals(Conformance.SUITES.toSet(), files.map { it.nameWithoutExtension }.toSet(), "fixture set and runners differ")
        // Data tables a suite names (shared/fixtures/SPEC.md 1), keyed by their path relative to shared/fixtures.
        val data = File(dir, "data").listFiles { f -> f.extension == "json" }.orEmpty().associate { "data/${it.name}" to it.readText(Charsets.UTF_8) }
        // The sections shared/conformance/fixture-manifest.json leaves out (defects of the frozen domain, :shared ConformanceTest pins them).
        val skipped = Conformance.skippedSections(manifest.readText(Charsets.UTF_8))
        val reports = files.map { Conformance.run(it.nameWithoutExtension, it.readText(Charsets.UTF_8), data, skipped.getValue(it.nameWithoutExtension)) }
        reports.forEach { println("server conformance ${it.suite}: cases=${it.cases} checks=${it.checks} failures=${it.failures.size}") }
        val failures = reports.flatMap { r -> r.failures.map { "${r.suite}: $it" } }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }
}
