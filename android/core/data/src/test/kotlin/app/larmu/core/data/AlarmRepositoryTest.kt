package app.larmu.core.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.larmu.core.data.db.LarmuDatabase
import app.larmu.core.logic.ActionType
import app.larmu.core.logic.ring.OccurrenceStatus
import dagger.Lazy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** FR-001 on the stored side: versions, compare-and-set, the on/off switch, one-time dates, the tombstone, event replay. */
@RunWith(RobolectricTestRunner::class)
class AlarmRepositoryTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LarmuDatabase::class.java).build()
    private val repository = RoomAlarmRepository(Lazy { db })
    private val ledger = RoomLedgerStore(Lazy { db })
    private val seoul = ZoneId.of("Asia/Seoul")

    /** 2026-12-21 (Mon) 18:00 in Seoul. */
    private val monday1800 = Instant.parse("2026-12-21T09:00:00Z")

    private fun draft(time: LocalTime = LocalTime.of(7, 0), days: Set<DayOfWeek> = DayOfWeek.entries.toSet(), settings: AlarmSettings = AlarmSettings()) =
        AlarmDraft("Wake", time, days, settings)

    @After
    fun close() = db.close()

    @Test
    fun aNewAlarmIsOnFromTheMomentItWasMade() = runTest {
        val made = repository.create(draft(), seoul, monday1800.plusNanos(123_456_789))
        val stored = repository.alarm(made.id)!!
        assertEquals(made, stored)
        assertEquals(1L, stored.revision)
        assertEquals(1L, stored.current.version)
        assertEquals("stored in milliseconds, the same as written", Instant.parse("2026-12-21T09:00:00.123Z"), stored.current.effectiveAt)
        assertEquals(LocalDate.of(2026, 12, 21), stored.current.startDate)
        assertEquals(Instant.parse("2026-12-21T22:00:00Z"), stored.nextOccurrence(monday1800)!!.plannedAt)
        assertEquals(listOf(stored), repository.observeAlarms().first())
    }

    @Test
    fun aOneTimeAlarmTakesTheNextDateOfItsTime() = runTest {
        val later = repository.create(draft(LocalTime.of(19, 0), emptySet()), seoul, monday1800)
        assertEquals(LocalDate.of(2026, 12, 21), later.current.startDate)
        val passed = repository.create(draft(LocalTime.of(17, 0), emptySet()), seoul, monday1800)
        assertEquals(LocalDate.of(2026, 12, 22), passed.current.startDate)
    }

    @Test
    fun aRuleChangeIsANewVersionAndSettingsAloneAreNot() = runTest {
        val made = repository.create(draft(), seoul, monday1800)
        val settings = repository.update(made.id, 1, draft(settings = AlarmSettings(10, "larmu_blackbird", RingMode.VIBRATE_ONLY)), monday1800.plusSeconds(60))
            as EditOutcome.Saved
        assertFalse(settings.newScheduleVersion)
        assertEquals(2L, settings.alarm.revision)
        assertEquals(1, repository.alarm(made.id)!!.versions.size)
        assertEquals(RingMode.VIBRATE_ONLY, repository.alarm(made.id)!!.settings.ringMode)

        val moved = repository.update(made.id, 2, draft(LocalTime.of(8, 0)), monday1800.plusSeconds(120)) as EditOutcome.Saved
        assertTrue(moved.newScheduleVersion)
        val stored = repository.alarm(made.id)!!
        assertEquals(listOf(1L, 2L), stored.versions.map { it.version })
        assertEquals(monday1800.plusSeconds(120), stored.current.effectiveAt)
        assertEquals(Instant.parse("2026-12-21T23:00:00Z"), stored.nextOccurrence(monday1800.plusSeconds(120))!!.plannedAt)
    }

    @Test
    fun aStaleBaseConflictsAndADeletedAlarmIsGone() = runTest {
        val made = repository.create(draft(), seoul, monday1800)
        repository.update(made.id, 1, draft(LocalTime.of(8, 0)), monday1800.plusSeconds(60))
        assertEquals(EditOutcome.Conflict(2), repository.update(made.id, 1, draft(LocalTime.of(9, 0)), monday1800.plusSeconds(120)))
        assertTrue(repository.delete(made.id, 2, monday1800.plusSeconds(180)) is EditOutcome.Saved)
        assertEquals(EditOutcome.Gone, repository.update(made.id, 3, draft(), monday1800.plusSeconds(240)))
        assertEquals(EditOutcome.Gone, repository.setEnabled(made.id, true, monday1800.plusSeconds(240)))
        assertEquals(emptyList<LocalAlarm>(), repository.observeAlarms().first())
        assertEquals("the tombstone stays for the reconcile", monday1800.plusSeconds(180), repository.allForReconcile().single().deletedAt)
        assertNull(repository.allForReconcile().single().nextOccurrence(monday1800.plusSeconds(240)))
    }

    @Test
    fun anAlarmEditedOffStaysOff() = runTest {
        val made = repository.create(draft(), seoul, monday1800)
        repository.setEnabled(made.id, false, monday1800.plusSeconds(60))
        val edited = repository.update(made.id, 2, draft(LocalTime.of(6, 30)), monday1800.plusSeconds(120)) as EditOutcome.Saved
        assertFalse(edited.alarm.current.enabled)
        assertFalse(edited.alarm.armed(monday1800.plusSeconds(120)))
    }

    @Test
    fun aSpentOneTimeAlarmIsOffAndSwitchingItOnMovesItToItsNextDate() = runTest {
        val made = repository.create(draft(LocalTime.of(19, 0), emptySet()), seoul, monday1800)
        val after = Instant.parse("2026-12-21T10:30:00Z") // 19:30 in Seoul
        val spent = repository.alarm(made.id)!!
        assertTrue(spent.spent(after))
        assertFalse(spent.armed(after))

        val on = repository.setEnabled(made.id, true, after) as EditOutcome.Saved
        assertEquals(LocalDate.of(2026, 12, 22), on.alarm.current.startDate)
        assertEquals(Instant.parse("2026-12-22T10:00:00Z"), on.alarm.nextOccurrence(after)!!.plannedAt)

        // Saving a spent one from the editor keeps it off (it is shown off): it does not ring again by itself.
        val made2 = repository.create(draft(LocalTime.of(19, 0), emptySet()), seoul, monday1800)
        val edited = repository.update(made2.id, 1, draft(LocalTime.of(19, 0), emptySet()), after) as EditOutcome.Saved
        assertFalse(edited.alarm.current.enabled)
    }

    @Test
    fun switchingOnWhatIsAlreadyOnChangesNothing() = runTest {
        val made = repository.create(draft(), seoul, monday1800)
        val same = repository.setEnabled(made.id, true, monday1800.plusSeconds(60)) as EditOutcome.Saved
        assertEquals(made, same.alarm)
        assertEquals(1L, repository.alarm(made.id)!!.revision)
    }

    @Test
    fun theLedgerReplaysItsEventsIntoTheMemberState() = runTest {
        val planned = Instant.parse("2026-12-21T22:00:00Z")
        val id = "6f1c0f5e-8a3e-5b8e-9a51-6b7c1b0e2d11"
        ledger.ensure(id, "0b6a8a4e-2f0c-4e57-9c3a-7f2d5c1e9b10", 1, planned, planned)
        assertNull(ledger.entry(id)!!.member())
        ledger.append(id, MemberEvent.RingStarted("c1", planned))
        ledger.append(id, MemberEvent.LocalAction("a1", ActionType.SNOOZE, 5, planned.plusSeconds(30)))
        val member = ledger.entry(id)!!.member()!!
        assertEquals(OccurrenceStatus.SNOOZED, member.status(planned.plusSeconds(60)))
        assertEquals(planned.plusSeconds(330), member.nextRingAt(planned.plusSeconds(60)))
        assertEquals(1, member.totalSnoozeCount())
    }
}
