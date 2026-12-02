package app.larmu.storage

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.AlarmDefinition
import app.larmu.shared.domain.AlarmEditor
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.ConsentSource
import app.larmu.shared.domain.DraftContent
import app.larmu.shared.domain.DraftPolicy
import app.larmu.shared.domain.EditResult
import app.larmu.shared.domain.LocalConsent
import app.larmu.shared.domain.MemberEvent
import app.larmu.shared.domain.MemberOccurrence
import app.larmu.shared.domain.MemberStatus
import app.larmu.shared.domain.OccurrenceId
import app.larmu.shared.domain.Outcome
import app.larmu.shared.domain.OwnKind
import app.larmu.shared.domain.OwnState
import app.larmu.shared.domain.Participation
import app.larmu.shared.domain.ReceiverConsent
import app.larmu.shared.domain.ReconcileAction
import app.larmu.shared.domain.ReconsentCas
import app.larmu.shared.domain.RemoteEffect
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.ScheduleVersion
import app.larmu.shared.domain.WeekdaySet
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(RevocationOutboxApi::class)
class LocalLedgerTest {
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { AlarmDatabase.Schema.create(it) }
    private val ledger = LocalLedger(AlarmDatabase(driver))
    private val ns = "local:0b7e7a64-1d1c-4a9b-9a0f-3c2d1e0f9a8b"
    private val other = "account:22222222-2222-4222-8222-222222222222"
    private val user = "11111111-1111-4111-8111-111111111111"
    private val alarm = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
    private val rule = ScheduleRule(LocalTime(7, 0), WeekdaySet.EVERY_DAY, "Africa/Abidjan", LocalDate(2026, 10, 1))
    private val definition = AlarmDefinition(alarm, AlarmScope.PERSONAL, user, null, "Wake", 1, ScheduleVersion(1, t("2026-10-01T00:00:00Z"), rule))

    private fun t(s: String) = Instant.parse(s)
    private fun occurrenceAt(at: String, version: Long = 1) = OccurrenceId.of(alarm, version, t(at))
    private fun member(at: String = "2026-10-13T07:00:00Z", version: Long = 1) = MemberOccurrence(occurrenceAt(at, version), user, t(at), null)
    private fun upload(key: String) = OutboxItem(key, OutboxKind.ACTION, alarm, """{"actionId":"$key"}""")

    @AfterTest fun close() = driver.close()

    @Test fun definitionHistoryAndTombstoneRoundTrip() {
        assertEquals(Outcome.APPLIED, ledger.applyAlarmUpsert(ns, "e1", definition))
        val edited = (AlarmEditor.edit(definition, 1, "Wake", rule.copy(localTime = LocalTime(7, 30)), t("2026-10-13T06:00:00Z")) as EditResult.Accepted).definition
        assertEquals(Outcome.APPLIED, ledger.applyAlarmUpsert(ns, "e2", edited))
        assertEquals(Outcome.DUPLICATE, ledger.applyAlarmUpsert(ns, "e2", edited))
        val record = ledger.loadRecord(ns, alarm)!!
        assertEquals(edited, record.definition)
        assertEquals(listOf(1L, 2L), record.versions.map { it.version })
        assertEquals(listOf("e1", "e2"), record.seen.ids)
        assertEquals(Outcome.APPLIED, ledger.applyAlarmDelete(ns, "e3", alarm, 3, t("2026-10-13T07:02:00Z")))
        assertEquals(Outcome.REJECTED, ledger.applyAlarmUpsert(ns, "e4", edited.copy(revision = 9)))
        val tombstoned = ledger.loadRecord(ns, alarm)!!
        assertTrue(tombstoned.isTombstoned)
        assertEquals(t("2026-10-13T07:02:00Z"), tombstoned.timeline()!!.deletedAt)
        // Delete-before-upsert keeps a high-watermark without any definition row.
        assertEquals(Outcome.APPLIED, ledger.applyAlarmDelete(ns, "d1", "3f2504e0-4f89-41d3-9a0c-0305e82c3301", 7, t("2026-10-13T07:00:00Z")))
        assertEquals(7, ledger.loadRecord(ns, "3f2504e0-4f89-41d3-9a0c-0305e82c3301")!!.revision)
    }

    @Test fun memberStateRoundTripsExactly() {
        val events = listOf(
            MemberEvent.RingStarted("c1", t("2026-10-13T07:00:00Z")),
            MemberEvent.LocalAction("a1", ActionType.SNOOZE, ActionScope.CONSENTED_GROUP, t("2026-10-13T07:01:00Z"), 5),
            MemberEvent.ServerState("s1", null, OwnState(OwnKind.SNOOZED, t("2026-10-13T07:06:00Z"), 1, 1, 2, t("2026-10-13T07:01:00Z"), "a1"), t("2026-10-13T07:01:05Z")),
            MemberEvent.RingStarted("c2", t("2026-10-13T07:06:00Z")),
            MemberEvent.EffectRevoked("r1", "f0", t("2026-10-13T07:06:10Z")),
            MemberEvent.EffectDelivered("x1", RemoteEffect("f1", "o1", occurrenceAt("2026-10-13T07:00:00Z"), user, ActionType.SNOOZE, 3, null,
                t("2026-10-13T07:08:00Z"), t("2026-10-13T07:11:20Z"), 3, 2, "c2"), ReceiverConsent(true, 3, false, null), t("2026-10-13T07:06:20Z")),
            MemberEvent.RingTimedOut("c9", t("2026-10-13T07:30:00Z")),
        )
        var state = member()
        events.forEach { state = ledger.reduceMember(ns, member(), it).state }
        assertEquals(state, ledger.loadMember(ns, state.occurrenceId, user))
        assertEquals(MemberStatus.SNOOZED, ledger.loadMember(ns, state.occurrenceId, user)!!.status(t("2026-10-13T07:07:00Z")))
        assertNull(ledger.loadMember(other, state.occurrenceId, user))
    }

    /** A5 이 기기만 해제: the device-only end is kept as its own mark and nothing is queued for the server. */
    @Test fun aDeviceOnlyDismissalRoundTripsAndQueuesNothing() {
        ledger.reduceMember(ns, member(), MemberEvent.RingStarted("c1", t("2026-10-13T07:00:00Z")))
        val ended = ledger.reduceMember(ns, member(), MemberEvent.DismissedHere(t("2026-10-13T07:01:00Z"))).state
        val stored = ledger.loadMember(ns, ended.occurrenceId, user)!!
        assertEquals(ended, stored)
        assertTrue(stored.dismissedHere)
        assertEquals(MemberStatus.DISMISSED, stored.status(t("2026-10-13T07:10:00Z")))
        assertEquals(0, ledger.outboxCount(ns, "PENDING"))
    }

    @Test fun localActionCommitsJournalAndOutboxTogether() {
        ledger.reduceMember(ns, member(), MemberEvent.RingStarted("c1", t("2026-10-13T07:00:00Z")))
        val now = t("2026-10-13T07:01:00Z")
        val first = ledger.recordLocalAction(ns, member(), MemberEvent.LocalAction("a1", ActionType.SNOOZE, ActionScope.SELF_DEVICES, now, 5), upload("k1"), now)
        assertEquals(Outcome.APPLIED, first.outcome)
        assertEquals(1, ledger.outboxCount(ns, "PENDING"))
        // Replaying the same action is a no-op: no second outbox row.
        assertEquals(Outcome.DUPLICATE, ledger.recordLocalAction(ns, member(), MemberEvent.LocalAction("a1", ActionType.SNOOZE, ActionScope.SELF_DEVICES, now, 5), upload("k1"), now).outcome)
        assertEquals(1, ledger.outboxCount(ns, "PENDING"))
        // A rejected action (snooze while not ringing) writes nothing.
        assertEquals(Outcome.REJECTED, ledger.recordLocalAction(ns, member(), MemberEvent.LocalAction("a2", ActionType.SNOOZE, ActionScope.SELF_DEVICES, now, 5), upload("k2"), now).outcome)
        assertEquals(1, ledger.outboxCount(ns, "PENDING"))
        // Outbox failure rolls the journal back: the dismiss must not exist without its upload.
        assertFails { ledger.recordLocalAction(ns, member(), MemberEvent.LocalAction("a3", ActionType.DISMISS, ActionScope.SELF_DEVICES, now, null), upload("k1"), now) }
        val stored = ledger.loadMember(ns, member().occurrenceId, user)!!
        assertEquals(listOf("a1"), stored.journal.map { it.actionId })
        assertEquals(MemberStatus.SNOOZED, stored.status(now))
    }

