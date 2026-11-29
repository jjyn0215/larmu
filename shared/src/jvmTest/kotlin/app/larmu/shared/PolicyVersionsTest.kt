package app.larmu.shared

import app.larmu.shared.protocol.PolicyVersions
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * A6: the app enrolls with the web's policy versions (`web/src/session/policy.ts`, user decision 2026-10-23). PRD rev 9: no age
 * check, so the web has no age policy version ([PolicyVersions.AGE] stays only until the app drops its age sheet). The file is a
 * Gradle input of `jvmTest` (shared/build.gradle.kts), so a change there runs this again.
 */
class PolicyVersionsTest {
    @Test fun theAppSendsTheWebsPolicyVersions() {
        val web = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "web/src/session/policy.ts") }.first { it.isFile }.readText()
        fun constant(name: String) = Regex("""export const $name = '([^']+)';""").find(web)?.groupValues?.get(1)
        assertNull(constant("AGE_POLICY_VERSION"), "the web sends no age policy version")
        assertEquals(constant("TERMS_VERSION"), PolicyVersions.TERMS)
        assertEquals(constant("PRIVACY_VERSION"), PolicyVersions.PRIVACY)
    }
}
