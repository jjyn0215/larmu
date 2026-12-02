package app.larmu.ui.settings

import app.larmu.shared.domain.AlarmSound
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** docs/sound-plan.md 1.3: the open source licenses screen's data — the exported library list and every bundled sound's credit. */
class LicensesTest {
    @Test fun parsesTheExportedLibraryList() {
        val json = """{"libraries":[
            {"uniqueId":"io.ktor:ktor-client-core","artifactVersion":"3.3.0","name":"ktor-client-core","licenses":["Apache-2.0"]},
            {"uniqueId":"a:b","artifactVersion":"1","licenses":[]},
            {"uniqueId":"io.ktor:ktor-client-core","artifactVersion":"3.3.0","name":"ktor-client-core","licenses":["Apache-2.0"]},
            {"name":"Zeta","licenses":["MIT","x"]}],
          "licenses":{"Apache-2.0":{"name":"Apache License 2.0"},"MIT":{"name":"MIT License"}}}"""
        assertEquals(listOf(OpenSourceLibrary("a:b", "1", emptyList()), OpenSourceLibrary("ktor-client-core", "3.3.0", listOf("Apache License 2.0")),
            OpenSourceLibrary("Zeta", null, listOf("MIT License", "x"))), parseLibraries(json))
        assertEquals(emptyList(), parseLibraries("not json"))
    }

    @Test fun theCommittedExportReadsAndEverySoundIsCredited() {
        val file = File("src/commonMain/composeResources/files/aboutlibraries.json")
        if (file.isFile) assertTrue(parseLibraries(file.readText()).isNotEmpty(), "the export lists the app's libraries")
        AlarmSound.BUNDLED.forEach { assertTrue(AlarmSound.credit(it) != null, "$it credited") }
    }
}