    /** PRD 4·6.4 개정 10: a held group action is recorded now, due later, and narrowed to SELF only while still held. */
    @Test fun aHeldGroupActionIsNarrowedOnlyBeforeItIsDue() {
        ledger.reduceMember(ns, member(), MemberEvent.RingStarted("c1", t("2026-10-13T07:00:00Z")))
        val now = t("2026-10-13T07:01:00Z")
        val occurrence = member().occurrenceId
        val held = OutboxItem("a1", OutboxKind.ACTION, occurrence, """{"actionId":"a1","requestedScope":"CONSENTED_GROUP"}""")
        val dismiss = MemberEvent.LocalAction("a1", ActionType.DISMISS, ActionScope.CONSENTED_GROUP, now, null)
        assertEquals(Outcome.APPLIED, ledger.recordLocalAction(ns, member(), dismiss, held, now, sendAt = now + 6.seconds).outcome)
        assertTrue(ledger.due(ns, now + 5.seconds).isEmpty(), "held: not handed to the sender yet")
        assertEquals(MemberStatus.DISMISSED, ledger.loadMember(ns, occurrence, user)!!.status(now), "dismissed here at once")
        assertEquals("a1", ledger.narrowHeldAction(ns, occurrence, now + 4.seconds) { it.replace("CONSENTED_GROUP", "SELF_DEVICES") })
        assertEquals("""{"actionId":"a1","requestedScope":"SELF_DEVICES"}""", ledger.due(ns, now + 6.seconds).single().payload)
        assertEquals(ActionScope.SELF_DEVICES, ledger.loadMember(ns, occurrence, user)!!.journal.single().scope)
        // Once due it is the sender's: nothing to narrow, the body stays as it is.
        assertNull(ledger.narrowHeldAction(ns, occurrence, now + 6.seconds) { error("must not be rewritten") })
    }

    @Test fun reconcileStoresDesiredStateAndStickyTombstones() {
        ledger.saveDefinition(ns, definition)
        val first = ledger.reconcileAlarm(ns, alarm, user, t("2026-10-13T06:00:00Z"))
        assertEquals(listOf(ReconcileAction.REGISTER, ReconcileAction.REGISTER), first.map { it.action })
        assertEquals(2, ledger.unapplied(ns).size)
        ledger.unapplied(ns).forEach { ledger.markApplied(ns, it.occurrence_id, AppliedState.REGISTERED, Instant.fromEpochMilliseconds(it.desired_at_ms!!), t("2026-10-13T06:00:01Z")) }
        assertTrue(ledger.unapplied(ns).isEmpty())
        assertEquals(2, ledger.armed(ns).size)

        // Edit before the ring: v1 rows become tombstones that need OS removal, v2 rows need registration.
        val edited = (AlarmEditor.edit(definition, 1, "Wake", rule.copy(localTime = LocalTime(7, 30)), t("2026-10-13T06:10:00Z")) as EditResult.Accepted).definition
        ledger.saveDefinition(ns, edited)
        ledger.reconcileAlarm(ns, alarm, user, t("2026-10-13T06:10:01Z"))
        val rows = ledger.occurrences(ns, alarm).associateBy { "v${it.schedule_version}@${it.planned_at_ms}" }
        assertEquals(setOf("CANCELLED"), rows.values.filter { it.schedule_version == 1L }.map { it.desired_state }.toSet())
        assertEquals(setOf("ARMED"), rows.values.filter { it.schedule_version == 2L }.map { it.desired_state }.toSet())
        assertEquals(4, ledger.unapplied(ns).size)
        // Idempotent: a second run changes nothing; a cancelled row is never re-armed.
        ledger.reconcileAlarm(ns, alarm, user, t("2026-10-13T06:10:02Z"))
        assertEquals(rows.values.map { it.desired_state }.sorted(), ledger.occurrences(ns, alarm).map { it.desired_state }.sorted())
        db().occurrenceQueries.setDesired("ARMED", 1, null, 0, ns, occurrenceAt("2026-10-13T07:00:00Z"))
        assertEquals("CANCELLED", db().occurrenceQueries.selectOccurrence(ns, occurrenceAt("2026-10-13T07:00:00Z")).executeAsOne().desired_state)

        // Boot 15 minutes after v2 07:30 without ringing: MISSED goes into the member state and the row is finalized.
        ledger.reconcileAlarm(ns, alarm, user, t("2026-10-13T07:45:00Z"))
        val v2 = occurrenceAt("2026-10-13T07:30:00Z", 2)
        assertEquals("FINALIZED", db().occurrenceQueries.selectOccurrence(ns, v2).executeAsOne().desired_state)
        assertEquals("MISSED", db().occurrenceQueries.selectOccurrence(ns, v2).executeAsOne().outcome)
        assertEquals(MemberStatus.MISSED, ledger.loadMember(ns, v2, user)!!.status(t("2026-10-13T07:45:00Z")))
    }

    @Test fun namespacesAreIsolatedAndPurgedSeparately() {
        ledger.saveDefinition(ns, definition)
        ledger.saveDefinition(other, definition)
        ledger.reconcileAlarm(ns, alarm, user, t("2026-10-13T06:00:00Z"))
        ledger.reconcileAlarm(other, alarm, user, t("2026-10-13T06:00:00Z"))
        ledger.enqueue(ns, upload("n1"), t("2026-10-13T06:00:00Z"))
        ledger.takeSnapshotCursor(other, 5, t("2026-10-13T06:00:00Z"))
        ledger.purgeNamespace(ns)
        assertNull(ledger.loadRecord(ns, alarm))
        assertTrue(ledger.occurrences(ns, alarm).isEmpty())
        assertEquals(0, ledger.outboxCount(ns, "PENDING"))
        assertEquals(definition, ledger.loadRecord(other, alarm)!!.definition)
        assertEquals(2, ledger.occurrences(other, alarm).size)
        assertEquals(5, ledger.cursor(other))
    }

    @Test fun outboxBackoffTerminalAndMonotonicCursor() {
        val t0 = t("2026-10-13T06:00:00Z")
        assertTrue(ledger.enqueue(ns, upload("k1"), t0))
        assertTrue(ledger.enqueue(ns, upload("k2"), t0))
        assertEquals(false, ledger.enqueue(ns, upload("k1"), t0))
        val due = ledger.due(ns, t0)
        assertEquals(listOf("k1", "k2"), due.map { it.idempotency_key })
        assertEquals(false, ledger.fail(due[0].id, 503, "unavailable", t("2026-10-13T06:00:30Z")))
        assertEquals(true, ledger.fail(due[1].id, 403, "forbidden", t0))
        assertTrue(ledger.due(ns, t0).isEmpty())
        assertEquals(listOf("k1"), ledger.due(ns, t("2026-10-13T06:00:30Z")).map { it.idempotency_key })
        assertEquals(1, ledger.due(ns, t("2026-10-13T06:00:30Z")).single().attempt)
        ledger.complete(due[0].id)
        assertEquals(1, ledger.outboxCount(ns, "DONE"))
        assertEquals(1, ledger.outboxCount(ns, "DEAD"))
        ledger.takeSnapshotCursor(ns, 10, t0)
        ledger.advanceCursor(ns, 7, t0)
        assertEquals(10, ledger.cursor(ns))
        ledger.resetCursor(ns)
        assertNull(ledger.cursor(ns))
    }

