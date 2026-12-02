package app.larmu.server

import app.larmu.shared.domain.AlarmSound
import app.larmu.shared.protocol.AlarmDto
import app.larmu.shared.protocol.ImportResult
import app.larmu.shared.protocol.ParticipationDto
import app.larmu.shared.protocol.RingPlanResponse
import io.ktor.http.HttpStatusCode.Companion.BadRequest
import io.ktor.http.HttpStatusCode.Companion.OK
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes

/**
 * docs/sound-plan.md: the sound is the member's own participation setting (V10). It defaults to wind chimes, a write without it
 * keeps it (older clients), an unknown id is refused, it reaches the browser's ring plan, and one member's choice is theirs only.
 */
class SoundTest {
    private fun body(revision: Long, sound: String? = null, snoozeMinutes: Int = 5) =
        """{"optedIn":true,"snoozeMinutes":$snoozeMinutes,"dismissScope":"SELF_DEVICES","snoozeScope":"SELF_DEVICES","allowRemoteDismiss":false,""" +
            """"allowRemoteSnooze":false,"baseRevision":"$revision"${sound?.let { ",\"sound\":\"$it\"" } ?: ""}}"""

    private suspend fun Actor.participation(alarmId: String) = get("/alarms/$alarmId").expect(OK).decode<AlarmDto>().participation!!

    @Test fun personalSoundDefaultsSetsKeepsAndRefusesUnknown() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            val a = ann.personalAlarm()
            val start = ann.participation(a)
            assertEquals(AlarmSound.DEFAULT, start.sound)

            val set = ann.put("/alarms/$a/participation", body(start.revision, "larmu_dawn_birds")).expect(OK).decode<ParticipationDto>()
            assertEquals("larmu_dawn_birds", set.sound)
            assertEquals(start.revision + 1, set.revision)

            // An older client sends no sound: only the snooze length changes.
            val kept = ann.put("/alarms/$a/participation", body(set.revision, snoozeMinutes = 10)).expect(OK).decode<ParticipationDto>()
            assertEquals("larmu_dawn_birds", kept.sound)
            assertEquals(10, kept.snoozeMinutes)

            ann.put("/alarms/$a/participation", body(kept.revision, "larmu_rain")).expect(BadRequest, "INVALID_SOUND")
            ann.put("/alarms/$a/participation", body(kept.revision, AlarmSound.SYSTEM_DEFAULT)).expect(OK)
            assertEquals(AlarmSound.SYSTEM_DEFAULT, ann.participation(a).sound)
        }
    }

    /** PRD rev 10: an import keeps the snooze length and sound chosen on the device before sign-in; only known ones. */
    @Test fun anImportKeepsTheChoicesMadeBeforeSignIn() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            fun body(importId: String, localId: String, sound: String) = """{"importId":"$importId","alarms":[{"localAlarmId":"$localId","title":"Local",""" +
                """"scheduleVersion":"1","effectiveAt":"2026-10-01T00:00:00Z","schedule":$DAILY_0700,"snoozeMinutes":10,"sound":"$sound"}]}"""
            val id = ann.post("/imports", body("aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee", "11111111-2222-4333-8444-555555555555", "larmu_blackbird"))
                .expect(OK).decode<ImportResult>().items.single().alarmId
            val p = ann.participation(id)
            assertEquals(Triple(1L, 10, "larmu_blackbird"), Triple(p.revision, p.snoozeMinutes, p.sound))
            ann.post("/imports", body("bbbbbbbb-bbbb-4ccc-8ddd-eeeeeeeeeeee", "21111111-2222-4333-8444-555555555555", "larmu_rain")).expect(BadRequest, "INVALID_SOUND")
        }
    }

    @Test fun sameSoundAgainIsNoChange() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            val a = ann.personalAlarm()
            val start = ann.participation(a)
            val same = ann.put("/alarms/$a/participation", body(start.revision, AlarmSound.DEFAULT)).expect(OK).decode<ParticipationDto>()
            assertEquals(start.revision, same.revision)
        }
    }

    @Test fun groupMembersChooseTheirOwnAndTheBrowserGetsMine() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            val bob = user("bob")
            val g = ann.createGroup()
            bob.join(ann.invite(g)).expect(OK)
            val a = ann.groupAlarm(g)
            ann.participate(a, dismiss = false, snooze = false, groupScope = false).expect(OK)
            bob.participate(a, dismiss = false, snooze = false, groupScope = false).expect(OK)

            val bobs = bob.participation(a)
            bob.put("/alarms/$a/participation", body(bobs.revision, "larmu_steel_drum")).expect(OK)
            assertEquals("larmu_steel_drum", bob.participation(a).sound)
            assertEquals(AlarmSound.DEFAULT, ann.participation(a).sound, "one member's sound is theirs only")

            val browser = ringingWeb("bob")
            env.clock.advance(1.minutes)
            val item = browser.get("/ring-plan").expect(OK).decode<RingPlanResponse>().items.first { it.alarmId == a }
            assertEquals("larmu_steel_drum", item.sound)
        }
    }
}
