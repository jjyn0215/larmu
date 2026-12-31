package app.larmu.core.data.sync

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.larmu.core.data.AlarmSettings
import app.larmu.core.data.Owner
import app.larmu.core.data.RingMode
import app.larmu.core.data.account.IdTokenSource
import app.larmu.core.data.account.MemorySessionStore
import app.larmu.core.data.account.Session
import app.larmu.core.data.db.LarmuDatabase
import app.larmu.core.data.net.TombstoneDto
import app.larmu.core.data.sync.SyncFixtures.ALARM
import app.larmu.core.data.sync.SyncFixtures.ALARM2
import app.larmu.core.data.sync.SyncFixtures.DEVICE
import app.larmu.core.data.sync.SyncFixtures.GROUP
import app.larmu.core.data.sync.SyncFixtures.KEY
import app.larmu.core.data.sync.SyncFixtures.OTHER_DEVICE
import app.larmu.core.data.sync.SyncFixtures.T0
import app.larmu.core.data.sync.SyncFixtures.USER
import app.larmu.core.data.sync.SyncFixtures.binding
import app.larmu.core.data.sync.SyncFixtures.definition
import app.larmu.core.data.sync.SyncFixtures.group
import app.larmu.core.data.sync.SyncFixtures.participation
import app.larmu.core.data.sync.SyncFixtures.snapshot
import app.larmu.core.data.sync.SyncFixtures.snapshotAlarm
import app.larmu.core.logic.AlarmRules
import app.larmu.core.logic.sound.AlarmSounds
import dagger.Lazy
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Which account alarms ring on this device and how (R3-2b, ADR 0045): the server's `applyStates`, the participation's settings. */
@RunWith(RobolectricTestRunner::class)
class AccountAlarmsTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LarmuDatabase::class.java).build()
    private val ledger = AccountLedger(Lazy { db })
    private val store = MemorySessionStore()
    private val alarms = AccountAlarms(Lazy { db }, store)
    private val alice = Session("t1", USER, DEVICE, "1", "2027-03-30T00:00:00Z", IdTokenSource.DEV, "alice", "Alice", null, true, "g1")

    @Before
    fun signIn() = runTest {
        store.save(alice)
        ledger.open(KEY)
    }

    @After
    fun close() = db.close()

    private suspend fun snapshot(vararg alarms: app.larmu.core.data.net.SnapshotAlarmDto, tombstones: List<TombstoneDto> = emptyList(), epoch: Long = 3) =
        assertTrue(ledger.replace(KEY, snapshot(cursor = 1, alarms = alarms.toList(), tombstones = tombstones, groups = listOf(group(epoch = epoch)))))

    private fun groupAlarm(id: String = ALARM2, optedIn: Boolean = true, epoch: Long? = 3) = snapshotAlarm(
        definition(id = id, groupId = GROUP),
        participation = participation(id = id).copy(optedIn = optedIn, membershipEpoch = epoch),
    )

    @Test
    fun aPersonalAlarmRingsWithItsParticipationsSettingsAndTheLaterBound() = runTest {
        val from = T0.plusSeconds(60)
        val opted = T0.plusSeconds(120)
        snapshot(
            snapshotAlarm(
                definition().copy(ringableFrom = from),
                participation = participation(snooze = 10).copy(optedInAt = opted, sound = "larmu_morning"),
            ),
        )

        val ring = alarms.rings().single()

        assertEquals(ALARM, ring.id)
        assertEquals("Wake", ring.title)
        assertNotNull(ring.plan)
        assertEquals(AlarmSettings(10, "larmu_morning", RingMode.SOUND), ring.settings)
        assertEquals(Owner(USER, null), ring.owner)
        assertEquals("the later of reaching the server and opting in", opted, ring.ringableFrom)
        assertEquals("one alarm as rings has it (a plan has no equality)", ring.copy(plan = null), alarms.ring(ALARM)!!.copy(plan = null))
    }

    @Test
    fun nothingRingsWhileSignedOutNotReceivingOrOnAnotherDevicesLedger() = runTest {
        snapshot(snapshotAlarm())
        assertEquals(1, alarms.rings().size)

        store.save(alice.copy(receiving = false))
        assertTrue("not receiving: the server's alarms are off on this device", alarms.rings().isEmpty())

        store.save(alice.copy(deviceId = OTHER_DEVICE))
        assertTrue("the ledger is another device row's", alarms.rings().isEmpty())

        store.clear()
        assertTrue(alarms.rings().isEmpty())
        assertNull(alarms.ring(ALARM))
    }

    @Test
    fun thisDevicesBindingOffTakesTheAlarmOutAnotherDevicesDoesNot() = runTest {
        snapshot(snapshotAlarm(binding = binding(enabled = false)), snapshotAlarm(definition(id = ALARM2), participation = participation(id = ALARM2), binding = binding(enabled = false, device = OTHER_DEVICE, id = ALARM2)))

        assertEquals("the snapshot keeps only this device's binding", listOf(ALARM2), alarms.rings().map { it.id })
        assertNotNull("its deliveries are still taken (planned ignores the selection)", alarms.planned(ALARM, KEY))
    }

    @Test
    fun aGroupAlarmRingsOnlyOptedInAtTheGroupsCurrentEpoch() = runTest {
        snapshot(groupAlarm())
        val ring = alarms.rings().single()
        assertEquals(Owner(USER, 3), ring.owner)

        snapshot(groupAlarm(optedIn = false))
        assertTrue("opted out", alarms.rings().isEmpty())

        snapshot(groupAlarm(epoch = 2))
        assertTrue("a participation of an earlier membership", alarms.rings().isEmpty())
        assertEquals("planned keeps the participation's epoch", Owner(USER, 2), alarms.planned(ALARM2, KEY)!!.second)

        snapshot(groupAlarm(), epoch = 4)
        assertTrue("the group moved on", alarms.rings().isEmpty())
    }

    @Test
    fun aTombstoneRingsWhatItStartedOnly() = runTest {
        snapshot(tombstones = listOf(TombstoneDto(ALARM, 4, T0, T0)))

        val ring = alarms.rings().single()

        assertEquals(ALARM, ring.id)
        assertNull("no plan: nothing new", ring.plan)
        assertNull(ring.title)
        assertNull(ring.ringableFrom)
        assertNull("its deliveries find no occurrence", alarms.planned(ALARM, KEY))
    }

    @Test
    fun settingsThisAppCannotUseFallBackToTheDefaults() = runTest {
        snapshot(snapshotAlarm(participation = participation(snooze = 7).copy(sound = "Not A Sound!")))

        assertEquals(AlarmSettings(AlarmRules.DEFAULT_SNOOZE_MINUTES, AlarmSounds.DEFAULT, RingMode.SOUND), alarms.rings().single().settings)
        assertEquals("no participation: the defaults", AlarmSettings(), AccountAlarms.settingsOf(null))
    }

    @Test
    fun aPlanThisAppCannotReadRingsNothing() = runTest {
        snapshot(snapshotAlarm(definition(schedule = SyncFixtures.schedule().copy(zoneId = "Mars/Olympus"))))

        assertTrue(alarms.rings().isEmpty())
        assertNull(alarms.planned(ALARM, KEY))
    }
}