    @Test fun pendingRevokePersistsWithItsUpload() {
        val participation = Participation(alarm, user, true, 4, 3, allowRemoteSnooze = true, snoozeScope = ActionScope.CONSENTED_GROUP, snoozeConsentEpoch = 2)
        ledger.saveConsent(ns, LocalConsent(participation))
        val t0 = t("2026-10-13T06:00:00Z")
        val revoked = ledger.revokeConsentLocally(ns, alarm, user, setOf(ActionType.SNOOZE), "rv1", t0)
        assertEquals(false, revoked.allows(ActionType.SNOOZE))
        assertEquals(revoked, ledger.loadConsent(ns, alarm, user))
        assertEquals(1, ledger.outboxCount(ns, "PENDING"))
        // The payload is built from the types (what blocks is what is sent); a reused key queues nothing and changes nothing.
        assertEquals("""{"type":"SNOOZE"}""", ledger.due(ns, t0).single().payload)
        assertFails { ledger.revokeConsentLocally(ns, alarm, user, setOf(ActionType.DISMISS), "rv1", t0) }
        assertEquals(revoked, ledger.loadConsent(ns, alarm, user))
        ledger.revokeConsentLocally(ns, alarm, user, ActionType.entries.toSet(), "rv2", t0)
        assertEquals("""{"type":"BOTH"}""", ledger.due(ns, t0).last().payload)
    }

    @Test fun sessionRoundTrip() {
        val session = Session(ns, "0b7e7a64-1d1c-4a9b-9a0f-3c2d1e0f9a8b", null, "inst-1", 1, null, null)
        ledger.saveSession(session)
        assertEquals(session, ledger.session(ns))
        assertNull(ledger.session(other))
    }

    @Test fun deviceSettingsReservationsAndOldHistoryStayOutOfReconcile() {
        ledger.saveDefinition(ns, definition)
        ledger.saveDeviceSetting(ns, DeviceAlarmSetting(alarm, RingingModeSetting.VIBRATE_ONLY, true), t("2026-10-01T00:00:00Z"))
        assertEquals(DeviceAlarmSetting(alarm, RingingModeSetting.VIBRATE_ONLY, true), ledger.deviceSetting(ns, alarm))
        // Every ringing mode round-trips (v7 소리만); the last write wins.
        for (mode in RingingModeSetting.entries) {
            ledger.saveDeviceSetting(ns, DeviceAlarmSetting(alarm, mode, true), t("2026-10-01T00:00:00Z"))
            assertEquals(mode, ledger.deviceSetting(ns, alarm)!!.mode)
        }
        ledger.saveDeviceSetting(ns, DeviceAlarmSetting(alarm, RingingModeSetting.VIBRATE_ONLY, true), t("2026-10-01T00:00:00Z"))
        ledger.reconcileAlarm(ns, alarm, user, t("2026-10-01T06:00:00Z"))
        // Ten days later the first occurrences are finalized history; they are no longer reconcile input but stay stored.
        val later = t("2026-10-11T06:00:00Z")
        val decisions = ledger.reconcileAlarm(ns, alarm, user, later)
        assertEquals(listOf("2026-10-11T07:00:00Z", "2026-10-12T07:00:00Z", "2026-10-01T07:00:00Z", "2026-10-02T07:00:00Z").sorted(),
            (decisions.map { it.occurrence.plannedAt.toString() }).sorted(), "first run finalizes the two stale rows")
        val again = ledger.reconcileAlarm(ns, alarm, user, later)
        assertEquals(listOf(ReconcileAction.REGISTER, ReconcileAction.REGISTER), again.map { it.action })
        assertEquals(4, ledger.occurrences(ns, alarm).size)
        assertEquals(2, ledger.openOccurrences(ns).size)
        val open = ledger.openOccurrences(ns).first()
        ledger.recordReservation(ns, open.occurrence_id, ReservationApi.ALLOW_WHILE_IDLE, t("2026-10-11T07:00:00Z"), later)
        assertEquals("ALLOW_WHILE_IDLE", ledger.reservation(ns, open.occurrence_id)!!.api)
        ledger.clearReservation(ns, open.occurrence_id)
        assertNull(ledger.reservation(ns, open.occurrence_id))
        ledger.recordReservation(ns, open.occurrence_id, ReservationApi.ALARM_CLOCK, t("2026-10-11T07:00:00Z"), later)
        assertEquals(listOf(alarm), ledger.alarmIds(ns))
        ledger.purgeNamespace(ns)
        assertNull(ledger.deviceSetting(ns, alarm))
        assertTrue(ledger.reservations(ns).isEmpty())
    }

    @Test fun ineligibleAlarmReleasesUnstartedRowsSoOptInArmsTheSameIds() {
        ledger.saveDefinition(ns, definition)
        val now = t("2026-10-13T06:00:00Z")
        val armed = ledger.reconcileAlarm(ns, alarm, user, now).map { it.occurrence.id }
        val released = ledger.reconcileAlarm(ns, alarm, user, now, eligible = false)
        assertEquals(listOf(ReconcileAction.CANCEL, ReconcileAction.CANCEL), released.map { it.action })
        assertTrue(ledger.occurrences(ns, alarm).isEmpty(), "released, not tombstoned")
        assertEquals(armed, ledger.reconcileAlarm(ns, alarm, user, now).filter { it.action == ReconcileAction.REGISTER }.map { it.occurrence.id })
        // A started occurrence keeps ringing even when the device stops receiving the alarm.
        ledger.reduceMember(ns, member(), MemberEvent.RingStarted("c1", t("2026-10-13T07:00:00Z")))
        val ringing = ledger.reconcileAlarm(ns, alarm, user, t("2026-10-13T07:01:00Z"), eligible = false)
        assertEquals(ReconcileAction.RESUME_RING, ringing.single { it.occurrence.id == member().occurrenceId }.action)
    }

    @Test fun releaseOnlyDeletesRowsWithoutMemberStateAndOptOutClosesStartedOnes() {
        ledger.saveDefinition(ns, definition)
        val now = t("2026-10-13T06:00:00Z")
        ledger.reconcileAlarm(ns, alarm, user, now)
        val today = member().occurrenceId
        val tomorrow = occurrenceAt("2026-10-14T07:00:00Z")
        // Today has member state (a server echo) but never rang: it must stay as a tombstone, not be deleted.
        ledger.reduceMember(ns, member(), MemberEvent.ServerState("s1", null, OwnState(OwnKind.NONE, revision = 1), now))
        ledger.reconcileAlarm(ns, alarm, user, now, eligible = false)
        assertEquals("CANCELLED", db().occurrenceQueries.selectOccurrence(ns, today).executeAsOne().desired_state)
        assertNull(db().occurrenceQueries.selectOccurrence(ns, tomorrow).executeAsOneOrNull(), "member-less row released")
        // A snoozed occurrence closed by the local opt-out keeps its member state (snooze count) and never re-arms.
        val day3 = "2026-10-15T07:00:00Z"
        ledger.reconcileAlarm(ns, alarm, user, t("2026-10-15T06:59:00Z"))
        ledger.reduceMember(ns, member(day3), MemberEvent.RingStarted("c1", t(day3)))
        ledger.reduceMember(ns, member(day3), MemberEvent.LocalAction("a1", ActionType.SNOOZE, ActionScope.SELF_DEVICES, t("2026-10-15T07:01:00Z"), 5))
        ledger.reconcileAlarm(ns, alarm, user, t("2026-10-15T07:02:00Z"))
        val closed = ledger.cancelStartedForOptOut(ns, alarm, user, t("2026-10-15T07:02:00Z"))
        assertEquals(listOf(member(day3).occurrenceId), closed)
        val row = db().occurrenceQueries.selectOccurrence(ns, member(day3).occurrenceId).executeAsOne()
        assertEquals("CANCELLED" to "LOCAL_OPT_OUT", row.desired_state to row.cancel_reason)
        assertEquals(1, ledger.loadMember(ns, member(day3).occurrenceId, user)!!.totalSnoozeCount)
        val after = ledger.reconcileAlarm(ns, alarm, user, t("2026-10-15T07:06:00Z"))
        assertEquals(ReconcileAction.NONE, after.single { it.occurrence.id == member(day3).occurrenceId }.action)
    }

