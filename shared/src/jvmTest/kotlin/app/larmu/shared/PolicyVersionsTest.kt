package app.larmu.shared

import app.larmu.shared.protocol.PolicyVersions
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** A6: the app enrolls with the web's policy versions (`web/src/session/policy.ts`, user decision 2026-10-23). */
class PolicyVersionsTest {
    @Test fun theAppSendsTheWebsPolicyVersions() {
        val web = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "web/src/session/policy.ts") }.first { it.isFile }.readText()
        fun constant(name: String) = Regex("""export const $name = '([^']+)';""").find(web)?.groupValues?.get(1)
        assertEquals(constant("AGE_POLICY_VERSION"), PolicyVersions.AGE)
        assertEquals(constant("TERMS_VERSION"), PolicyVersions.TERMS)
        assertEquals(constant("PRIVACY_VERSION"), PolicyVersions.PRIVACY)
    }
}
