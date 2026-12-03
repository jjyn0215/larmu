package app.larmu.server

import app.larmu.server.db.sqlQuery
import app.larmu.shared.protocol.ActionResponse
import app.larmu.shared.protocol.SessionRevokeReason
import app.larmu.shared.protocol.SyncPage
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * M10 L3: the desktop app is a native ringing device like Android (U3: GROUP as on Android) — it reports execution and ACKs,
 * acts SELF and GROUP, and its RINGING report is evidence for a remote snooze. iOS stays refused; a removed desktop gets the
 * durable SESSION_REVOKED event, with no FCM row (it has no token).
 */
class DesktopActorTest {
    private suspend fun Http.desktop(subject: String, alarmEnabled: Boolean = true) =
        login(subject, installation = "desktop-$subject-1", alarmEnabled = alarmEnabled, pushToken = false, platform = "DESKTOP")

    @Test fun desktopReportsAcksAndActsSelfAndGroup() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob")
            val g = owner.createGroup()
            bob.join(owner.invite(g)).expect(HttpStatusCode.OK)
            val a = owner.groupAlarm(g)
            owner.participate(a).expect(HttpStatusCode.OK)
            bob.participate(a).expect(HttpStatusCode.OK)
            env.clock.current = FIRST_PLANNED + 30.seconds
            val pc = desktop("own")
            // ACKs and execution reports.
            pc.post("/sync/acks", """{"acks":[]}""", idem = null).expect(HttpStatusCode.OK)
            pc.ringing(a, seq = 1).expect(HttpStatusCode.OK)
            // Bob's phone rings, so the desktop's GROUP snooze reaches it (30-second RINGING evidence).
            bob.ringing(a, seq = 1).expect(HttpStatusCode.OK)
            val snooze = pc.act(a, "SNOOZE", "CONSENTED_GROUP", at = env.clock.now()).expect(HttpStatusCode.OK).decode<ActionResponse>()
            assertEquals("ACCEPTED", snooze.fanOut.status)
            assertEquals(1, snooze.fanOut.targeted, "bob consented and rings")
            assertTrue(bob.get("/sync?cursor=0&limit=100").decode<SyncPage>().events.any { it["type"]!!.jsonPrimitive.content == "SNOOZE_OCCURRENCE" })
            // SELF dismiss from the desktop.
            val dismiss = pc.act(a, "DISMISS", base = snooze.state.revision, at = env.clock.now()).expect(HttpStatusCode.OK).decode<ActionResponse>()
            assertEquals("DISMISSED", dismiss.state.kind.name)
        }
    }

    @Test fun desktopRingingCountsAsEvidenceForARemoteSnooze() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob")
            val g = owner.createGroup()
            bob.join(owner.invite(g)).expect(HttpStatusCode.OK)
            val a = owner.groupAlarm(g)
            owner.participate(a).expect(HttpStatusCode.OK)
            bob.participate(a).expect(HttpStatusCode.OK)
            env.clock.current = FIRST_PLANNED + 30.seconds
            // Bob only has a desktop ringing right now.
            desktop("bob").ringing(a, seq = 1).expect(HttpStatusCode.OK)
            val r = owner.act(a, "SNOOZE", "CONSENTED_GROUP", at = env.clock.now()).expect(HttpStatusCode.OK).decode<ActionResponse>()
            assertEquals(1, r.fanOut.targeted)
        }
    }

    @Test fun desktopWithoutAlarmsAndIosAreStillRefused() = TestEnv().use { env ->
        env.http {
            val owner = user("own")
            val a = owner.personalAlarm()
            env.clock.current = FIRST_PLANNED + 30.seconds
            val quiet = desktop("own", alarmEnabled = false)
            quiet.post("/sync/acks", """{"acks":[]}""", idem = null).expect(HttpStatusCode.Forbidden, "DEVICE_NOT_ALARM_ENABLED")
            quiet.act(a, "DISMISS", at = env.clock.now()).expect(HttpStatusCode.Forbidden, "DEVICE_NOT_ALARM_ENABLED")
            val ios = login("own", installation = "ios-own-1", pushToken = false, platform = "IOS")
            ios.post("/sync/acks", """{"acks":[]}""", idem = null).expect(HttpStatusCode.Forbidden, "PLATFORM_NOT_SUPPORTED")
            ios.act(a, "DISMISS", at = env.clock.now()).expect(HttpStatusCode.Forbidden, "PLATFORM_NOT_SUPPORTED")
            ios.ringing(a).expect(HttpStatusCode.Forbidden, "PLATFORM_NOT_SUPPORTED")
        }
    }

    @Test fun aRemovedDesktopGetsTheDurableEventWithoutAPushRow() = TestEnv().use { env ->
        env.http {
            val phone = user("ann", installation = "phone-ann-1")
            val pc = desktop("ann")
            phone.delete("/devices/${pc.deviceId}").expect(HttpStatusCode.NoContent)
            pc.get("/devices").expect(HttpStatusCode.Unauthorized, "SESSION_REVOKED")
            val events = env.db.blockingTx {
                sqlQuery("SELECT payload FROM sync_events WHERE type = 'SESSION_REVOKED' AND aggregate_id = ?::uuid", pc.deviceId) { it.getString(1) }
            }
            assertEquals(1, events.size)
            assertTrue(events.single().contains("\"reason\":\"${SessionRevokeReason.DEVICE_REMOVED}\""))
            val rows = env.db.blockingTx { sqlQuery("SELECT count(*) FROM delivery_outbox WHERE device_id = ?::uuid", pc.deviceId) { it.getLong(1) } }.single()
            assertEquals(0L, rows, "a desktop has no FCM address")
            assertEquals(null, env.db.blockingTx {
                sqlQuery("SELECT push_token_hash FROM devices WHERE id = ?", UUID.fromString(pc.deviceId)) { it.getString(1) }
            }.single())
        }
    }
}