    // ---------------- P8 (v4) ----------------

    @Test fun draftsRoundTripAndKeepTheirBase() {
        val group = "99999999-9999-4999-8999-999999999999"
        val confirmed = AlarmDefinition(alarm, AlarmScope.GROUP, null, group, "Wake", 3, ScheduleVersion(1, t("2026-10-01T00:00:00Z"), rule))
        val t0 = t("2026-10-13T06:00:00Z")
        val edit = DraftPolicy.start(alarm, confirmed, DraftContent("Wake up", rule.copy(localTime = LocalTime(7, 30), endDate = LocalDate(2026, 12, 31))), "k1", t0)
        val created = DraftPolicy.start("3f2504e0-4f89-41d3-9a0c-0305e82c3301", null, DraftContent("New", rule.copy(weekdays = WeekdaySet.NONE)), "n1", t0,
            AlarmScope.GROUP, group)
        ledger.saveDraft(ns, edit); ledger.saveDraft(ns, created)
        assertEquals(edit, ledger.draft(ns, alarm))
        assertEquals(listOf(edit, created).map { it.alarmId }.sorted(), ledger.drafts(ns).map { it.alarmId }.sorted())
        assertEquals(created, ledger.draft(ns, created.alarmId))
        // A rejection keeps draft and base; re-editing keeps the original base.
        val rejected = DraftPolicy.apply(edit, DraftPolicy.outcome(403, "ROLE_REQUIRED"), t("2026-10-13T06:05:00Z"))!!
        ledger.saveDraft(ns, rejected)
        assertEquals("ROLE_REQUIRED", ledger.draft(ns, alarm)!!.rejectCode)
        val again = DraftPolicy.reedit(rejected, DraftContent("Wake 2", rule), "k2", t("2026-10-13T06:06:00Z"))
        ledger.saveDraft(ns, again)
        assertEquals(DraftContent.of(confirmed), ledger.draft(ns, alarm)!!.base)
        assertEquals(3, ledger.draft(ns, alarm)!!.baseRevision)
        assertNull(ledger.draft(other, alarm))
        // Logout warning counts both drafts; discarding one removes it.
        assertEquals(LogoutWarning(2, 0), ledger.logoutWarning(ns))
        ledger.deleteDraft(ns, created.alarmId)
        assertEquals(1, ledger.logoutWarning(ns).drafts)
        // The table's CHECKs back the domain invariants (a new draft has no base).
        assertFails { driver.execute(null, "UPDATE definition_draft SET base_title = NULL WHERE alarm_id = '$alarm'", 0) }
    }

    @Test fun revocationsGoFirstAndSurviveThePurge() {
        val t0 = t("2026-10-13T06:00:00Z")
        ledger.enqueue(ns, OutboxItem("s1", OutboxKind.SESSION_REVOKE, "device", "{}"), t0)
        ledger.enqueue(ns, upload("a1"), t0)
        ledger.enqueueRevocation(ns, RevocationKind.SHARE_OFF, "g1", "{}", "r1", t("2026-10-13T06:00:05Z"))
        ledger.enqueueRevocation(ns, RevocationKind.DEVICE_RECEIVE_OFF, "d1", "{\"alarmEnabled\":false}", "r2", t("2026-10-13T06:00:06Z"))
        ledger.enqueue(ns, OutboxItem("c1", OutboxKind.CONSENT_REVOKE, alarm, "{}"), t("2026-10-13T06:00:07Z"))
        ledger.enqueueRevocation(other, RevocationKind.SHARE_OFF, "g1", "{}", "o1", t0)
        val order = ledger.due(ns, t("2026-10-13T06:01:00Z")).map { it.idempotency_key }
        assertEquals(listOf("r1", "r2", "c1", "a1"), order, "revocations first; the session revoke waits until none is open")
        assertEquals(LogoutWarning(0, 3), ledger.logoutWarning(ns))
        ledger.completeShareOff(ns, ledger.due(ns, t("2026-10-13T06:01:00Z")).first { it.idempotency_key == "r1" }.id, false, 1)
        ledger.purgeNamespace(ns)
        assertEquals(listOf("r2", "c1"), ledger.due(ns, t("2026-10-13T06:01:00Z")).map { it.idempotency_key }, "pending revocations stay for the same account")
        assertEquals(listOf("o1"), ledger.due(other, t("2026-10-13T06:01:00Z")).map { it.idempotency_key }, "other namespaces untouched")
    }

    @Test fun pendingGrantPersistsAndAdoptsTheServerValueOnRejection() {
        val on = Participation(alarm, user, true, 4, 3, allowRemoteDismiss = true, dismissScope = ActionScope.CONSENTED_GROUP, dismissConsentEpoch = 2)
        val t0 = t("2026-10-13T06:00:00Z")
        ledger.saveConsent(ns, LocalConsent(on))
        ledger.revokeConsentLocally(ns, alarm, user, setOf(ActionType.DISMISS), "rv1", t0)
        val granted = ledger.grantConsentLocally(ns, alarm, user, setOf(ActionType.DISMISS))
        assertEquals(granted, ledger.loadConsent(ns, alarm, user))
        assertEquals(4, granted.pendingGrant!!.baseRevision)
        assertEquals(false, granted.allows(ActionType.DISMISS), "a pending grant never allows incoming commands")
        assertFails { granted.reconsentBase() }
        // The revoke answer shows another write in between (revision 6, not 5): the grant is rejected and the server value adopted.
        val server = Participation(alarm, user, true, 6, 3, dismissConsentEpoch = 3)
        val settled = ledger.completeConsentRevoke(ns, ledger.due(ns, t0).single().id, server)!!
        assertTrue(settled.reconsentBase() is ReconsentCas.Base.Rejected)
        ledger.rejectConsentGrant(ns, server)
        val stored = ledger.loadConsent(ns, alarm, user)!!
        assertEquals(setOf(ActionType.DISMISS), stored.unmet)
        assertEquals(ConsentSource.SNAPSHOT, stored.source)
        assertNull(stored.pendingGrant)
        assertEquals(server, stored.confirmed)
    }

    // ---------------- re-review (2026-10-22) ----------------

    @Test fun sessionRevokeWaitsForEveryOpenRevocation() {
        val t0 = t("2026-10-13T06:00:00Z")
        ledger.enqueueRevocation(ns, RevocationKind.SHARE_OFF, "g1", "{}", "r1", t0)
        ledger.enqueue(ns, OutboxItem("s1", OutboxKind.SESSION_REVOKE, "device", "{}"), t0)
        ledger.enqueue(ns, upload("a1"), t0)
        val r1 = ledger.due(ns, t0).first { it.idempotency_key == "r1" }
        ledger.fail(r1.id, 503, "unavailable", t("2026-10-13T06:05:00Z"))
        // The revocation waits for its retry: the session revoke must not go first and end the session it still needs.
        assertEquals(listOf("a1"), ledger.due(ns, t("2026-10-13T06:01:00Z")).map { it.idempotency_key })
        assertEquals(listOf("r1", "a1"), ledger.due(ns, t("2026-10-13T06:05:00Z")).map { it.idempotency_key })
        ledger.completeShareOff(ns, r1.id, false, 1)
        assertEquals(listOf("a1", "s1"), ledger.due(ns, t("2026-10-13T06:05:00Z")).map { it.idempotency_key })
    }

