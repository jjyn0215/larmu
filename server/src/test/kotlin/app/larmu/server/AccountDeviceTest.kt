package app.larmu.server

import app.larmu.shared.protocol.DeviceList
import app.larmu.shared.protocol.DeviceLoginResponse
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import app.larmu.server.db.sqlQuery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** FR-003/004/016/026, PRD 6.4 세션, 7.2 enroll/devices/sessions. */
class AccountDeviceTest {
    @Test fun enrollRequiresExplicit16PlusAndGoogle() = TestEnv().use { env ->
        env.http {
            enroll("ann", age = null).expect(HttpStatusCode.Forbidden, "AGE_REQUIRED")
            enroll("ann", age = false).expect(HttpStatusCode.Forbidden, "AGE_REQUIRED")
            // A valid Firebase identity alone never creates a service account or a session (FR-003).
            device("ann").expect(HttpStatusCode.Forbidden, "ENROLLMENT_REQUIRED")
            call(HttpMethod.Post, "/account/enroll", """{"idToken":"dev:ann:0:password","age16Confirmed":true,"agePolicyVersion":"1","termsVersion":"1",
                "privacyVersion":"1","displayName":"Ann","uiLanguage":"ko","formatLocale":"ko-KR","displayZoneId":"Asia/Seoul"}""")
                .expect(HttpStatusCode.Forbidden, "GOOGLE_SIGN_IN_REQUIRED")
            val profile = enroll("ann").expect(HttpStatusCode.OK)
            assertTrue(profile.body.contains("age16ConfirmedAt"))
            assertTrue("birth" !in profile.body.lowercase())
            // Re-enroll is idempotent per subject (same user).
            assertEquals(profile.str("userId"), enroll("ann").expect(HttpStatusCode.OK).str("userId"))
            // Unknown fields are rejected by the strict server parser.
            call(HttpMethod.Post, "/account/enroll", """{"idToken":"dev:bob","age16Confirmed":true,"agePolicyVersion":"1","termsVersion":"1","privacyVersion":"1",
                "displayName":"Bob","uiLanguage":"ko","formatLocale":"ko-KR","displayZoneId":"Asia/Seoul","birthDate":"2000-01-01"}""")
                .expect(HttpStatusCode.BadRequest, "INVALID_REQUEST")
            enroll("cat", zone = "UTC+9").expect(HttpStatusCode.BadRequest)
        }
    }

    @Test fun deviceLoginIsIdempotentPerInstallationWithNewEpochs() = TestEnv().use { env ->
        env.http {
            enroll("ann")
            val first = device("ann").expect(HttpStatusCode.Created).decode<DeviceLoginResponse>()
            val second = device("ann").expect(HttpStatusCode.Created).decode<DeviceLoginResponse>()
            assertEquals(first.device.deviceId, second.device.deviceId)
            assertEquals(first.session.sessionEpoch + 1, second.session.sessionEpoch)
            // The previous session of the device is revoked by the new login.
            call(HttpMethod.Get, "/devices", token = first.session.sessionToken).expect(HttpStatusCode.Unauthorized)
            val list = call(HttpMethod.Get, "/devices", token = second.session.sessionToken).expect(HttpStatusCode.OK).decode<DeviceList>()
            assertEquals(1, list.devices.size)
            assertTrue(list.devices.single().hasPushToken)
            assertTrue("fcm-token" !in list.toString())
            device("ann", platform = "WEB").expect(HttpStatusCode.BadRequest, "USE_WEB_SESSION")
            device("ann", installation = "install-ann-1", platform = "IOS").expect(HttpStatusCode.Conflict, "PLATFORM_MISMATCH")
        }
    }

    /** S1-d: the free plan's 3 (was 5 before plans). */
    @Test fun threeAlarmDevicesThen422EvenUnderConcurrency() = TestEnv().use { env ->
        env.http {
            enroll("ann")
            val results = coroutineScope {
                (1..8).map { i -> async(Dispatchers.IO) { device("ann", installation = "install-ann-$i").status } }.awaitAll()
            }
            assertEquals(3, results.count { it == HttpStatusCode.Created }, "$results")
            assertEquals(5, results.count { it == HttpStatusCode.UnprocessableEntity })
            device("ann", installation = "install-ann-9").expect(HttpStatusCode.UnprocessableEntity, "DEVICE_LIMIT_EXCEEDED")
            // Not alarm-enabled devices do not count; nothing was auto-evicted.
            device("ann", installation = "install-ann-10", alarmEnabled = false).expect(HttpStatusCode.Created)
            val ann = login("ann", installation = "install-ann-10", alarmEnabled = false)
            val list = ann.get("/devices").decode<DeviceList>()
            assertEquals(3, list.activeAlarmDevices)
            // Explicit revocation frees a slot (명시 철회 후 새 기기 활성화).
            val victim = list.devices.first { it.alarmEnabled }.deviceId
            ann.delete("/devices/$victim").expect(HttpStatusCode.NoContent)
            device("ann", installation = "install-ann-9").expect(HttpStatusCode.Created)
        }
    }

