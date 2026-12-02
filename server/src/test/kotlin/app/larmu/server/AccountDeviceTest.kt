package app.larmu.server

import app.larmu.shared.protocol.DeviceList
import app.larmu.shared.protocol.DeviceLoginResponse
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import app.larmu.server.db.sqlQuery
import app.larmu.server.db.sqlUpdate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** FR-003/004/016/026, PRD 6.4 세션, 7.2 enroll/devices/sessions. */
class AccountDeviceTest {
    /**
     * PRD rev 9 (user decision 2026-11-29): no age check in the app — who may use it is in the terms. An account needs Google only;
     * an older app's `age16Confirmed=true` (with its policy version) is still accepted and kept, so that app reads its profile as
     * before. Nothing else about age is asked or stored.
     */
    @Test fun enrollNeedsGoogleButNoAgeCheck() = TestEnv().use { env ->
        env.http {
            // A valid Firebase identity alone never creates a service account or a session (FR-003).
            device("ann").expect(HttpStatusCode.Forbidden, "ENROLLMENT_REQUIRED")
            call(HttpMethod.Post, "/account/enroll", """{"idToken":"dev:ann:0:password","termsVersion":"1",
                "privacyVersion":"1","displayName":"Ann","uiLanguage":"ko","formatLocale":"ko-KR","displayZoneId":"Asia/Seoul"}""")
                .expect(HttpStatusCode.Forbidden, "GOOGLE_SIGN_IN_REQUIRED")
            val profile = enroll("ann").expect(HttpStatusCode.OK)
            assertTrue("age16ConfirmedAt" !in profile.body && "agePolicyVersion" !in profile.body, profile.body)
            assertTrue("birth" !in profile.body.lowercase())
            assertTrue("age16ConfirmedAt" !in enroll("bob", age = false).expect(HttpStatusCode.OK).body, "a false is no longer refused, and not kept")
            // An older app: accepted, and what it confirmed is kept (its profile model still expects the field).
            val old = enroll("old", age = true).expect(HttpStatusCode.OK)
            assertTrue("\"age16ConfirmedAt\"" in old.body && "\"agePolicyVersion\":\"2026-10\"" in old.body, old.body)
            // Signing up again from a new client keeps it (existing values are kept, never cleared).
            assertEquals(old.str("age16ConfirmedAt"), enroll("old").expect(HttpStatusCode.OK).str("age16ConfirmedAt"))
            // An older app on an account made without the check fills it in (review 3); a value already there is not moved.
            env.clock.advance(1.minutes)
            val filled = enroll("ann", age = true).expect(HttpStatusCode.OK)
            assertTrue("\"agePolicyVersion\":\"2026-10\"" in filled.body, filled.body)
            assertEquals(old.str("age16ConfirmedAt"), enroll("old", age = true).expect(HttpStatusCode.OK).str("age16ConfirmedAt"))
            // true without a policy version: accepted, nothing kept (an older app always sends both).
            fun body(subject: String, age: String) = """{"idToken":"dev:$subject",$age"termsVersion":"1","privacyVersion":"1","displayName":"D",""" +
                """"uiLanguage":"ko","formatLocale":"ko-KR","displayZoneId":"Asia/Seoul"}"""
            val noVersion = call(HttpMethod.Post, "/account/enroll", body("dan", "\"age16Confirmed\":true,")).expect(HttpStatusCode.OK)
            assertTrue("age16ConfirmedAt" !in noVersion.body, noVersion.body)
            // A malformed policy version is still refused (the same rule as the terms and privacy versions).
            call(HttpMethod.Post, "/account/enroll", body("eve", "\"age16Confirmed\":true,\"agePolicyVersion\":\"no spaces allowed\","))
                .expect(HttpStatusCode.BadRequest, "INVALID_POLICY_VERSION")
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

    /**
     * 2026-12-02 devices cleanup: the same app reinstalled on the same phone (a new installationId, the same install key) is that
     * phone's device again — receiving as it was, not one more of the plan's devices, even with the plan full; the earlier
     * installation's session ends. A key alone links nothing else: another key, another platform, another account or a removed
     * row adds a device as before, and only a keyed hash is stored.
     */
    @Test fun reinstalledAppTakesItsDeviceOver() = TestEnv().use { env ->
        env.http {
            enroll("ann")
            fun Res.signedIn() = expect(HttpStatusCode.Created).decode<DeviceLoginResponse>()
            val key = "a".repeat(64)
            val first = device("ann", installation = "install-ann-1", installKey = key).signedIn()
            device("ann", installation = "install-ann-2").signedIn(); device("ann", installation = "install-ann-3").signedIn()
            val oldToken = first.session.sessionToken
            assertEquals(3, Actor(this, "ann", first.session.userId, first.device.deviceId, token = oldToken).get("/devices").decode<DeviceList>().activeAlarmDevices)
            // Reinstalled (the plan is full): the same row, receiving as it was, a new epoch; the old session is over.
            val again = device("ann", installation = "install-ann-1b", installKey = key, pushToken = null).signedIn()
            assertEquals(first.device.deviceId, again.device.deviceId)
            assertEquals(true, again.device.alarmEnabled)
            assertEquals(false, again.device.hasPushToken, "the earlier installation's push address is not kept")
            assertTrue(again.session.sessionEpoch > first.session.sessionEpoch)
            val list = Actor(this, "ann", again.session.userId, again.device.deviceId, token = again.session.sessionToken).get("/devices").expect(HttpStatusCode.OK).decode<DeviceList>()
            assertEquals(3, list.devices.size); assertEquals(3, list.activeAlarmDevices)
            Actor(this, "ann", first.session.userId, first.device.deviceId, token = oldToken).get("/devices").expect(HttpStatusCode.Unauthorized)
            // Another platform with the same key: its own device, and neither takes the other's key away — the phone's next
            // reinstall still finds the phone's row, the other platform's next one its own.
            val ios = device("ann", installation = "install-ann-ios", platform = "IOS", installKey = key, alarmEnabled = false).signedIn()
            assertNotEquals(first.device.deviceId, ios.device.deviceId)
            assertEquals(first.device.deviceId, device("ann", installation = "install-ann-1d", installKey = key).signedIn().device.deviceId)
            assertEquals(ios.device.deviceId, device("ann", installation = "install-ann-ios-b", platform = "IOS", installKey = key, alarmEnabled = false).signedIn().device.deviceId)
            fun keyOf(id: String): String? = env.db.blockingTx { sqlQuery("SELECT install_key_hash FROM devices WHERE id = ?", java.util.UUID.fromString(id)) { it.getString(1) }.single() }
            assertNotNull(keyOf(first.device.deviceId)); assertEquals(keyOf(first.device.deviceId), keyOf(ios.device.deviceId), "each platform's row keeps the key")
            // Its own installation later: the same device, as before.
            val later = device("ann", installation = "install-ann-1d", installKey = key).signedIn()
            assertEquals(first.device.deviceId, later.device.deviceId)
            val ann = Actor(this, "ann", later.session.userId, later.device.deviceId, token = later.session.sessionToken)
            // Another key, or none: a new installation as before (the plan is full, so it signs in without receiving).
            device("ann", installation = "install-ann-4", installKey = "b".repeat(64)).expect(HttpStatusCode.UnprocessableEntity, "DEVICE_LIMIT_EXCEEDED")
            assertNotEquals(first.device.deviceId, device("ann", installation = "install-ann-4", installKey = "b".repeat(64), alarmEnabled = false).signedIn().device.deviceId)
            // Another account with the same key: its own device, nothing of ann's moves.
            enroll("bob")
            val bob = device("bob", installation = "install-bob-1", installKey = key).signedIn()
            assertNotEquals(first.device.deviceId, bob.device.deviceId)
            assertEquals(5, ann.get("/devices").decode<DeviceList>().devices.size)
            // A removed device is not taken over: the reinstall after it is a new device.
            val tablet = login("ann", installation = "install-ann-2")
            tablet.delete("/devices/${first.device.deviceId}").expect(HttpStatusCode.NoContent)
            val fresh = device("ann", installation = "install-ann-1c", installKey = key).signedIn()
            assertNotEquals(first.device.deviceId, fresh.device.deviceId)
            // The removed row gave its key up (one live row per key and platform); the other platform kept its own.
            assertNull(keyOf(first.device.deviceId)); assertEquals(keyOf(fresh.device.deviceId), keyOf(ios.device.deviceId))
            // Malformed keys are refused like a malformed installation; only the keyed hash is stored.
            device("ann", installation = "install-ann-5", installKey = "short").expect(HttpStatusCode.BadRequest, "INVALID_INSTALL_KEY")
            val stored = env.db.blockingTx { sqlQuery("SELECT install_key_hash FROM devices WHERE id = ?", java.util.UUID.fromString(fresh.device.deviceId)) { it.getString(1) }.single() }
            assertNotEquals(key, stored)
            assertEquals(64, stored.length)
        }
    }

    /** S1-d4: a re-login without alarmEnabled keeps the stored receiving (an off from elsewhere stays off); new installations start off. */
    @Test fun reloginWithoutAlarmEnabledKeepsTheStoredReceiving() = TestEnv().use { env ->
        env.http {
            enroll("ann")
            fun Res.signedIn() = expect(HttpStatusCode.Created).decode<DeviceLoginResponse>()
            // A new installation without the value is not receiving: activated only after the user confirms (PRD 3.1).
            val fresh = device("ann", installation = "install-ann-1", alarmEnabled = null).signedIn()
            assertEquals(false, fresh.device.alarmEnabled)
            assertEquals(true, device("ann", installation = "install-ann-1", alarmEnabled = true).signedIn().device.alarmEnabled)
            assertEquals(true, device("ann", installation = "install-ann-1", alarmEnabled = null).signedIn().device.alarmEnabled)
            // Another device switches it off; the app then renews its session without the value: it stays off (I1).
            val tablet = login("ann", installation = "install-ann-2")
            tablet.patch("/devices/${fresh.device.deviceId}", """{"alarmEnabled":false}""").expect(HttpStatusCode.OK)
            assertEquals(false, device("ann", installation = "install-ann-1", alarmEnabled = null).signedIn().device.alarmEnabled)
            // Explicit values still apply both ways.
            assertEquals(true, device("ann", installation = "install-ann-1", alarmEnabled = true).signedIn().device.alarmEnabled)
            assertEquals(false, device("ann", installation = "install-ann-1", alarmEnabled = false).signedIn().device.alarmEnabled)
            // A removed installation that signs in again without the value starts off.
            device("ann", installation = "install-ann-1", alarmEnabled = true).signedIn()
            tablet.delete("/devices/${fresh.device.deviceId}").expect(HttpStatusCode.NoContent)
            assertEquals(false, device("ann", installation = "install-ann-1", alarmEnabled = null).signedIn().device.alarmEnabled)
        }
    }

    /** S1-d4: only switching on is checked against the plan; keeping (absent value) never is, even above a lowered limit. */
    @Test fun onlySwitchingOnCountsAgainstTheDeviceLimit() = TestEnv().use { env ->
        env.http {
            val ann = user("ann", installation = "install-ann-1")
            login("ann", installation = "install-ann-2"); login("ann", installation = "install-ann-3")
            fun Res.signedIn() = expect(HttpStatusCode.Created).decode<DeviceLoginResponse>()
            // Three receive (FREE): a fourth without the value signs in and renews, not receiving; switching on is the 422.
            assertEquals(false, device("ann", installation = "install-ann-4", alarmEnabled = null).signedIn().device.alarmEnabled)
            assertEquals(false, device("ann", installation = "install-ann-4", alarmEnabled = null).signedIn().device.alarmEnabled)
            device("ann", installation = "install-ann-4", alarmEnabled = true).expect(HttpStatusCode.UnprocessableEntity, "DEVICE_LIMIT_EXCEEDED")
            // Above a lowered limit (PAID 5 → FREE 3): receiving devices renew without the value and keep receiving, no 422.
            env.db.blockingTx { sqlUpdate("UPDATE users SET plan = 'PAID' WHERE id = ?", java.util.UUID.fromString(ann.userId)) }
            assertEquals(true, device("ann", installation = "install-ann-4", alarmEnabled = true).signedIn().device.alarmEnabled)
            env.db.blockingTx { sqlUpdate("UPDATE users SET plan = 'FREE' WHERE id = ?", java.util.UUID.fromString(ann.userId)) }
            val kept = device("ann", installation = "install-ann-4", alarmEnabled = null).signedIn()
            assertEquals(true, kept.device.alarmEnabled)
            assertEquals(true, device("ann", installation = "install-ann-1", alarmEnabled = true).signedIn().device.alarmEnabled)
            val list = call(HttpMethod.Get, "/devices", token = kept.session.sessionToken).expect(HttpStatusCode.OK).decode<DeviceList>()
            assertEquals(4 to 3, list.activeAlarmDevices to list.alarmDeviceLimit)
            // A fifth installation without the value is still welcome, not receiving.
            assertEquals(false, device("ann", installation = "install-ann-5", alarmEnabled = null).signedIn().device.alarmEnabled)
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