    @Test fun pendingRevocationsBeatTheSnapshotAfterAPurge() {
        val t0 = t("2026-10-13T06:00:00Z")
        val on = Participation(alarm, user, true, 4, 3, allowRemoteDismiss = true, allowRemoteSnooze = true, dismissScope = ActionScope.CONSENTED_GROUP,
            snoozeScope = ActionScope.CONSENTED_GROUP, dismissConsentEpoch = 2, snoozeConsentEpoch = 2)
        ledger.saveConsent(ns, LocalConsent(on))
        ledger.revokeConsentLocally(ns, alarm, user, setOf(ActionType.DISMISS), "rv1", t0)
        ledger.purgeNamespace(ns)
        assertNull(ledger.loadConsent(ns, alarm, user))
        // Same account, next login: the revoke has not reached the server, whose snapshot still says ON. The pending revoke wins.
        assertEquals(Outcome.APPLIED, ledger.applyServerConsent(ns, on).second)
        val loaded = ledger.loadConsent(ns, alarm, user)!!
        assertEquals(false, loaded.allows(ActionType.DISMISS))
        assertEquals(true, loaded.allows(ActionType.SNOOZE))
        assertEquals(ReceiverConsent(true, 2, true, 3), loaded.receiver(ActionType.DISMISS))
        // Its answer ends it; from then on the server value alone decides.
        val off = on.copy(revision = 5, allowRemoteDismiss = false, dismissScope = ActionScope.SELF_DEVICES, dismissConsentEpoch = 3)
        ledger.completeConsentRevoke(ns, ledger.due(ns, t0).single().id, off)
        assertEquals(LocalConsent(off), ledger.loadConsent(ns, alarm, user))
        assertEquals(Outcome.STALE, ledger.applyServerConsent(ns, on).second)
        assertEquals(false, ledger.loadConsent(ns, alarm, user)!!.allows(ActionType.DISMISS))
    }

    @Test fun anUnreadableRevokeBlocksBothUntilItEnds() {
        val t0 = t("2026-10-13T06:00:00Z")
        val on = Participation(alarm, user, true, 4, 3, allowRemoteDismiss = true, allowRemoteSnooze = true, dismissConsentEpoch = 2, snoozeConsentEpoch = 2)
        ledger.saveConsent(ns, LocalConsent(on))
        ledger.enqueue(ns, OutboxItem("rv1", OutboxKind.CONSENT_REVOKE, alarm, "not json"), t0)
        assertEquals(ActionType.entries.toSet(), ledger.loadConsent(ns, alarm, user)!!.pendingRevoke)
        assertEquals(false, ledger.loadConsent(ns, alarm, user)!!.allows(ActionType.SNOOZE))
        // The server cannot read it either (400): not terminal for a revocation, so both stay blocked and the error shows.
        val row = ledger.due(ns, t0).single().id
        assertEquals(false, ledger.fail(row, 400, "BAD_REQUEST", t("2026-10-13T06:10:00Z")))
        assertEquals(ActionType.entries.toSet(), ledger.loadConsent(ns, alarm, user)!!.pendingRevoke)
        assertEquals(listOf(RevocationError(RevocationKind.CONSENT_REVOKE, alarm, 1, 400, "BAD_REQUEST", 400)), ledger.revocationErrors(ns))
        // Only a terminal answer (the alarm is gone) ends it; then the server value decides.
        assertEquals(true, ledger.fail(row, 404, "NOT_FOUND", t("2026-10-13T06:20:00Z")))
        assertEquals(LocalConsent(on), ledger.loadConsent(ns, alarm, user))
        assertEquals(emptyList(), ledger.revocationErrors(ns))
        // Answered instead, it ends the same way, the answer taken as the newer value.
        ledger.enqueue(ns, OutboxItem("rv2", OutboxKind.CONSENT_REVOKE, alarm, "{}"), t0)
        assertEquals(ActionType.entries.toSet(), ledger.loadConsent(ns, alarm, user)!!.pendingRevoke)
        val off = on.copy(revision = 6, allowRemoteDismiss = false, allowRemoteSnooze = false, dismissConsentEpoch = 3, snoozeConsentEpoch = 3)
        assertEquals(LocalConsent(off), ledger.completeConsentRevoke(ns, ledger.due(ns, t0).single().id, off))
    }

    /** codex P2 (2nd re-review): the answer R12 stored before or after the row ends, the same R12 again, then the re-consent R13. */
    @Test fun aRevokeAnswerInEitherOrderNeverLeavesTheRevokeBehind() {
        val t0 = t("2026-10-13T06:00:00Z")
        val r11 = Participation(alarm, user, true, 11, 3, allowRemoteDismiss = true, dismissScope = ActionScope.CONSENTED_GROUP, dismissConsentEpoch = 5)
        val r12 = r11.copy(revision = 12, allowRemoteDismiss = false, dismissScope = ActionScope.SELF_DEVICES, dismissConsentEpoch = 6)
        val r13 = r12.copy(revision = 13, allowRemoteDismiss = true, dismissConsentEpoch = 7)
        for (syncFirst in listOf(true, false)) {
            val ns = "account:sync-first-$syncFirst"
            ledger.saveConsent(ns, LocalConsent(r11))
            ledger.revokeConsentLocally(ns, alarm, user, setOf(ActionType.DISMISS), "rv-$syncFirst", t0)
            val row = ledger.due(ns, t0).single().id
            if (syncFirst) assertEquals(Outcome.APPLIED, ledger.applyServerConsent(ns, r12).second)
            assertEquals(setOf(ActionType.DISMISS), ledger.loadConsent(ns, alarm, user)!!.pendingRevoke, "syncFirst=$syncFirst")
            assertFails { ledger.complete(row) }
            ledger.completeConsentRevoke(ns, row, r12)
            ledger.completeConsentRevoke(ns, row, r12)
            assertEquals(Outcome.DUPLICATE, ledger.applyServerConsent(ns, r12).second)
            assertEquals(emptySet(), ledger.loadConsent(ns, alarm, user)!!.pendingRevoke, "syncFirst=$syncFirst")
            assertEquals(Outcome.APPLIED, ledger.applyServerConsent(ns, r13).second)
            assertEquals(true, ledger.loadConsent(ns, alarm, user)!!.allows(ActionType.DISMISS), "re-consent R13 after the revoke was taken, syncFirst=$syncFirst")
        }
    }

    @Test fun aRevokeTakenAfterTheReloginNeverSticks() {
        val t0 = t("2026-10-13T06:00:00Z")
        val r11 = Participation(alarm, user, true, 11, 3, allowRemoteDismiss = true, dismissScope = ActionScope.CONSENTED_GROUP, dismissConsentEpoch = 5)
        val r12 = r11.copy(revision = 12, allowRemoteDismiss = false, dismissScope = ActionScope.SELF_DEVICES, dismissConsentEpoch = 6)
        val r13 = r12.copy(revision = 13, allowRemoteDismiss = true, dismissConsentEpoch = 7)
        ledger.saveConsent(ns, LocalConsent(r11))
        ledger.revokeConsentLocally(ns, alarm, user, setOf(ActionType.DISMISS), "rv1", t0)
        ledger.purgeNamespace(ns)
        ledger.applyServerConsent(ns, r11)
        assertEquals(false, ledger.loadConsent(ns, alarm, user)!!.allows(ActionType.DISMISS))
        ledger.applyServerConsent(ns, r12)
        ledger.completeConsentRevoke(ns, ledger.due(ns, t0).single().id, r12)
        ledger.applyServerConsent(ns, r13)
        assertEquals(true, ledger.loadConsent(ns, alarm, user)!!.allows(ActionType.DISMISS), "re-consent R13 after the revoke was taken")
    }

