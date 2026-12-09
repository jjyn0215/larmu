package app.larmu.shared

import app.larmu.shared.protocol.PolicyVersions
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A6: the app enrolls with the web's policy versions (user decision 2026-10-23): each the effective date of the published
 * document in docs/legal/effective.json, which the web reads directly (`web/src/session/policy.ts`). A release that writes a new
 * date there changes [PolicyVersions] in the same commit; this test fails until it does. PRD rev 9: no age check, so neither the
 * web nor the app sends an age policy version. Both files are Gradle inputs of `jvmTest` (shared/build.gradle.kts), so a change
 * there runs this again.
 */
class PolicyVersionsTest {
    private fun repoFile(path: String) = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, path) }.first { it.isFile }

    @Test fun theAppSendsThePublishedPolicyVersions() {
        val effective = repoFile("docs/legal/effective.json").readText()
        fun date(name: String) = Regex(""""$name"\s*:\s*"(\d{4}-\d{2}-\d{2})"""").find(effective)?.groupValues?.get(1)
        assertEquals(date("terms"), PolicyVersions.TERMS, "PolicyVersions.TERMS is docs/legal/effective.json terms")
        assertEquals(date("privacy"), PolicyVersions.PRIVACY, "PolicyVersions.PRIVACY is docs/legal/effective.json privacy")
    }

    @Test fun theWebReadsTheSameFileAndSendsNoAgeVersion() {
        val web = repoFile("web/src/session/policy.ts").readText()
        assertTrue("docs/legal/effective.json" in web && "effective.terms" in web && "effective.privacy" in web, "the web's versions come from effective.json")
        assertTrue("AGE_POLICY_VERSION" !in web, "the web sends no age policy version")
    }
}
