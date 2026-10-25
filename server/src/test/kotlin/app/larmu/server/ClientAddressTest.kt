package app.larmu.server

import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * I4 (docs/deploy-plan.md 5.3, 3.8): the client address the API keys its rate limits on. Caddy is the one hop in front of the
 * server on both listeners and REPLACES X-Forwarded-For with a single entry — the Tailscale peer on :80, Cloudflare's
 * CF-Connecting-IP (validated, from the tunnel only) on :8081 — so the server reads the last X-Forwarded-For entry and nothing
 * else. These pin that contract: a CF-Connecting-IP that reaches the server is never read, and every distinct address Caddy
 * hands over is its own bucket (tunnel users do not share the cloudflared address).
 */
class ClientAddressTest {
    private val enroll = """{"idToken":"dev:ann","age16Confirmed":true,"agePolicyVersion":"1","termsVersion":"1","privacyVersion":"1",
        "displayName":"Ann","uiLanguage":"ko","formatLocale":"ko-KR","displayZoneId":"Asia/Seoul"}"""

    @Test fun cfConnectingIpReachingTheServerIsNotTheClient() = TestEnv().use { env ->
        env.http {
            // 31 enrolments from one Caddy-given address, each with another CF-Connecting-IP: still one bucket (limit 30 / 10 min).
            val statuses = (1..31).map { i ->
                call(HttpMethod.Post, "/account/enroll", enroll, extra = mapOf("X-Forwarded-For" to "203.0.113.7", "CF-Connecting-IP" to "198.51.100.$i")).status
            }
            assertEquals(HttpStatusCode.TooManyRequests, statuses.last(), "CF-Connecting-IP is Caddy's to translate, never the server's to read")
        }
    }

    @Test fun eachAddressCaddyHandsOverIsItsOwnBucket() = TestEnv().use { env ->
        env.http {
            // 40 tunnel users behind the same cloudflared peer: Caddy gives each its own address, none is throttled by the others.
            val statuses = (1..40).map { i -> call(HttpMethod.Post, "/account/enroll", enroll, extra = mapOf("X-Forwarded-For" to "2001:db8::$i")).status }
            assertTrue(statuses.none { it == HttpStatusCode.TooManyRequests }, "$statuses")
        }
    }
}