    @Test fun aPendingRevokeExistsOnlyAsAQueuedRow() {
        val t0 = t("2026-10-13T06:00:00Z")
        val on = Participation(alarm, user, true, 4, 3, allowRemoteDismiss = true, dismissConsentEpoch = 2)
        assertFails { ledger.saveConsent(ns, LocalConsent(on, setOf(ActionType.DISMISS))) }
        assertNull(ledger.loadConsent(ns, alarm, user))
        // consent_state has no column for it (v5): nothing derived from the outbox is ever written back.
        val columns = driver.executeQuery(null, "PRAGMA table_info(consent_state)", { c ->
            val names = mutableListOf<String>()
            while (c.next().value) names += c.getString(1)!!
            app.cash.sqldelight.db.QueryResult.Value(names)
        }, 0).value
        assertTrue(columns.none { it.startsWith("pending_revoke") }, columns.toString())
        // Only the answer ends a revocation: complete() refuses all three kinds, other rows end as before.
        ledger.saveConsent(ns, LocalConsent(on))
        ledger.revokeConsentLocally(ns, alarm, user, setOf(ActionType.DISMISS), "c1", t0)
        ledger.enqueueRevocation(ns, RevocationKind.DEVICE_RECEIVE_OFF, "d", "{}", "d1", t0)
        ledger.enqueueRevocation(ns, RevocationKind.SHARE_OFF, "g", "{}", "s1", t0)
        ledger.enqueue(ns, upload("a1"), t0)
        ledger.due(ns, t0).forEach { row -> if (OutboxRouting.isRevocation(row.kind)) assertFails { ledger.complete(row.id) } else ledger.complete(row.id) }
        assertEquals(3, ledger.outboxCount(ns, "PENDING"))
        assertFails { ledger.enqueueRevocation(ns, RevocationKind.CONSENT_REVOKE, alarm, "{}", "c2", t0) }
        // A completion names its kind and namespace; a row that is gone (purged after it ended) changes nothing.
        val c1 = ledger.due(ns, t0).first { it.idempotency_key == "c1" }.id
        assertFails { ledger.completeShareOff(ns, c1, false, 1) }
        assertFails { ledger.completeConsentRevoke(other, c1, on) }
        assertFails { ledger.completeConsentRevoke(ns, c1, on.copy(alarmId = "3f2504e0-4f89-41d3-9a0c-0305e82c3301")) }
        assertNull(ledger.completeConsentRevoke(ns, 999, on))
        assertEquals(setOf(ActionType.DISMISS), ledger.loadConsent(ns, alarm, user)!!.pendingRevoke)
    }

    @Test fun aStaleCopyCanNeitherRollBackNorReviveARevoke() {
        val t0 = t("2026-10-13T06:00:00Z")
        val r11 = Participation(alarm, user, true, 11, 3, allowRemoteDismiss = true, dismissConsentEpoch = 5)
        val r12 = r11.copy(revision = 12, allowRemoteDismiss = false, dismissConsentEpoch = 6)
        ledger.saveConsent(ns, LocalConsent(r11))
        ledger.revokeConsentLocally(ns, alarm, user, setOf(ActionType.DISMISS), "rv1", t0)
        // Read before the answer, written after it (outside one transaction): refused, the stored state stays.
        val stale = ledger.loadConsent(ns, alarm, user)!!
        val settled = ledger.completeConsentRevoke(ns, ledger.due(ns, t0).single().id, r12)
        assertFails { ledger.saveConsent(ns, stale) }
        assertFails { ledger.saveConsent(ns, stale.copy(pendingRevoke = emptySet())) }
        assertEquals(settled, ledger.loadConsent(ns, alarm, user))
        assertEquals(LocalConsent(r12, source = ConsentSource.LOCAL_REVOKE), settled)
    }

    @Test fun reconsentWaitsForTheRevokeAnswerAcrossARestart() {
        val t0 = t("2026-10-13T06:00:00Z")
        val r11 = Participation(alarm, user, true, 11, 3, allowRemoteDismiss = true, dismissScope = ActionScope.CONSENTED_GROUP, dismissConsentEpoch = 5)
        val r12 = r11.copy(revision = 12, allowRemoteDismiss = false, dismissScope = ActionScope.SELF_DEVICES, dismissConsentEpoch = 6)
        val r13 = r12.copy(revision = 13, allowRemoteDismiss = true, dismissScope = ActionScope.CONSENTED_GROUP, dismissConsentEpoch = 7)
        ledger.saveConsent(ns, LocalConsent(r11))
        ledger.revokeConsentLocally(ns, alarm, user, setOf(ActionType.DISMISS), "rv1", t0)
        ledger.grantConsentLocally(ns, alarm, user, setOf(ActionType.DISMISS))
        ledger.applyServerConsent(ns, r12)
        assertFails { ledger.loadConsent(ns, alarm, user)!!.reconsentBase() }
        ledger.completeConsentRevoke(ns, ledger.due(ns, t0).single().id, r12)
        // A restart in between: the base comes from what is stored (R0 = 11, the answer R12 = R0 + 1, so it is used).
        val restarted = LocalLedger(AlarmDatabase(driver))
        assertEquals(ReconsentCas.Base.Use(r12), restarted.loadConsent(ns, alarm, user)!!.reconsentBase())
        val accepted = restarted.acceptConsentGrant(ns, r13)
        assertEquals(LocalConsent(r13, source = ConsentSource.EXPLICIT), accepted)
        assertEquals(accepted, ledger.loadConsent(ns, alarm, user))
        assertEquals(true, accepted.allows(ActionType.DISMISS))
    }

    @Test fun queuedOffsBeatTheServerValueAndEndOnlyWithTheirAnswer() {
        val t0 = t("2026-10-13T06:00:00Z")
        val device = "33333333-3333-4333-8333-333333333333"
        val group = "99999999-9999-4999-8999-999999999999"
        assertNull(ledger.receiveEnabled(ns, device))
        assertNull(ledger.shareResponse(ns, group))
        ledger.applyServerReceive(ns, device, true)
        assertEquals(Outcome.APPLIED, ledger.applyServerSharing(ns, group, true, 5))
        ledger.enqueueRevocation(ns, RevocationKind.DEVICE_RECEIVE_OFF, device, """{"alarmEnabled":false}""", "d1", t0)
        ledger.enqueueRevocation(ns, RevocationKind.SHARE_OFF, group, """{"shareResponse":false,"baseShareRevision":"5"}""", "s1", t0)
        assertEquals(false, ledger.receiveEnabled(ns, device))
        assertEquals(false, ledger.shareResponse(ns, group))
        // Logout, then the same account's login: the snapshot still says ON and the queued offs win.
        ledger.purgeNamespace(ns)
        assertEquals(false, ledger.receiveEnabled(ns, device))
        assertEquals(false, ledger.shareResponse(ns, group))
        ledger.applyServerReceive(ns, device, true)
        assertEquals(Outcome.APPLIED, ledger.applyServerSharing(ns, group, true, 5))
        assertEquals(false, ledger.receiveEnabled(ns, device))
        assertEquals(false, ledger.shareResponse(ns, group))
        assertNull(ledger.receiveEnabled(ns, "44444444-4444-4444-8444-444444444444"))
        assertNull(ledger.receiveEnabled(other, device))
        // Each ends only with its answer, stored in the same step.
        val (d1, s1) = ledger.due(ns, t0).map { it.id }
        ledger.completeReceiveOff(ns, d1, false)
        ledger.completeShareOff(ns, s1, false, 6)
        assertEquals(false, ledger.receiveEnabled(ns, device))
        assertEquals(false, ledger.shareResponse(ns, group))
        // A stale sharing value (revision 5) is ignored; turning it on again online (revision 7) is taken.
        assertEquals(Outcome.STALE, ledger.applyServerSharing(ns, group, true, 5))
        assertEquals(false, ledger.shareResponse(ns, group))
        assertEquals(Outcome.APPLIED, ledger.applyServerSharing(ns, group, true, 7))
        assertEquals(true, ledger.shareResponse(ns, group))
        ledger.applyServerReceive(ns, device, true)
        assertEquals(true, ledger.receiveEnabled(ns, device))
        // An off the server refuses for good (the device is gone) ends with its row: the server value decides.
        ledger.enqueueRevocation(ns, RevocationKind.DEVICE_RECEIVE_OFF, device, """{"alarmEnabled":false}""", "d2", t0)
        assertEquals(false, ledger.receiveEnabled(ns, device))
        assertEquals(true, ledger.fail(ledger.due(ns, t0).single().id, 404, "device gone", t0))
        assertEquals(true, ledger.receiveEnabled(ns, device))
    }

