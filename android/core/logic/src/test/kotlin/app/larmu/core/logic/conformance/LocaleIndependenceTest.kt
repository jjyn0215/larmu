package app.larmu.core.logic.conformance

import app.larmu.core.logic.plan.OccurrenceIds
import app.larmu.core.logic.protocol.MinuteText
import app.larmu.core.logic.time.Instants
import app.larmu.core.logic.time.WallClock
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Path
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

/**
 * Occurrence IDs and wire text do not depend on the device's locale (R1 review): `%d` writes Arabic-Indic digits under ar-EG,
 * which would give one occurrence two IDs. Every applied fixture runs again under locales with other digits, and under tr-TR
 * (dotless i in case mapping).
 */
class LocaleIndependenceTest {
    private val locales = listOf("ar-EG", "fa-IR", "th-TH-u-nu-thai", "hi-IN-u-nu-deva", "tr-TR").map(Locale::forLanguageTag)

    private fun <T> under(locale: Locale, block: () -> T): T {
        val default = Locale.getDefault()
        val format = Locale.getDefault(Locale.Category.FORMAT)
        val display = Locale.getDefault(Locale.Category.DISPLAY)
        Locale.setDefault(locale)
        try {
            return block()
        } finally {
            Locale.setDefault(default)
            Locale.setDefault(Locale.Category.FORMAT, format)
            Locale.setDefault(Locale.Category.DISPLAY, display)
        }
    }

    @Test fun theseLocalesReallyWriteOtherDigits() {
        // Otherwise this test would prove nothing: the JDK's locale data gives these locales non-ASCII digits for %d.
        val digits = locales.associateWith { under(it) { String.format("%d", 7) } }
        assertTrue(digits.toString(), digits.values.count { it != "7" } >= 3)
    }

    @Test fun idsAndWireTextAreAscii() {
        val at = Instant.parse("2026-10-12T22:00:00.5Z")
        val expectedId = OccurrenceIds.occurrenceId("7c9e6679-7425-40de-944b-e07fc1f90ae7", 1, Instant.parse("2026-10-11T22:00:00Z"))
        for (locale in locales) under(locale) {
            assertEquals("$locale", "2026-10-12T22:00:00.500Z", Instants.format(at))
            assertEquals("$locale", "2026-10-13T07:00", WallClock.minuteLabel(at, ZoneId.of("Asia/Seoul")))
            assertEquals("$locale", "\"07:05\"", Json.encodeToString(MinuteText, LocalTime.of(7, 5)))
            assertEquals("$locale", expectedId, OccurrenceIds.occurrenceId("7c9e6679-7425-40de-944b-e07fc1f90ae7", 1, Instant.parse("2026-10-11T22:00:00Z")))
        }
        assertEquals("392b0aab-2381-5b01-9dc5-b9e0f15bebcb", expectedId)
    }

    @Test fun everyAppliedFixturePassesInTheseLocales() {
        val dir = Path.of(System.getProperty("larmu.fixtures") ?: error("larmu.fixtures not set (run through Gradle)"))
        val manifest = Manifest.read(Path.of(System.getProperty("larmu.fixtureManifest") ?: error("larmu.fixtureManifest not set")))
        for (locale in locales) {
            val failures = under(locale) { runFixtures(dir, manifest, RUNNERS) }
            assertEquals("$locale: ${failures.joinToString("\n")}", 0, failures.size)
        }
    }
}
