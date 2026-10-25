package app.larmu.server

import app.larmu.server.db.sqlQuery
import app.larmu.server.db.sqlUpdate
import app.larmu.server.push.FcmAddress
import app.larmu.server.push.PushMessage
import app.larmu.server.push.PushResult
import app.larmu.server.push.fcmMessage
import app.larmu.shared.protocol.ApiError
import app.larmu.shared.protocol.ApiStatus
import app.larmu.shared.protocol.Priority
import app.larmu.shared.protocol.SessionRevokeReason
import com.google.firebase.messaging.Message
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode.Companion.Accepted
import io.ktor.http.HttpStatusCode.Companion.NoContent
import io.ktor.http.HttpStatusCode.Companion.OK
import io.ktor.http.HttpStatusCode.Companion.Unauthorized
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** S1-d5 (docs/s1-verification.md 14.11): FCM by Firebase installation ID, and every explicit session end says why. */
class S1d5Test {
    private fun Res.revoked(reason: String) = expect(Unauthorized, "SESSION_REVOKED").also {
        assertEquals(reason, decode<ApiError>().reason, body)
        assertTrue(ApiStatus.revokedSession(status.value, code))
    }

    private fun Res.renewable() = expect(Unauthorized, "UNAUTHENTICATED").also {
        assertNull(decode<ApiError>().reason, body)
        assertFalse(ApiStatus.revokedSession(status.value, code))
    }

    /** The SESSION_REVOKED pushes queued for [deviceId], as stored (payload JSON). */
    private fun TestEnv.revokedPushes(deviceId: String) = db.blockingTx {
        sqlQuery("""SELECT e.payload FROM sync_events e JOIN delivery_outbox o ON o.event_id = e.event_id
                    WHERE e.type = 'SESSION_REVOKED' AND o.device_id = ?::uuid ORDER BY e.event_seq""", deviceId) { it.getString(1) }
    }

    @Test fun fidsGoToFidAndOlderRegistrationTokensToToken() {
        val fid = "cK3xQ9_-aB7dEfGhIjKlMn"
        assertEquals(22, fid.length)
        assertTrue(listOf(fid, "d" + "A".repeat(21), "e" + "_".repeat(10) + "-".repeat(11), "f" + "9".repeat(21)).all(FcmAddress::isFid))
        val notFids = listOf(
            "aK3xQ9_-aB7dEfGhIjKlMn", "gK3xQ9_-aB7dEfGhIjKlMn", // header bits other than 0111
            "cK3xQ9_-aB7dEfGhIjKlM", "cK3xQ9_-aB7dEfGhIjKlMnO", // 21 / 23 characters
            "cK3xQ9+/aB7dEfGhIjKlMn", // not URL-safe
            "fKq3x9:APA91bHPRgkF2-Kd1v0nW3jT8x7Qz4mN5pL6rS7tU8vW9xY0zA1bC2dE3fG4hI5jK6lM7nO8pQ9rS0tU1vW2xY3zA4bC5dE6fG7hI8jK9lM0nO1pQ2rS3tU4",
        )
        assertTrue(notFids.none(FcmAddress::isFid), notFids.filter(FcmAddress::isFid).toString())
        fun target(address: String): Pair<Any?, Any?> {
            val m = fcmMessage(PushMessage(address, mapOf("k" to "v"), Priority.NORMAL, 60.seconds, "SYNC_FETCH_HINT"))
            fun get(name: String) = Message::class.java.getDeclaredMethod(name).apply { isAccessible = true }.invoke(m)
            return get("getFid") to get("getToken")
        }
        assertEquals(fid to null, target(fid))
        assertEquals(null to notFids.last(), target(notFids.last()))
    }