    /** Review alt2: PRD 6.4 ends a row only on 403/404/410; every other answer keeps a revocation queued and blocking (FR-025). */
    @Test fun aRefusedRevocationKeepsBlockingUntilATerminalAnswer() {
        val t0 = t("2026-10-13T06:00:00Z")
        val later = t("2026-10-13T07:00:00Z")
        val device = "33333333-3333-4333-8333-333333333333"
        val group = "99999999-9999-4999-8999-999999999999"
        ledger.saveConsent(ns, LocalConsent(Participation(alarm, user, true, 4, 3, allowRemoteDismiss = true, dismissConsentEpoch = 2)))
        ledger.revokeConsentLocally(ns, alarm, user, setOf(ActionType.DISMISS), "c1", t0)
        ledger.applyServerReceive(ns, device, true)
        ledger.enqueueRevocation(ns, RevocationKind.DEVICE_RECEIVE_OFF, device, """{"alarmEnabled":false}""", "d1", t0)
        assertEquals(Outcome.APPLIED, ledger.applyServerSharing(ns, group, true, 5))
        ledger.enqueueRevocation(ns, RevocationKind.SHARE_OFF, group, """{"shareResponse":false,"baseShareRevision":"5"}""", "s1", t0)
        val rows = ledger.due(ns, t0).map { it.id }
        fun effective() = listOf(ledger.loadConsent(ns, alarm, user)!!.allows(ActionType.DISMISS), ledger.receiveEnabled(ns, device), ledger.shareResponse(ns, group))
        // No answer, retryable answers and refusals a retry cannot change (400/409/422) alike keep all three queued and blocking.
        listOf(null, 401, 408, 429, 500, 503, 400, 409, 422).forEach { status ->
            rows.forEach { assertEquals(false, ledger.fail(it, status, "refused", later), "status $status") }
        }
        assertEquals(listOf(false, false, false), effective())
        assertEquals(3, ledger.logoutWarning(ns).revocations)
        // The error stays on each row for the app: what, which target, how many attempts, the last answer, the latest refusal.
        assertEquals(listOf(RevocationError(RevocationKind.CONSENT_REVOKE, alarm, 9, 422, "refused", 422),
            RevocationError(RevocationKind.DEVICE_RECEIVE_OFF, device, 9, 422, "refused", 422),
            RevocationError(RevocationKind.SHARE_OFF, group, 9, 422, "refused", 422)), ledger.revocationErrors(ns))
        // Tried again at the given time with the same key. Refused, they count as sent: the session revoke does not wait for them.
        ledger.enqueue(ns, OutboxItem("logout", OutboxKind.SESSION_REVOKE, "device", "{}"), t0)
        assertEquals(listOf("logout"), ledger.due(ns, t0).map { it.idempotency_key })
        assertEquals(listOf("c1", "d1", "s1", "logout"), ledger.due(ns, later).map { it.idempotency_key })
        // A terminal answer (403/404/410: the alarm, device or membership is gone) ends each; the server value decides.
        assertEquals(listOf(true, true, true), rows.zip(listOf(403, 404, 410)).map { (id, status) -> ledger.fail(id, status, "gone", later) })
        assertEquals(listOf(true, true, true), effective())
        assertEquals(emptyList(), ledger.revocationErrors(ns))
        assertEquals(listOf("logout"), ledger.due(ns, later).map { it.idempotency_key })
        // An ordinary row still ends on a refusal; a 2xx is never a failure; a row that is gone changes nothing.
        ledger.enqueue(ns, upload("a1"), t0)
        assertEquals(true, ledger.fail(ledger.due(ns, later).first { it.idempotency_key == "a1" }.id, 422, "UNPROCESSABLE", later))
        assertFails { ledger.fail(rows[0], 200, "ok", later) }
        assertEquals(false, ledger.fail(999, 404, "gone", later))
    }

    /** Review alt2 re-check (orchestrator decision): PRD 6.4 해석 — a refusal reached the server, so the revoke counts as sent. */
    @Test fun aRefusedRevocationReleasesTheSessionRevokeButKeepsBlocking() {
        val t0 = t("2026-10-13T06:00:00Z")
        ledger.saveConsent(ns, LocalConsent(Participation(alarm, user, true, 4, 3, allowRemoteDismiss = true, dismissConsentEpoch = 2)))
        ledger.revokeConsentLocally(ns, alarm, user, setOf(ActionType.DISMISS), "c1", t0)
        ledger.enqueue(ns, OutboxItem("logout", OutboxKind.SESSION_REVOKE, "device", "{}"), t0)
        val row = ledger.due(ns, t0).single().id
        // Only a transient failure so far: the session revoke still waits.
        ledger.fail(row, 503, "unavailable", t0)
        assertEquals(listOf("c1"), ledger.due(ns, t0).map { it.idempotency_key })
        // The server received it and refused it (400): it counts as sent, so the session revoke may go (PRD 6.4 해석).
        ledger.fail(row, 400, "refused", t0)
        assertEquals(listOf("c1", "logout"), ledger.due(ns, t0).map { it.idempotency_key })
        // A later transient failure does not take that back; the revoke itself stays queued and blocking.
        ledger.fail(row, 503, "unavailable", t0)
        assertEquals(listOf("c1", "logout"), ledger.due(ns, t0).map { it.idempotency_key })
        assertEquals(false, ledger.loadConsent(ns, alarm, user)!!.allows(ActionType.DISMISS))
        assertEquals(listOf(RevocationError(RevocationKind.CONSENT_REVOKE, alarm, 3, 503, "unavailable", 400)), ledger.revocationErrors(ns))
        // Logout: the revoke survives the purge (the session revoke does not) and goes first after the same account logs in again.
        ledger.purgeNamespace(ns)
        assertEquals(listOf("c1"), ledger.due(ns, t0).map { it.idempotency_key })
        ledger.applyServerConsent(ns, Participation(alarm, user, true, 4, 3, allowRemoteDismiss = true, dismissConsentEpoch = 2))
        assertEquals(false, ledger.loadConsent(ns, alarm, user)!!.allows(ActionType.DISMISS))
        ledger.enqueue(ns, upload("a1"), t0)
        assertEquals(listOf("c1", "a1"), ledger.due(ns, t0).map { it.idempotency_key })
        // A revoke that met only transient failures still holds the next session revoke.
        ledger.revokeConsentLocally(ns, alarm, user, setOf(ActionType.SNOOZE), "c2", t0)
        ledger.enqueue(ns, OutboxItem("logout2", OutboxKind.SESSION_REVOKE, "device", "{}"), t0)
        ledger.fail(ledger.due(ns, t0).first { it.idempotency_key == "c2" }.id, null, "offline", t0)
        assertEquals(listOf("c1", "c2", "a1"), ledger.due(ns, t0).map { it.idempotency_key })
    }

    @Test fun revocationKindsAreKeptWhenAnUploaderCannotRouteThem() {
        RevocationKind.entries.forEach { assertTrue(OutboxRouting.keepWhenUnmapped(it.name), it.name) }
        listOf("ACTION", "IMPORT", "ACK", "SESSION_REVOKE", "ALARM_WRITE", "SOMETHING_NEW").forEach { assertEquals(false, OutboxRouting.keepWhenUnmapped(it), it) }
    }

