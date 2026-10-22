package app.larmu.storage

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.AlarmDefinition
import app.larmu.shared.domain.AlarmEditor
import app.larmu.shared.domain.AlarmScope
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
import app.larmu.shared.domain.RemoteEffect
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.ScheduleVersion
import app.larmu.shared.domain.WeekdaySet
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.AfterTest
import kotlin.test.Test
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
        ledger.advanceCursor(other, 5, t("2026-10-13T06:00:00Z"))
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
        ledger.retry(due[0].id, t("2026-10-13T06:00:30Z"), "503")
        ledger.dead(due[1].id, "403")
        assertTrue(ledger.due(ns, t0).isEmpty())
        assertEquals(listOf("k1"), ledger.due(ns, t("2026-10-13T06:00:30Z")).map { it.idempotency_key })
        assertEquals(1, ledger.due(ns, t("2026-10-13T06:00:30Z")).single().attempt)
        ledger.complete(due[0].id)
        assertEquals(1, ledger.outboxCount(ns, "DONE"))
        assertEquals(1, ledger.outboxCount(ns, "DEAD"))
        ledger.advanceCursor(ns, 10, t0)
        ledger.advanceCursor(ns, 7, t0)
        assertEquals(10, ledger.cursor(ns))
        ledger.resetCursor(ns)
        assertNull(ledger.cursor(ns))
    }

    @Test fun pendingRevokePersistsWithItsUpload() {
        val participation = Participation(alarm, user, true, 4, 3, allowRemoteSnooze = true, snoozeScope = ActionScope.CONSENTED_GROUP, snoozeConsentEpoch = 2)
        ledger.saveConsent(ns, LocalConsent(participation))
        val revoked = ledger.revokeConsentLocally(ns, alarm, user, setOf(ActionType.SNOOZE), OutboxItem("rv1", OutboxKind.CONSENT_REVOKE, alarm, """{"type":"SNOOZE"}"""), t("2026-10-13T06:00:00Z"))
        assertEquals(false, revoked.allows(ActionType.SNOOZE))
        assertEquals(revoked, ledger.loadConsent(ns, alarm, user))
        assertEquals(1, ledger.outboxCount(ns, "PENDING"))
    }

    @Test fun sessionRoundTrip() {
        val session = Session(ns, "0b7e7a64-1d1c-4a9b-9a0f-3c2d1e0f9a8b", null, "inst-1", 1, null)
        ledger.saveSession(session)
        assertEquals(session, ledger.session(ns))
        assertNull(ledger.session(other))
    }

    @Test fun deviceSettingsReservationsAndOldHistoryStayOutOfReconcile() {
        ledger.saveDefinition(ns, definition)
        ledger.saveDeviceSetting(ns, DeviceAlarmSetting(alarm, RingingModeSetting.VIBRATE_ONLY, true), t("2026-10-01T00:00:00Z"))
        assertEquals(DeviceAlarmSetting(alarm, RingingModeSetting.VIBRATE_ONLY, true), ledger.deviceSetting(ns, alarm))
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
        ledger.complete(ledger.due(ns, t("2026-10-13T06:01:00Z")).first { it.idempotency_key == "r1" }.id)
        ledger.purgeNamespace(ns)
        assertEquals(listOf("r2", "c1"), ledger.due(ns, t("2026-10-13T06:01:00Z")).map { it.idempotency_key }, "pending revocations stay for the same account")
        assertEquals(listOf("o1"), ledger.due(other, t("2026-10-13T06:01:00Z")).map { it.idempotency_key }, "other namespaces untouched")
    }

    @Test fun pendingGrantPersistsAndAdoptsTheServerValueOnRejection() {
        val on = Participation(alarm, user, true, 4, 3, allowRemoteDismiss = true, dismissScope = ActionScope.CONSENTED_GROUP, dismissConsentEpoch = 2)
        ledger.saveConsent(ns, LocalConsent(on))
        ledger.revokeConsentLocally(ns, alarm, user, setOf(ActionType.DISMISS), OutboxItem("rv1", OutboxKind.CONSENT_REVOKE, alarm, """{"type":"DISMISS"}"""), t("2026-10-13T06:00:00Z"))
        val granted = ledger.grantConsentLocally(ns, alarm, user, setOf(ActionType.DISMISS))
        assertEquals(granted, ledger.loadConsent(ns, alarm, user))
        assertEquals(4, granted.pendingGrant!!.baseRevision)
        assertEquals(false, granted.allows(ActionType.DISMISS), "a pending grant never allows incoming commands")
        // The revoke answer shows another write in between (revision 6, not 5): the grant is rejected and the server value adopted.
        val server = Participation(alarm, user, true, 6, 3, dismissConsentEpoch = 3)
        val (synced, _) = ledger.loadConsent(ns, alarm, user)!!.applyServer(server)
        assertTrue(synced.reconsentBase(server) is app.larmu.shared.domain.ReconsentCas.Base.Rejected)
        ledger.saveConsent(ns, synced.rejectGrant(server))
        val stored = ledger.loadConsent(ns, alarm, user)!!
        assertEquals(setOf(ActionType.DISMISS), stored.unmet)
        assertEquals(app.larmu.shared.domain.ConsentSource.SNAPSHOT, stored.source)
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
        ledger.retry(r1.id, t("2026-10-13T06:05:00Z"), "503")
        // The revocation waits for its retry: the session revoke must not go first and end the session it still needs.
        assertEquals(listOf("a1"), ledger.due(ns, t("2026-10-13T06:01:00Z")).map { it.idempotency_key })
        assertEquals(listOf("r1", "a1"), ledger.due(ns, t("2026-10-13T06:05:00Z")).map { it.idempotency_key })
        ledger.complete(r1.id)
        assertEquals(listOf("a1", "s1"), ledger.due(ns, t("2026-10-13T06:05:00Z")).map { it.idempotency_key })
    }

    @Test fun pendingRevocationsBeatTheSnapshotAfterAPurge() {
        val t0 = t("2026-10-13T06:00:00Z")
        val on = Participation(alarm, user, true, 4, 3, allowRemoteDismiss = true, allowRemoteSnooze = true, dismissScope = ActionScope.CONSENTED_GROUP,
            snoozeScope = ActionScope.CONSENTED_GROUP, dismissConsentEpoch = 2, snoozeConsentEpoch = 2)
        ledger.saveConsent(ns, LocalConsent(on))
        ledger.revokeConsentLocally(ns, alarm, user, setOf(ActionType.DISMISS), OutboxItem("rv1", OutboxKind.CONSENT_REVOKE, alarm, """{"type":"DISMISS"}"""), t0)
        ledger.purgeNamespace(ns)
        assertNull(ledger.loadConsent(ns, alarm, user))
        // Same account, next login: the revoke has not reached the server, whose snapshot still says ON. The pending revoke wins.
        ledger.saveConsent(ns, LocalConsent(on))
        val loaded = ledger.loadConsent(ns, alarm, user)!!
        assertEquals(false, loaded.allows(ActionType.DISMISS))
        assertEquals(true, loaded.allows(ActionType.SNOOZE))
        assertEquals(false, loaded.receiver(ActionType.DISMISS).allow && !loaded.receiver(ActionType.DISMISS).pendingRevoke)
        // A payload that cannot be read counts as both types (fail-safe).
        ledger.enqueue(ns, OutboxItem("rv2", OutboxKind.CONSENT_REVOKE, alarm, "not json"), t0)
        assertEquals(setOf(ActionType.DISMISS, ActionType.SNOOZE), ledger.loadConsent(ns, alarm, user)!!.pendingRevoke)
        // Once the server shows them revoked and the rows are done, nothing is held back any more.
        ledger.due(ns, t0).forEach { ledger.complete(it.id) }
        val off = on.copy(revision = 6, allowRemoteDismiss = false, allowRemoteSnooze = false, dismissScope = ActionScope.SELF_DEVICES,
            snoozeScope = ActionScope.SELF_DEVICES, dismissConsentEpoch = 3, snoozeConsentEpoch = 3)
        ledger.saveConsent(ns, ledger.loadConsent(ns, alarm, user)!!.applyServer(off).first)
        assertEquals(emptySet(), ledger.loadConsent(ns, alarm, user)!!.pendingRevoke)
        // Receiving-off and sharing-off follow the same rule against the snapshot's device/group values.
        val device = "33333333-3333-4333-8333-333333333333"; val group = "99999999-9999-4999-8999-999999999999"
        ledger.enqueueRevocation(ns, RevocationKind.DEVICE_RECEIVE_OFF, device, """{"alarmEnabled":false}""", "d1", t0)
        ledger.enqueueRevocation(ns, RevocationKind.SHARE_OFF, group, """{"shareResponse":false}""", "s1", t0)
        ledger.purgeNamespace(ns)
        assertEquals(false, ledger.receiveEnabled(ns, device, serverValue = true))
        assertEquals(true, ledger.receiveEnabled(ns, "44444444-4444-4444-8444-444444444444", serverValue = true))
        assertEquals(false, ledger.shareResponse(ns, group, serverValue = true))
        assertEquals(false, ledger.receiveEnabled(other, device, serverValue = false))
        ledger.due(ns, t0).forEach { ledger.complete(it.id) }
        assertEquals(true, ledger.receiveEnabled(ns, device, serverValue = true))
        assertEquals(true, ledger.shareResponse(ns, group, serverValue = true))
    }

    @Test fun revocationKindsAreKeptWhenAnUploaderCannotRouteThem() {
        RevocationKind.entries.forEach { assertTrue(OutboxRouting.keepWhenUnmapped(it.name), it.name) }
        listOf("ACTION", "IMPORT", "ACK", "SESSION_REVOKE", "ALARM_WRITE", "SOMETHING_NEW").forEach { assertEquals(false, OutboxRouting.keepWhenUnmapped(it), it) }
    }

    private fun db() = AlarmDatabase(driver)
}