    @Test fun everyExplicitEndOfANativeSessionSaysWhy() = TestEnv().use { env ->
        env.http {
            val phone = user("ann", installation = "phone-ann-1")
            val tablet = login("ann", installation = "tablet-ann-1")
            // Removed from another device: the phone's next request and its SESSION_REVOKED push both say so.
            tablet.delete("/devices/${phone.deviceId}").expect(NoContent)
            phone.get("/devices").revoked(SessionRevokeReason.DEVICE_REMOVED)
            phone.get("/sync").revoked(SessionRevokeReason.DEVICE_REMOVED)
            assertTrue(env.revokedPushes(phone.deviceId).single().contains("\"reason\":\"DEVICE_REMOVED\""))
            // The same installation's newer login replaces its own session: the old token stays a renewable 401.
            val again = login("ann", installation = "phone-ann-1")
            val renewed = login("ann", installation = "phone-ann-1")
            again.get("/devices").renewable()
            // Signing this device out.
            renewed.post("/sessions/revoke", """{"scope":"CURRENT"}""").expect(NoContent)
            renewed.get("/devices").revoked(SessionRevokeReason.SIGNED_OUT)
            // Sign out everywhere from the tablet: the tablet itself signed out, every other session (phone, browser) remotely.
            val phone2 = login("ann", installation = "phone-ann-1")
            val browser = web("ann")
            tablet.post("/sessions/revoke", """{"scope":"ALL"}""").expect(NoContent)
            tablet.get("/devices").revoked(SessionRevokeReason.SIGNED_OUT)
            phone2.get("/devices").revoked(SessionRevokeReason.REMOTE_SIGN_OUT)
            browser.get("/devices").revoked(SessionRevokeReason.REMOTE_SIGN_OUT)
            assertTrue(env.revokedPushes(phone.deviceId).last().contains("\"reason\":\"REMOTE_SIGN_OUT\""))
            // A token presented through the other channel, an unknown token, an expired session: plain 401, nothing revealed.
            call(HttpMethod.Get, "/devices", cookie = phone2.token).renewable()
            call(HttpMethod.Get, "/devices", token = "las_" + "x".repeat(43)).renewable()
            val fresh = login("ann", installation = "phone-ann-1")
            env.clock.advance(91.days)
            fresh.get("/devices").renewable()
        }
    }

    @Test fun accountDeletionEndsTheOtherDevicesWithItsReason() = TestEnv().use { env ->
        env.http {
            val phone = user("ann", installation = "phone-ann-1")
            val tablet = login("ann", installation = "tablet-ann-1")
            phone.post("/sessions/reauth", """{"idToken":"dev:ann"}""", idem = null).expect(OK)
            phone.post("/account/deletion", """{"confirm":true}""").expect(Accepted)
            tablet.get("/devices").revoked(SessionRevokeReason.ACCOUNT_DELETED)
            phone.get("/devices").revoked(SessionRevokeReason.ACCOUNT_DELETED)
            assertTrue(env.revokedPushes(tablet.deviceId).single().contains("\"reason\":\"ACCOUNT_DELETED\""))
        }
    }

    /** S1-d5 review L1: a restored account deletion re-applies as ACCOUNT_DELETED, also where its DEVICE_REVOKED entries came first. */
    @Test fun aReappliedAccountDeletionSaysAccountDeleted() = TestEnv().use { env ->
        env.http {
            val phone = user("ann", installation = "phone-ann-1")
            val tablet = login("ann", installation = "tablet-ann-1")
            phone.post("/sessions/reauth", """{"idToken":"dev:ann"}""", idem = null).expect(OK)
            phone.post("/account/deletion", """{"confirm":true}""").expect(Accepted)
            env.db.blockingTx { with(env.api.rights) { exportJournal(env.journalDir) } }
            val entries = env.api.rights.readJournal(env.journalDir)
            assertTrue(entries.map { it.kind }.let { k -> k.indexOf("DEVICE_REVOKED") in 0 until k.indexOf("ACCOUNT_DELETED") }, "$entries")
            // Restore to before the deletion: the account active, both sessions alive.
            val ann = java.util.UUID.fromString(phone.userId)
            env.db.blockingTx {
                sqlUpdate("UPDATE users SET deletion_status = 'ACTIVE', deletion_requested_at = NULL, account_epoch = account_epoch - 1 WHERE id = ?", ann)
                sqlUpdate("UPDATE sessions SET revoked_at = NULL, revoked_reason = NULL WHERE user_id = ?", ann)
                sqlUpdate("UPDATE devices SET revoked_at = NULL, session_epoch = session_epoch - 1 WHERE user_id = ?", ann)
            }
            tablet.get("/devices").expect(OK)
            env.db.blockingTx { with(env.api.rights) { reapply(entries, env.api.accounts) } }
            tablet.get("/devices").revoked(SessionRevokeReason.ACCOUNT_DELETED)
            phone.get("/devices").revoked(SessionRevokeReason.ACCOUNT_DELETED)
        }
    }

    private fun TestEnv.hasAddress(deviceId: String) =
        db.blockingTx { sqlQuery("SELECT push_token_hash IS NOT NULL FROM devices WHERE id = ?::uuid", deviceId) { it.getBoolean(1) } }.single()

