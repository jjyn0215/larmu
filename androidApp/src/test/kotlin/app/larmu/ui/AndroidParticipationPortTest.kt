package app.larmu.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import app.larmu.engine.EngineHost
import app.larmu.engine.PrefsOptOuts
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.AlarmDefinition
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.LocalConsent
import app.larmu.shared.domain.Outcome
import app.larmu.shared.domain.Participation
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.ScheduleVersion
import app.larmu.shared.domain.WeekdaySet
import app.larmu.storage.AlarmDatabase
import app.larmu.storage.LocalLedger
import app.larmu.ui.platform.ConsentState
import app.larmu.ui.platform.ParticipationResult
import app.larmu.ui.platform.RingStyle
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.Clock
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A4 on Android: my part in a group alarm through the engine thread — what applies here at once and what needs the server. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidParticipationPortTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val alarm = "7c9e6679-7425-40de-944b-e07fc1f90ae7"

    @After fun reset() { EngineHost.resetForTest(); AndroidAlarmsPort.resetForTest() }

    /** What the sync (I3) would have stored: a group alarm I joined at revision 2 with remote dismiss allowed. Returns the namespace. */
    private fun joinedGroupAlarm(optedIn: Boolean = true): String {
        val ledger = LocalLedger(AlarmDatabase(AndroidSqliteDriver(AlarmDatabase.Schema, context, EngineHost.DB_NAME)))
        val s = EngineHost.get(context).call { it.session(ledger) }
        val zone = TimeZone.currentSystemDefault()
        val rule = ScheduleRule(LocalTime(7, 0), WeekdaySet.EVERY_DAY, zone.id, Clock.System.now().toLocalDateTime(zone).date)
        val group = AlarmDefinition(alarm, AlarmScope.GROUP, null, "99999999-9999-4999-8999-999999999999", "Study", 1, ScheduleVersion(1, Clock.System.now(), rule))
        assertEquals(Outcome.APPLIED, ledger.applyAlarmUpsert(s.ns, "e1", group))
        ledger.saveConsent(s.ns, LocalConsent(Participation(alarm, s.userId, optedIn, 2, 3, allowRemoteDismiss = optedIn, dismissConsentEpoch = 1)))
        EngineHost.get(context).call { it.reconcileAll("SYNC") }
        return s.ns
    }

    private fun item() = AndroidAlarmsPort.get(context).alarms.value!!.single { it.id == alarm }

    @Test fun leavingAppliesHereAtOnceAndJoiningAgainBeforeItWasSentNeedsNoServer() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val ns = joinedGroupAlarm()
        val ledger = LocalLedger(AlarmDatabase(AndroidSqliteDriver(AlarmDatabase.Schema, context, EngineHost.DB_NAME)))
        val port = AndroidParticipationPort(context, AndroidAlarmsPort.get(context))
        val start = assertNotNull(runBlocking { port.groupAlarm(alarm) })
        assertTrue(start.mine.optedIn && start.mine.allowDismiss)
        assertEquals(ConsentState.ON, start.consent[ActionType.DISMISS])

        val left = assertIs<ParticipationResult.Done>(runBlocking { port.setParticipating(alarm, false) })
        assertTrue(left.revoked, "leaving revokes the consent that was on")
        assertEquals(ConsentState.REVOKING, left.alarm.consent[ActionType.DISMISS])
        assertFalse(item().participating)
        assertNull(item().next, "it does not ring here any more")
        assertTrue(ledger.optOutPending(ns, alarm), "the opt-out is in the ledger until the server takes it (v9)")
        assertFalse(PrefsOptOuts(context).contains(ns, alarm), "not in the app preferences any more")

        val back = assertIs<ParticipationResult.Done>(runBlocking { port.setParticipating(alarm, true) })
        assertTrue(back.alarm.mine.optedIn && !back.alarm.mine.allowDismiss, "joined again; the consent stays revoked")
        assertTrue(item().participating && item().next != null)
        assertFalse(ledger.optOutPending(ns, alarm))
    }

    @Test fun aSaveAppliesHereOrNotAtAll() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        joinedGroupAlarm()
        val port = AndroidParticipationPort(context, AndroidAlarmsPort.get(context))
        val mine = runBlocking { port.groupAlarm(alarm) }!!.mine
        assertEquals(ParticipationResult.NeedsConnection, runBlocking { port.saveMySettings(alarm, mine.copy(snoozeMinutes = 10, allowSnooze = true)) },
            "the snooze length is the server's")
        assertEquals(ConsentState.OFF, runBlocking { port.groupAlarm(alarm) }!!.consent[ActionType.SNOOZE], "and nothing of that save applied")

        val saved = assertIs<ParticipationResult.Done>(runBlocking { port.saveMySettings(alarm, mine.copy(allowSnooze = true)) })
        assertEquals(ConsentState.PROVISIONAL, saved.alarm.consent[ActionType.SNOOZE])
        assertTrue(item().consentProvisional)
        val revoked = assertNotNull(runBlocking { port.revokeConsent(alarm, setOf(ActionType.SNOOZE)) })
        assertEquals(ConsentState.REVOKING, revoked.consent[ActionType.SNOOZE])
        assertFalse(item().consentProvisional)
    }

    /** A4 review L2: leaving with a scope change applies the leave and says the change was dropped. */
    @Test fun leavingDropsTheServerFieldsAndSaysSo() {
        joinedGroupAlarm()
        val port = AndroidParticipationPort(context, AndroidAlarmsPort.get(context))
        val mine = runBlocking { port.groupAlarm(alarm) }!!.mine
        val left = assertIs<ParticipationResult.Done>(runBlocking {
            port.saveMySettings(alarm, mine.copy(optedIn = false, dismissScope = app.larmu.shared.domain.ActionScope.CONSENTED_GROUP))
        })
        assertTrue(left.onlyLeft && left.revoked && !left.alarm.mine.optedIn)
        assertEquals(app.larmu.shared.domain.ActionScope.SELF_DEVICES, left.alarm.mine.dismissScope)
    }

    /** A4 review L1: with the real app-storage mark, a new engine (process restart) does not arm the left alarm again. */
    @Test fun aLeftAlarmStaysOffAfterTheProcessRestarts() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        joinedGroupAlarm()
        runBlocking { AndroidParticipationPort(context, AndroidAlarmsPort.get(context)).setParticipating(alarm, false) }
        EngineHost.resetForTest(); AndroidAlarmsPort.resetForTest()
        EngineHost.get(context).call { it.reconcileAll("PROCESS_START") }
        val port = AndroidAlarmsPort.get(context)
        port.refresh()
        EngineHost.get(context).call { }
        assertFalse(item().participating)
        assertNull(item().next, "not armed again")
    }

    /** ringmode × A4 (review M2): the group editor's ringing choice is this device's own; every mode saves and reads back as chosen. */
    @Test fun theRingingChoiceRoundTripsEveryMode() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        joinedGroupAlarm()
        val port = AndroidParticipationPort(context, AndroidAlarmsPort.get(context))
        assertEquals(RingStyle.SOUND_AND_VIBRATION, runBlocking { port.groupAlarm(alarm) }!!.mine.style, "the default")
        for (style in listOf(RingStyle.SOUND_ONLY, RingStyle.VIBRATION, RingStyle.SOUND_AND_VIBRATION)) {
            val mine = runBlocking { port.groupAlarm(alarm) }!!.mine
            val saved = assertIs<ParticipationResult.Done>(runBlocking { port.saveMySettings(alarm, mine.copy(style = style)) }, style.name)
            assertEquals(style, saved.alarm.mine.style, style.name)
            assertEquals(style, runBlocking { port.groupAlarm(alarm) }!!.mine.style, "${style.name} read back")
        }
    }

    @Test fun joiningIsTheServersWrite() {
        joinedGroupAlarm(optedIn = false)
        val port = AndroidParticipationPort(context, AndroidAlarmsPort.get(context))
        assertEquals(ParticipationResult.NeedsConnection, runBlocking { port.setParticipating(alarm, true) })
        val mine = runBlocking { port.groupAlarm(alarm) }!!.mine
        assertEquals(ParticipationResult.NeedsConnection, runBlocking { port.saveMySettings(alarm, mine.copy(optedIn = true)) })
        assertEquals(ParticipationResult.Failed, runBlocking { port.setParticipating("00000000-0000-4000-8000-000000000000", false) }, "not a group alarm here")
    }

    private val user = "00000000-0000-4000-8000-0000000000aa"
    private val device = "00000000-0000-4000-8000-0000000000d1"

    /** The account's group alarm I joined at revision 2. Returns the namespace. */
    private fun joinedOnTheAccount(): String {
        val host = EngineHost.get(context)
        host.call { it.signIn(user, "android-1", 1, device) }
        val ns = app.larmu.engine.EngineCore.accountNs(user)
        val zone = TimeZone.currentSystemDefault()
        val rule = ScheduleRule(LocalTime(7, 0), WeekdaySet.EVERY_DAY, zone.id, Clock.System.now().toLocalDateTime(zone).date)
        val group = AlarmDefinition(alarm, AlarmScope.GROUP, null, "99999999-9999-4999-8999-999999999999", "Study", 1, ScheduleVersion(1, Clock.System.now(), rule))
        host.withLedger { l ->
            l!!.applyAlarmUpsert(ns, "e1", group)
            l.saveConsent(ns, LocalConsent(Participation(alarm, user, true, 2, 3)))
        }
        host.call { it.reconcileAll("SYNC") }
        return ns
    }

    private fun openWrites(ns: String) = EngineHost.get(context).withLedger { it!!.outboxCount(ns, "PENDING") }

    /** The length and scopes of a joined alarm no longer need a connection now: they wait in the outbox and the editor shows what was chosen. */
    @Test fun theLengthOfAJoinedAlarmWaitsForTheServerAndShowsAsChosen() {
        val ns = joinedOnTheAccount()
        val port = AndroidParticipationPort(context, AndroidAlarmsPort.get(context))
        val mine = runBlocking { port.groupAlarm(alarm) }!!.mine
        val saved = assertIs<ParticipationResult.Done>(runBlocking { port.saveMySettings(alarm, mine.copy(snoozeMinutes = 10)) })
        assertEquals(10, saved.alarm.mine.snoozeMinutes)
        assertEquals(10, runBlocking { port.groupAlarm(alarm) }!!.mine.snoozeMinutes, "read back while it waits")
        assertEquals(1L, openWrites(ns))
        assertEquals(app.larmu.ui.platform.AlarmSync.WAITING, item().sync)
        assertIs<ParticipationResult.Done>(runBlocking { port.saveMySettings(alarm, saved.alarm.mine) })
        assertEquals(1L, openWrites(ns), "nothing new to write")
    }

    /** Turned off with my settings still waiting: that is leaving, at once here — not a join withdrawn. */
    @Test fun leavingWithSettingsWaitingStopsItHereAtOnce() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val ns = joinedOnTheAccount()
        val port = AndroidParticipationPort(context, AndroidAlarmsPort.get(context))
        val mine = runBlocking { port.groupAlarm(alarm) }!!.mine
        runBlocking { port.saveMySettings(alarm, mine.copy(snoozeMinutes = 10)) }
        assertTrue(item().next != null)
        val left = assertIs<ParticipationResult.Done>(runBlocking { port.setParticipating(alarm, false) })
        assertFalse(left.alarm.mine.optedIn)
        assertNull(item().next, "it does not ring here any more")
        assertTrue(EngineHost.get(context).withLedger { it!!.optOutPending(ns, alarm) })
    }

    /** While a join waits for its answer the rest of my settings wait too: the editor shows the confirmed ones until then. */
    @Test fun aJoinsAnswerComesBeforeOtherSettings() {
        joinedOnTheAccount()
        EngineHost.get(context).withLedger { it!!.saveConsent(app.larmu.engine.EngineCore.accountNs(user), LocalConsent(Participation(alarm, user, false, 3, 3))) }
        val port = AndroidParticipationPort(context, AndroidAlarmsPort.get(context))
        assertIs<ParticipationResult.Done>(runBlocking { port.setParticipating(alarm, true) })
        val mine = runBlocking { port.groupAlarm(alarm) }!!.mine
        assertEquals(ParticipationResult.NeedsConnection, runBlocking { port.saveMySettings(alarm, mine.copy(snoozeMinutes = 10)) })
    }

    /** Gemini review 2-1b: joining from the editor with a consent, refused by a 409: the editor says it was not applied, and the join goes without it. */
    @Test fun aConsentAJoinCarriedShowsAsNotAppliedWhenRefused() {
        val ns = joinedOnTheAccount()
        val out = Participation(alarm, user, false, 3, 3)
        val host = EngineHost.get(context)
        host.withLedger { it!!.saveConsent(ns, LocalConsent(out)) }
        val port = AndroidParticipationPort(context, AndroidAlarmsPort.get(context))
        val mine = runBlocking { port.groupAlarm(alarm) }!!.mine
        assertIs<ParticipationResult.Done>(runBlocking { port.saveMySettings(alarm, mine.copy(optedIn = true, allowDismiss = true)) })
        host.withLedger { l ->
            val row = l!!.due(ns, Clock.System.now() + kotlin.time.Duration.parse("1h")).single { it.kind == "ALARM_WRITE" }
            assertTrue(row.payload.contains("\"allowRemoteDismiss\":true"), row.payload)
            assertTrue(l.refuseAlarmWrite(ns, row.id, app.larmu.shared.domain.DraftPolicy.Outcome.Conflict, null, out.copy(revision = 5), Clock.System.now(), userId = user))
        }
        assertEquals(ConsentState.NOT_APPLIED, runBlocking { port.groupAlarm(alarm) }!!.consent[ActionType.DISMISS])
        host.withLedger { l ->
            val again = l!!.due(ns, Clock.System.now() + kotlin.time.Duration.parse("1h")).single { it.kind == "ALARM_WRITE" }
            assertTrue(again.payload.contains("\"allowRemoteDismiss\":false") && again.payload.contains("\"optedIn\":true"), again.payload)
        }
    }
}