    @Test fun pushTokenMovesBetweenAccountsAndIsNeverReturned() = TestEnv().use { env ->
        env.http {
            val ann = user("ann", installation = "shared-phone-1", pushToken = false)
            ann.patch("/devices/${ann.deviceId}", """{"pushToken":"same-physical-token-0123456789"}""").expect(HttpStatusCode.OK)
            val bob = user("bob", installation = "shared-phone-1", pushToken = false)
            bob.patch("/devices/${bob.deviceId}", """{"pushToken":"same-physical-token-0123456789"}""").expect(HttpStatusCode.OK)
            // One token routes to one device row only: Ann's row lost it (no cross-account delivery).
            assertEquals(false, ann.get("/devices").decode<DeviceList>().devices.single().hasPushToken)
            assertEquals(true, bob.get("/devices").decode<DeviceList>().devices.single().hasPushToken)
            // Other users' devices are invisible (404), never modifiable.
            bob.patch("/devices/${ann.deviceId}", """{"pushToken":"stolen-token-0123456789"}""").expect(HttpStatusCode.NotFound)
            bob.delete("/devices/${ann.deviceId}").expect(HttpStatusCode.NotFound)
        }
    }

    @Test fun logoutAndRevokeAllInvalidateSessions() = TestEnv().use { env ->
        env.http {
            val phone = user("ann", installation = "phone-ann-1")
            val tablet = login("ann", installation = "tablet-ann-1")
            phone.post("/sessions/revoke", """{"scope":"CURRENT"}""").expect(HttpStatusCode.NoContent)
            phone.get("/devices").expect(HttpStatusCode.Unauthorized)
            tablet.get("/devices").expect(HttpStatusCode.OK)
            val phone2 = login("ann", installation = "phone-ann-1")
            tablet.post("/sessions/revoke", """{"scope":"ALL"}""").expect(HttpStatusCode.NoContent)
            phone2.get("/devices").expect(HttpStatusCode.Unauthorized)
            tablet.get("/devices").expect(HttpStatusCode.Unauthorized)
            // A fresh login after ALL gets a new account epoch session and works.
            login("ann", installation = "phone-ann-1").get("/devices").expect(HttpStatusCode.OK)
            val journal = env.db.blockingTx { sqlQuery("SELECT kind FROM revocation_journal ORDER BY seq") { it.getString(1) } }
            assertTrue("SESSION_REVOKED" in journal && "ACCOUNT_SESSIONS_REVOKED" in journal, "$journal")
        }
    }

    @Test fun webSessionNeedsCsrfAndOriginAndCannotReceiveAlarms() = TestEnv().use { env ->
        env.http {
            enroll("ann")
            val web = web("ann")
            web.get("/devices").expect(HttpStatusCode.OK)
            web.call(HttpMethod.Post, "/groups", """{"name":"G"}""", csrf = null).expect(HttpStatusCode.Forbidden, "CSRF_REQUIRED")
            web.call(HttpMethod.Post, "/groups", """{"name":"G"}""", csrf = "0".repeat(64)).expect(HttpStatusCode.Forbidden, "CSRF_REQUIRED")
            web.call(HttpMethod.Post, "/groups", """{"name":"G"}""", extra = mapOf("Origin" to "https://evil.example")).expect(HttpStatusCode.Forbidden, "ORIGIN_DENIED")
            web.call(HttpMethod.Post, "/groups", """{"name":"G"}""", extra = mapOf("Origin" to "https://app.example")).expect(HttpStatusCode.Created)
            web.patch("/devices/${web.deviceId}", """{"alarmEnabled":true}""").expect(HttpStatusCode.UnprocessableEntity, "WEB_CANNOT_RECEIVE_ALARMS")
            // A cookie is not accepted as a bearer token and vice versa.
            call(HttpMethod.Get, "/devices", token = web.cookie).expect(HttpStatusCode.Unauthorized)
        }
    }

    @Test fun reauthWindowGuardsRightsEndpoints() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            ann.get("/account/data").expect(HttpStatusCode.Unauthorized, "REAUTH_REQUIRED")
            val old = env.clock.now().epochSeconds - 11 * 60 // Google sign-in older than the 10-minute window
            ann.post("/sessions/reauth", """{"idToken":"dev:ann:$old"}""", idem = null).expect(HttpStatusCode.Unauthorized, "REAUTH_STALE")
            ann.post("/sessions/reauth", """{"idToken":"dev:bob"}""", idem = null).expect(HttpStatusCode.Forbidden, "REAUTH_SUBJECT_MISMATCH")
            ann.post("/sessions/reauth", """{"idToken":"dev:ann"}""", idem = null).expect(HttpStatusCode.OK)
            ann.get("/account/data").expect(HttpStatusCode.OK)
            env.clock.advance(11.minutes)
            ann.get("/account/data").expect(HttpStatusCode.Unauthorized, "REAUTH_REQUIRED")
        }
    }

    @Test fun preferencesUseRevisionAndIdempotencyKeys() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            val body = """{"uiLanguage":"en","displayZoneId":"America/Los_Angeles","hourCycle":"H12","baseRevision":"1"}"""
            val key = newKey()
            val first = ann.patch("/account/preferences", body, idem = key).expect(HttpStatusCode.OK)
            val replay = ann.patch("/account/preferences", body, idem = key).expect(HttpStatusCode.OK)
            assertEquals(first.body, replay.body)
            assertEquals("true", replay.headers["Idempotency-Replayed"])
            ann.patch("/account/preferences", body.replace("en", "ko"), idem = key).expect(HttpStatusCode.Conflict, "IDEMPOTENCY_CONFLICT")
            ann.patch("/account/preferences", body).expect(HttpStatusCode.Conflict, "REVISION_CONFLICT")
            ann.patch("/account/preferences", body, idem = null).expect(HttpStatusCode.BadRequest, "IDEMPOTENCY_KEY_REQUIRED")
            assertNotEquals(first.str("profileRevision"), "1")
        }
    }
}
