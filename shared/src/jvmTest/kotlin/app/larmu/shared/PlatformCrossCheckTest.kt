package app.larmu.shared

import app.larmu.shared.domain.Sha1
import java.security.MessageDigest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals

/** JVM-only: the common SHA-1 must equal the platform digest for arbitrary lengths around block boundaries. */
class PlatformCrossCheckTest {
    @Test fun commonSha1MatchesJdk() {
        val random = Random(20261015)
        for (length in (0..200) + listOf(1_000, 4_095, 4_096, 65_537)) {
            val input = random.nextBytes(length)
            assertContentEquals(MessageDigest.getInstance("SHA-1").digest(input), Sha1.digest(input), "length $length")
        }
    }
}