    /** s1-verification 10.6 M4 착수 조건 2: a late answer to a row that already ended (2xx or terminal) changes nothing. */
    @Test fun aFinishedRowStaysFinished() {
        val t0 = t("2026-10-13T06:00:00Z")
        val device = "33333333-3333-4333-8333-333333333333"
        val group = "99999999-9999-4999-8999-999999999999"
        fun status(key: String) = driver.executeQuery(null, "SELECT status FROM outbox WHERE idempotency_key = '$key'",
            { c -> c.next(); app.cash.sqldelight.db.QueryResult.Value(c.getString(0)) }, 0).value
        fun id(key: String) = ledger.due(ns, t0).first { it.idempotency_key == key }.id
        // Ordinary rows: DONE stays DONE after a late 404, DEAD stays DEAD after a late 2xx.
        ledger.enqueue(ns, upload("a1"), t0)
        ledger.enqueue(ns, upload("a2"), t0)
        val a1 = id("a1"); val a2 = id("a2")
        ledger.complete(a1)
        assertEquals(false, ledger.fail(a1, 404, "gone", t0))
        assertEquals(false, ledger.fail(a1, 503, "unavailable", t0))
        assertEquals(true, ledger.fail(a2, 404, "gone", t0))
        ledger.complete(a2)
        assertEquals(false, ledger.fail(a2, 410, "gone", t0))
        assertEquals(listOf("DONE", "DEAD"), listOf(status("a1"), status("a2")))
        // Revocations: the answer ended it, a late terminal answer does not turn it DEAD; a terminal end is not revived by a late answer.
        ledger.applyServerReceive(ns, device, true)
        ledger.enqueueRevocation(ns, RevocationKind.DEVICE_RECEIVE_OFF, device, """{"alarmEnabled":false}""", "d1", t0)
        ledger.enqueueRevocation(ns, RevocationKind.SHARE_OFF, group, """{"shareResponse":false,"baseShareRevision":"5"}""", "s1", t0)
        val d1 = id("d1"); val s1 = id("s1")
        ledger.completeReceiveOff(ns, d1, false)
        assertEquals(false, ledger.fail(d1, 403, "gone", t0))
        assertEquals(true, ledger.fail(s1, 404, "gone", t0))
        ledger.completeShareOff(ns, s1, false, 6)
        assertEquals(listOf("DONE", "DEAD"), listOf(status("d1"), status("s1")))
        assertEquals(false, ledger.receiveEnabled(ns, device))
        assertEquals(0, ledger.outboxCount(ns, "PENDING"))
    }

    /** Review alt2 (P9) 3: a repeated answer (two passes at once) for a row that already ended never overwrites a newer value. */
    @Test fun aLateAnswerToAnEndedRowChangesNothing() {
        val t0 = t("2026-10-13T06:00:00Z")
        val device = "33333333-3333-4333-8333-333333333333"
        val group = "99999999-9999-4999-8999-999999999999"
        fun id(key: String) = ledger.due(ns, t0).first { it.idempotency_key == key }.id
        ledger.applyServerReceive(ns, device, true)
        ledger.enqueueRevocation(ns, RevocationKind.DEVICE_RECEIVE_OFF, device, """{"alarmEnabled":false}""", "d1", t0)
        val d1 = id("d1")
        ledger.completeReceiveOff(ns, d1, false)
        ledger.applyServerReceive(ns, device, true)  // turned on again elsewhere, read after the off
        ledger.completeReceiveOff(ns, d1, false)     // the second pass hands over the same answer
        assertEquals(true, ledger.receiveEnabled(ns, device))
        assertEquals(Outcome.APPLIED, ledger.applyServerSharing(ns, group, true, 5))
        ledger.enqueueRevocation(ns, RevocationKind.SHARE_OFF, group, """{"shareResponse":false,"baseShareRevision":"5"}""", "s1", t0)
        val s1 = id("s1")
        assertEquals(true, ledger.fail(s1, 404, "gone", t0))
        ledger.completeShareOff(ns, s1, false, 6)    // an answer after the terminal one is not taken
        assertEquals(true, ledger.shareResponse(ns, group))
        val on = Participation(alarm, user, true, 4, 3, allowRemoteDismiss = true, dismissConsentEpoch = 2)
        ledger.saveConsent(ns, LocalConsent(on))
        ledger.revokeConsentLocally(ns, alarm, user, setOf(ActionType.DISMISS), "c1", t0)
        val c1 = id("c1")
        assertEquals(true, ledger.fail(c1, 410, "gone", t0))
        ledger.completeConsentRevoke(ns, c1, on.copy(revision = 6, allowRemoteDismiss = false, dismissConsentEpoch = 3))
        assertEquals(4L, ledger.loadConsent(ns, alarm, user)!!.confirmed.revision)
        // An ordinary row of an unknown kind can be ended with a reason; a revocation never is.
        ledger.enqueue(ns, OutboxItem("w1", OutboxKind.ALARM_WRITE, alarm, "{}"), t0)
        val w1 = id("w1")
        assertEquals(true, ledger.drop(w1, "UNKNOWN_KIND"))
        assertEquals(false, ledger.drop(w1, "UNKNOWN_KIND"))
        assertEquals(3, ledger.outboxCount(ns, "DEAD"))
        ledger.revokeConsentLocally(ns, alarm, user, setOf(ActionType.SNOOZE), "c2", t0)
        assertFails { ledger.drop(id("c2"), "UNKNOWN_KIND") }
    }

    /** s1-verification 10.6 M4 착수 조건 5: re-login/reconnect brings open revocations forward, nothing else. */
    @Test fun reconnectBringsOpenRevocationsForward() {
        val t0 = t("2026-10-13T06:00:00Z")
        val sixHours = t("2026-10-13T12:00:00Z")
        val now = t("2026-10-13T06:30:00Z")
        ledger.saveConsent(ns, LocalConsent(Participation(alarm, user, true, 4, 3, allowRemoteDismiss = true, dismissConsentEpoch = 2)))
        ledger.revokeConsentLocally(ns, alarm, user, setOf(ActionType.DISMISS), "c1", t0)
        ledger.enqueueRevocation(ns, RevocationKind.DEVICE_RECEIVE_OFF, "d", "{}", "d1", t0)
        ledger.enqueueRevocation(ns, RevocationKind.SHARE_OFF, "g", "{}", "s1", t0)
        ledger.enqueueRevocation(ns, RevocationKind.SHARE_OFF, "g2", "{}", "s2", t0)
        ledger.enqueue(ns, upload("a1"), t0)
        ledger.enqueue(other, upload("o1"), t0)
        ledger.enqueueRevocation(other, RevocationKind.SHARE_OFF, "g", "{}", "o2", t0)
        val rows = ledger.due(ns, t0).associate { it.idempotency_key to it.id }
        // Refused (6-hour backoff), offline, rate limited, ended; the ordinary row and the other namespace wait too.
        ledger.fail(rows.getValue("c1"), 400, "refused", sixHours)
        ledger.fail(rows.getValue("d1"), null, "offline", sixHours)
        ledger.fail(rows.getValue("s1"), 429, "slow down", sixHours)
        ledger.fail(rows.getValue("s2"), 404, "gone", sixHours)
        ledger.fail(rows.getValue("a1"), 503, "unavailable", sixHours)
        ledger.due(other, t0).forEach { ledger.fail(it.id, 503, "unavailable", sixHours) }
        assertEquals(emptyList(), ledger.due(ns, now).map { it.idempotency_key })
        assertEquals(3, ledger.expediteRevocations(ns, now))
        assertEquals(listOf("c1", "d1", "s1"), ledger.due(ns, now).map { it.idempotency_key })
        assertEquals(emptyList(), ledger.due(other, now).map { it.idempotency_key })
        // Already due rows are not pushed back; repeating it is harmless.
        assertEquals(0, ledger.expediteRevocations(ns, now))
        assertEquals(listOf("c1", "d1", "s1"), ledger.due(ns, now).map { it.idempotency_key })
        assertEquals(400, ledger.revocationErrors(ns).first().refusedStatus)
    }

    private fun db() = AlarmDatabase(driver)
}
