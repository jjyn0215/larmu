package app.larmu.shared

import app.larmu.shared.conformance.Conformance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Runs every shared fixture on this target (JVM, Android unit, future Native) through the common runner. */
class ConformanceTest {
    @Test fun everyFixtureHasARunnerAndViceVersa() {
        assertEquals(Conformance.SUITES.toSet(), allFixtures.keys)
    }

    @Test fun allSuitesPass() {
        val reports = Conformance.SUITES.map { Conformance.run(it, allFixtures.getValue(it)) }
        reports.forEach { println("conformance ${it.suite}: cases=${it.cases} checks=${it.checks} failures=${it.failures.size}") }
        val failures = reports.flatMap { r -> r.failures.map { "${r.suite}: $it" } }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
        reports.forEach { assertTrue(it.cases > 0 && it.checks > 0, "${it.suite} ran nothing") }
    }

    @Test fun unknownSuiteIsAnError() {
        assertFailsWith<IllegalArgumentException> { Conformance.run("notAFixture", "{}") }
    }
}