    /**
     * I2 review: after a session ends, the device's FCM address carries nothing for that account but its SESSION_REVOKED — other
     * messages are dropped at send time (no live session / stale epoch) — and the address goes once that push is delivered or
     * given up (S1-d5: given up too). Signing this device out drops it at once.
     */
    @Test fun anEndedSessionsAddressCarriesOnlyItsSessionRevoked() = TestEnv().use { env ->
        env.http {
            val owner = user("own")
            val phone = user("ann", installation = "phone-ann-1"); val tablet = login("ann", installation = "tablet-ann-1")
            val phoneAddress = "fcm-token-ann-phone-ann-1-0123456789"
            val g = owner.createGroup(); phone.join(owner.invite(g)).expect(OK)
            env.worker().drain()
            owner.groupAlarm(g, "Before") // queued for Ann's devices under the sessions about to end
            tablet.post("/sessions/revoke", """{"scope":"ALL"}""").expect(NoContent)
            assertFalse(env.hasAddress(tablet.deviceId), "the device that signed out drops its address at once")
            assertTrue(env.hasAddress(phone.deviceId), "kept for its SESSION_REVOKED")
            owner.groupAlarm(g, "After")
            env.push.behaviour = { m -> if (m.eventType == "SESSION_REVOKED") PushResult.Terminal("INVALID_ARGUMENT", tokenInvalid = false) else PushResult.Sent }
            env.worker().drain()
            assertEquals(listOf("SESSION_REVOKED"), env.push.attempts.filter { it.token == phoneAddress }.map { it.eventType }.distinct())
            val dropped = env.db.blockingTx {
                sqlQuery("""SELECT o.error_code FROM delivery_outbox o JOIN sync_events e ON e.event_id = o.event_id
                            WHERE o.device_id = ?::uuid AND e.type <> 'SESSION_REVOKED'""", phone.deviceId) { it.getString(1) }
            }
            assertTrue(dropped.isNotEmpty() && dropped.all { it in setOf("SESSION_STALE", "NO_ACTIVE_SESSION") }, "$dropped")
            assertFalse(env.hasAddress(phone.deviceId), "given up, the address goes as after a delivery")
        }
    }

    /** I2 review: the next account on the same installation takes the address over; the old row can no longer route to it. */
    @Test fun theNextAccountOnTheInstallationTakesTheAddress() = TestEnv().use { env ->
        env.http {
            val phone = user("ann", installation = "phone-ann-1"); val tablet = login("ann", installation = "tablet-ann-1")
            val address = "fcm-token-ann-phone-ann-1-0123456789"
            tablet.delete("/devices/${phone.deviceId}").expect(NoContent)
            assertTrue(env.hasAddress(phone.deviceId), "kept for its SESSION_REVOKED")
            enroll("bob").expect(OK)
            device("bob", installation = "phone-ann-1", pushToken = address).expect(io.ktor.http.HttpStatusCode.Created)
            assertFalse(env.hasAddress(phone.deviceId), "one address routes to one row only")
            env.worker().drain()
            assertTrue(env.push.attempts.none { it.token == address && it.eventType == "SESSION_REVOKED" }, "${env.push.attempts}")
        }
    }

    /**
     * S1-d5 review M2: a revocation push delivered or given up after the installation signed in again leaves the row's address
     * alone — a new one or the same one (the app uploads once per account, device and address). Without a re-login it still goes.
     */
    @Test fun aReloginKeepsItsAddressWhatTheOldRevocationPushComesTo() = TestEnv().use { env ->
        env.http {
            val phone = user("ann", installation = "phone-ann-1")
            val fresh = "fcm-token-ann-new-address-0123456789"
            suspend fun signOutEverywhereFromTheTablet() =
                login("ann", installation = "tablet-ann-1").post("/sessions/revoke", """{"scope":"ALL"}""").expect(NoContent)
            fun revokedAttempts() = env.push.attempts.count { it.eventType == "SESSION_REVOKED" }
            for (outcome in listOf<PushResult>(PushResult.Terminal("INVALID_ARGUMENT", tokenInvalid = false), PushResult.Retry("UNAVAILABLE"), PushResult.Sent)) {
                env.push.behaviour = { m -> if (m.eventType == "SESSION_REVOKED") outcome else PushResult.Sent }
                for (address in listOf(fresh, fresh)) { // a new address, then the same one again
                    signOutEverywhereFromTheTablet()
                    device("ann", installation = "phone-ann-1", pushToken = address).expect(io.ktor.http.HttpStatusCode.Created)
                    val before = revokedAttempts()
                    env.worker().drain()
                    if (outcome is PushResult.Retry) repeat(10) { env.clock.advance(11.minutes); env.worker().drain() } // retries run out (backoff ≤ 10 min)
                    assertTrue(revokedAttempts() > before, "the old revocation push was tried ($outcome)")
                    assertTrue(env.hasAddress(phone.deviceId), "kept after a re-login ($outcome)")
                }
            }
            // Control: no re-login, the address goes once its revocation push is through.
            signOutEverywhereFromTheTablet()
            env.worker().drain()
            assertFalse(env.hasAddress(phone.deviceId))
        }
    }
}
