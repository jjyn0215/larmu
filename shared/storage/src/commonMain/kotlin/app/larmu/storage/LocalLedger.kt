package app.larmu.storage

import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.AlarmSound
import app.larmu.shared.domain.AlarmAggregateReducer
import app.larmu.shared.domain.AlarmDefinition
import app.larmu.shared.domain.AlarmRecord
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.CancelReason
import app.larmu.shared.domain.ConsentPolicy
import app.larmu.shared.domain.ConsentSource
import app.larmu.shared.domain.DefinitionDraft
import app.larmu.shared.domain.DraftContent
import app.larmu.shared.domain.DraftPolicy
import app.larmu.shared.domain.EffectRecord
import app.larmu.shared.domain.EffectRejection
import app.larmu.shared.domain.JournalEntry
import app.larmu.shared.domain.JournalStatus
import app.larmu.shared.domain.LedgerEntry
import app.larmu.shared.domain.LocalConsent
import app.larmu.shared.domain.Mark
import app.larmu.shared.domain.MemberEvent
import app.larmu.shared.domain.MemberOccurrence
import app.larmu.shared.domain.MemberReducer
import app.larmu.shared.domain.MemberStatus
import app.larmu.shared.domain.MonotonicSnooze
import app.larmu.shared.domain.OccurrencePlanner
import app.larmu.shared.domain.Outcome
import app.larmu.shared.domain.OwnKind
import app.larmu.shared.domain.OwnState
import app.larmu.shared.domain.Participation
import app.larmu.shared.domain.PendingGrant
import app.larmu.shared.domain.PlannedOccurrence
import app.larmu.shared.domain.ReconcileAction
import app.larmu.shared.domain.ReconcileDecision
import app.larmu.shared.domain.Reconciler
import app.larmu.shared.domain.ReconsentCas
import app.larmu.shared.domain.RevisionGuard
import app.larmu.shared.domain.RingingContract
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.ScheduleTimeline
import app.larmu.shared.domain.ScheduleVersion
import app.larmu.shared.domain.SeenEvents
import app.larmu.shared.domain.WeekdaySet
import app.larmu.shared.protocol.AckBatch
import app.larmu.shared.protocol.AlarmApplyReport
import app.larmu.shared.protocol.AlarmWrite
import app.larmu.shared.protocol.ApiStatus
import app.larmu.shared.protocol.ImportAlarm
import app.larmu.shared.protocol.ImportRequest
import app.larmu.shared.protocol.ScheduleRuleDto
import app.larmu.shared.protocol.ConsentRevokeRequest
import app.larmu.shared.protocol.ParticipationUpdate
import app.larmu.shared.protocol.ProtocolJson
import app.larmu.shared.protocol.RevokeType
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds

/** What a join carries besides taking part ([LocalLedger.writeJoin]): null keeps the snooze length known; a consent only after the two-step sheet. */
data class JoinWish(
    val snoozeMinutes: Int? = null,
    val dismissScope: ActionScope = ActionScope.SELF_DEVICES,
    val snoozeScope: ActionScope = ActionScope.SELF_DEVICES,
    val allowRemoteDismiss: Boolean = false,
    val allowRemoteSnooze: Boolean = false,
    /** PRD rev 11: a sound chosen with the join (null keeps the one the server has). */
    val sound: String? = null,
)

enum class SyncState { CONFIRMED, LOCAL_PENDING, CONFLICT }

enum class AppliedState { NONE, REGISTERED, REMOVED, FAILED }

/** [OPT_OUT] (v9): leaving a group alarm from this device ([LocalLedger.queueOptOut]), a participation CAS — not a revocation. */
enum class OutboxKind { ACTION, CONSENT_REVOKE, ALARM_WRITE, IMPORT, ACK, SESSION_REVOKE, OPT_OUT }

/**
 * The revocation outbox (design/final 철회 outbox, v4): ① remote consent revoke ② this account's device receiving off
 * ③ response sharing off. Already applied on this device, only the server write is pending; these rows are sent before
 * anything else and survive an account purge. An open row is the only record that the off is unsent (v5), and it ends only
 * together with the server's answer (LocalLedger.complete* methods) or as terminal. Kept apart from [OutboxKind] so existing
 * exhaustive mappings stay valid; the stored `kind` strings share the outbox table (CONSENT_REVOKE is the same string in both).
 */
enum class RevocationKind { CONSENT_REVOKE, DEVICE_RECEIVE_OFF, SHARE_OFF }

/**
 * Queuing revocation rows needs an uploader that routes every [RevocationKind] (or at least keeps such rows, see
 * [OutboxRouting.keepWhenUnmapped]); an uploader that ends unknown kinds as terminal would drop the revocation silently.
 */
@RequiresOptIn(message = "Uploaders must route RevocationKind rows (or keep them, OutboxRouting.keepWhenUnmapped) before any are queued.")
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.FUNCTION)
annotation class RevocationOutboxApi

/**
 * Routing rules every outbox uploader shares (design/final 철회 outbox, PRD 6.4 큐·삭제). How an answer is read comes from
 * [ApiStatus] (P9, the same rule as the API client); this object only adds which stored kinds are revocations.
 */
object OutboxRouting {
    private val REVOCATIONS = RevocationKind.entries.map { it.name }.toSet()

    /** PRD 6.4 큐·삭제: the answers that end a row for good — the target is gone or not ours. */
    val TERMINAL: Set<Int> = ApiStatus.TERMINAL

    fun isRevocation(kind: String): Boolean = kind in REVOCATIONS

    /**
     * A stored kind the uploader cannot route (yet): a revocation is kept PENDING for a later version — dropping it would leave
     * the server side ON — while any other unknown kind ends as terminal.
     */
    fun keepWhenUnmapped(kind: String): Boolean = isRevocation(kind)

    /**
     * Whether a non-2xx answer [status] (null: none) ends a row of [kind] for good. No answer, 401, 408, 429 and 5xx never do
     * (retried with backoff and the same key). Any other answer ends an ordinary row — a retry cannot change a 400/409/422
     * either — but a revocation only on [TERMINAL]: FR-025, an off never lapses silently, so 400/409/422 keep it queued.
     */
    fun ends(kind: String, status: Int?): Boolean = ApiStatus.endsRow(isRevocation(kind), status)

    /**
     * A revocation answer that keeps the row although the server received it and said no (400/409/422 and the like). The
     * revocation counts as sent from then on (PRD 6.4 해석: 거절 수신 = 보냄): it no longer holds the session revoke, while the row
     * stays queued and blocking and is sent again (also after the same account logs in again).
     */
    fun refused(kind: String, status: Int?): Boolean = ApiStatus.refused(isRevocation(kind), status)
}

/**
 * A revocation still queued after a failed attempt (design/final 철회 outbox): the app shows that the off holds on this device
 * but the server has not taken it. [status] is the last attempt's HTTP answer, null when there was none (offline, timeout);
 * [refusedStatus] the latest refusal ([OutboxRouting.refused]), kept through later failures, null if never refused.
 */
data class RevocationError(
    val kind: RevocationKind, val aggregateId: String, val attempts: Long, val status: Int?, val error: String, val refusedStatus: Int? = null,
)

/** What a logout would leave behind (design/final 로그아웃·재로그인): unsent drafts are lost, revocations and opt-outs stay queued. */
data class LogoutWarning(val drafts: Long, val revocations: Long, val optOuts: Long = 0)

/**
 * Device ringing preference (PRD 3.1 기기별 소리/진동). [SOUND] is sound with vibration (the v3 name, kept so stored rows and the
 * Direct Boot copy keep their meaning), [SOUND_ONLY] sound without vibration (v7, 2026-10-24 소리만), [VIBRATE_ONLY] no audio.
 */
enum class RingingModeSetting { SOUND, SOUND_ONLY, VIBRATE_ONLY }

/**
 * OS API used for a reservation: the exact alarm clock or the inexact fallback outside the 5s KPI (PRD 6.3.3), or [IN_PROCESS],
 * the desktop app's own timer (v14, M10 L4: rings only while it runs and the PC is awake, outside the KPI, NFR-002).
 */
enum class ReservationApi { ALARM_CLOCK, ALLOW_WHILE_IDLE, IN_PROCESS }

data class DeviceAlarmSetting(val alarmId: String, val mode: RingingModeSetting, val enabled: Boolean)

/**
 * This phone's own sound for one alarm (sound-plan 6, Android "휴대폰 소리 고르기"): a content URI picked with the system picker and
 * its title then. Never synced; it rings before the participation's sound. [missing]: the last check could not open it.
 */
data class DeviceSound(val alarmId: String, val uri: String, val title: String?, val missing: Boolean)

data class OutboxItem(val idempotencyKey: String, val kind: OutboxKind, val aggregateId: String, val payload: String)

/**
 * Typed façade over the SQLDelight ledger (PRD 6.2/7.1). Every write that the domain requires to be atomic runs
 * in one SQLite transaction; the OS reservation happens only after commit (callers use [unapplied] and
 * [markApplied]). All rows are scoped by [ownerNs] (local owner or account), never mixed.
 *
 * [signedIn] says whether the account of a namespace is signed in on this device now. The app answers from its session store
 * (I3-3 review L4): an account signed in before the ledger kept a session row for it has none until the start's align. The
 * default is the ledger's own session row.
 */
class LocalLedger(
    private val db: AlarmDatabase,
    private val signedIn: (ns: String) -> Boolean = { ns -> db.syncQueries.selectSession(ns).executeAsOneOrNull() != null },
) {
    private val defs get() = db.definitionQueries
    private val occ get() = db.occurrenceQueries
    private val mem get() = db.memberQueries
    private val sync get() = db.syncQueries
    private val device get() = db.deviceQueries

    /** Groups several façade calls into one SQLite transaction (nested calls join it). */
    fun <T> inTransaction(block: () -> T): T = db.transactionWithResult { block() }

    // ---------------- definitions ----------------

    fun loadRecord(ns: String, alarmId: String): AlarmRecord? {
        val mark = defs.selectRevisionMark(ns, KIND_ALARM, alarmId).executeAsOneOrNull()
        val row = defs.selectDefinition(ns, alarmId).executeAsOneOrNull()
        if (mark == null && row == null) return null
        val versions = defs.selectVersions(ns, alarmId).executeAsList().map { it.toDomain() }
        val definition = row?.let { r ->
            val current = versions.first { it.version == r.schedule_version }
            AlarmDefinition(r.alarm_id, AlarmScope.valueOf(r.scope), r.owner_user_id, r.group_id, r.title, r.revision, current, r.deleted_at_ms?.let(::instant),
                r.ringable_from_ms?.let(::instant))
        }
        return AlarmRecord(alarmId, definition, versions, mark?.revision ?: definition!!.revision, mark?.deleted_at_ms?.let(::instant),
            SeenEvents(mem.selectSeen(ns, alarmScope(alarmId)).executeAsList()))
    }

    /**
     * The plan of [alarmId] the Reconciler reads (S1-d9): bounded by when the alarm came to the account and, for a group alarm,
     * by when [userId] took part — nothing before the later is this account's to ring unless this device recorded it.
     */
    fun timeline(ns: String, alarmId: String, userId: String): ScheduleTimeline? {
        val record = loadRecord(ns, alarmId) ?: return null
        val optedInAt = if (record.definition?.scope == AlarmScope.GROUP) loadConsent(ns, alarmId, userId)?.confirmed?.optedInAt else null
        return record.timeline(optedInAt)
    }

    /** Alarms with a stored definition (including tombstoned ones that may still own an open occurrence). */
    fun alarmIds(ns: String): List<String> = defs.selectDefinitions(ns).executeAsList().map { it.alarm_id }

    /** Local (offline personal) or confirmed definition write, keeping the version history. */
    fun saveDefinition(ns: String, definition: AlarmDefinition, syncState: SyncState = SyncState.CONFIRMED, baseRevision: Long? = null) = db.transaction {
        val record = loadRecord(ns, definition.id)
        val versions = ((record?.versions ?: emptyList()).filter { it.version != definition.scheduleVersion } + definition.schedule)
        saveRecord(ns, AlarmRecord(definition.id, definition, versions, definition.revision, definition.deletedAt, record?.seen ?: SeenEvents()), syncState, baseRevision)
    }

    /**
     * ALARM_UPSERT through the shared reducer; persisted only when applied. Taken over a change of this device not on the server
     * yet (a personal alarm's LOCAL_PENDING edit, I3-5), the server's versions are the alarm's ([adoptServerVersions]); that
     * change still goes, and meets this one as a 409.
     */
    fun applyAlarmUpsert(ns: String, eventId: String, definition: AlarmDefinition): Outcome = db.transactionWithResult {
        val pendingHere = defs.selectDefinition(ns, definition.id).executeAsOneOrNull()?.sync_state?.let { it != SyncState.CONFIRMED.name } == true
        val result = AlarmAggregateReducer.upsert(loadRecord(ns, definition.id), eventId, definition)
        saveRecord(ns, result.record, SyncState.CONFIRMED, null)
        if (pendingHere && result.outcome == Outcome.APPLIED) adoptServerVersions(ns, definition, listOf(definition.schedule))
        result.outcome
    }

    /**
     * A server definition taken over a local pending change: a version of the same number is the server's (the local one was
     * made by the pending change), versions above the server's current one were the pending change's alone and go.
     */
    private fun adoptServerVersions(ns: String, server: AlarmDefinition, versions: List<ScheduleVersion>) {
        defs.deleteVersionsAbove(ns, server.id, server.scheduleVersion)
        (versions + server.schedule).distinctBy { it.version }.forEach { defs.replaceVersion(it.toRow(ns, server.id)) }
    }

    /** ALARM_DELETE: tombstone high-watermark even if the definition never arrived. */
    fun applyAlarmDelete(ns: String, eventId: String, alarmId: String, revision: Long, deletedAt: Instant): Outcome = db.transactionWithResult {
        val result = AlarmAggregateReducer.delete(loadRecord(ns, alarmId), eventId, revision, deletedAt, alarmId)
        saveRecord(ns, result.record, SyncState.CONFIRMED, null)
        result.outcome
    }

    private fun saveRecord(ns: String, record: AlarmRecord, syncState: SyncState, baseRevision: Long?) {
        record.versions.forEach { v -> defs.insertVersion(v.toRow(ns, record.alarmId)) }
        record.definition?.let { d ->
            defs.upsertDefinition(Alarm_definition(ns, d.id, d.scope.name, d.ownerUserId, d.groupId, d.title, d.revision, d.scheduleVersion,
                d.deletedAt?.toEpochMilliseconds(), syncState.name, baseRevision, d.ringableFrom?.toEpochMilliseconds()))
        }
        defs.upsertRevisionMark(Revision_mark(ns, KIND_ALARM, record.alarmId, record.revision, if (record.isTombstoned) 1 else 0, record.deletedAt?.toEpochMilliseconds()))
        saveSeen(ns, alarmScope(record.alarmId), record.seen)
    }

    // ---------------- account sync (I3-4) ----------------

    /**
     * A snapshot's alarm (`GET /sync/snapshot`, one consistent read): its definition and every schedule version that can still own
     * an open occurrence. Taken when newer than what is here — not higher changes nothing (DUPLICATE when equal, STALE when lower);
     * local versions not in the snapshot stay (an open occurrence may still own one). A tombstone here wins (REJECTED, no partial
     * resurrection) — except when [restored]: the server's log went back (restored from a backup) and it is the authority, so its
     * alarm is taken whatever the revision and a tombstone here gives way. A schedule that would not keep its versions in order is
     * REJECTED.
     */
    fun applySnapshotAlarm(ns: String, definition: AlarmDefinition, versions: List<ScheduleVersion>, restored: Boolean = false): Outcome =
        db.transactionWithResult {
            val record = loadRecord(ns, definition.id)
            if (record != null && !restored) {
                if (record.isTombstoned) return@transactionWithResult Outcome.REJECTED
                val decision = RevisionGuard.decide(record.revision.takeIf { it > 0 }, definition.revision)
                if (decision != Outcome.APPLIED) return@transactionWithResult decision
            }
            val incoming = (versions + definition.schedule).distinctBy { it.version }
            // Restored (I3-4 review M3): a local version above the server's was written before the restore and goes; under the
            // same number the server's content stands. Older local versions stay for the occurrences they may still own.
            val kept = record?.versions.orEmpty().filter { v -> incoming.none { it.version == v.version } && (!restored || v.version < definition.scheduleVersion) }
            val merged = (kept + incoming).sortedBy { it.version }
            if (!merged.zipWithNext().all { (a, b) -> b.effectiveAt > a.effectiveAt }) return@transactionWithResult Outcome.REJECTED
            if (restored && record != null) defs.deleteVersions(ns, definition.id) // the server's versions replace what differs
            val pendingHere = defs.selectDefinition(ns, definition.id).executeAsOneOrNull()?.sync_state?.let { it != SyncState.CONFIRMED.name } == true
            saveRecord(ns, AlarmRecord(definition.id, definition, merged, definition.revision, null, record?.seen ?: SeenEvents()), SyncState.CONFIRMED, null)
            if (pendingHere) adoptServerVersions(ns, definition, incoming)
            Outcome.APPLIED
        }

    /**
     * An alarm the account no longer sees (gone from its snapshot: its group left, or deleted before the tombstone window) is
     * forgotten here — its definition, versions, revision mark, participation copy and device setting — not tombstoned: it may come
     * back (joined again). Its occurrences and member states stay for a started ring to end (the caller released the others).
     */
    fun forgetAlarm(ns: String, alarmId: String) = db.transaction {
        // Its unsent writes cannot reach it any more (I3-5): ended with the reason; its draft goes with it.
        sync.endOpenWrites(ALARM_GONE, ns, alarmId)
        sync.endOpenWrites(ALARM_GONE, ns, participationAggregate(alarmId))
        sync.endOpenWrites(ALARM_GONE, ns, bindingAggregate(alarmId))
        defs.deleteDefinition(ns, alarmId)
        defs.deleteVersions(ns, alarmId)
        defs.deleteRevisionMark(ns, KIND_ALARM, alarmId)
        defs.deleteDraft(ns, alarmId)
        mem.deleteSeen(ns, alarmScope(alarmId))
        sync.deleteConsent(ns, alarmId)
        device.deleteDeviceSetting(ns, alarmId)
    }

    /**
     * The server was restored from a backup (its log went back): its participation replaces the copy here whatever the revision
     * (the queued revokes and leave are still read from the outbox and still win). A pending grant does not survive it: it leaves
     * what was queued with it and is asked for again. A leave still queued here was not taken: it now goes on the restored
     * participation (a new key) — unless the server has this user not participating any more, then it is done and what waited for
     * it follows ([followLeave]).
     */
    fun replaceServerConsent(ns: String, server: Participation): LocalConsent = db.transactionWithResult {
        val granted = loadConsent(ns, server.alarmId, server.userId)?.pendingGrant?.types.orEmpty()
        sync.deleteConsent(ns, server.alarmId)
        saveConsent(ns, LocalConsent(server, queuedConsentRevokes(ns, server.alarmId), unmet = granted.filterNot { server.allows(it) }.toSet()))
        sync.selectOpenOptOut(ns, server.alarmId).executeAsOneOrNull()?.let { row ->
            if (server.optedIn) sync.rebaseOutbox(optOutBody(server, server.revision), "${row.idempotency_key.substringBefore(":r")}:r${server.revision}", row.id)
            else { sync.markOutboxDone(row.id); followLeave(ns, row, server, own = false) }
        }
        followRevokes(ns, null, server, onlyHeld = false)
        loadConsent(ns, server.alarmId, server.userId)!!
    }

    /** The server was restored: its response sharing in [groupId] replaces the value here whatever the share revision. */
    fun replaceServerSharing(ns: String, groupId: String, shareResponse: Boolean, shareRevision: Long) {
        sync.upsertShareState(Share_state(ns, groupId, if (shareResponse) 1 else 0, shareRevision))
    }

    // ---------------- account alarm writes (I3-5, FR-015) ----------------
    //
    // A personal alarm of the account changed here applies here at once (로컬 반영·대기 표시): LOCAL_PENDING on the server revision
    // it was made on — the revision mark stays there, so a change made elsewhere is still taken, and this one then meets it as a
    // 409. ALARM_WRITE rows carry it ([AlarmWrite], with the content it started from for the comparison). A 409 makes it a draft
    // to compare (REVISION_CONFLICT) and the latest rings meanwhile; a deletion wins over a change elsewhere.
    //
    // One aggregate's writes (the alarm, its participation `p:`, this device's binding `b:`) go one after another. The first open
    // row may be on its way — nothing marks a row handed to the sender — so it is never changed. A later change waits behind it in
    // one row (held by selectDueOutbox) that takes every further change; the first's answer moves it onto the revision just taken,
    // or ends it when the server now has what it says (I3-5 review A1).

    /**
     * [definition] — this device's change of the account's personal alarm (edited, switched, deleted) — applied here and queued
     * behind a write still open for it ([queueWrite]). [baseContent]/[baseVersion]/[baseRevision]: what it started from when that
     * is not the confirmed definition here (the import's content; the comparison edited again, DraftPolicy.reedit). False for an
     * alarm that is not the account's personal one.
     */
    fun writePersonal(
        ns: String, definition: AlarmDefinition, idempotencyKey: String, now: Instant, baseContent: AlarmWrite.Content? = null,
        baseVersion: Long? = null, baseRevision: Long? = null,
    ): Boolean = db.transactionWithResult {
        val row = defs.selectDefinition(ns, definition.id).executeAsOneOrNull() ?: return@transactionWithResult false
        if (row.scope != AlarmScope.PERSONAL.name || definition.scope != AlarmScope.PERSONAL) return@transactionWithResult false
        val first = sync.selectOpenWrite(ns, definition.id).executeAsOneOrNull()?.let { decodeWrite(it.payload) }
        val confirmed = row.sync_state == SyncState.CONFIRMED.name
        val base = baseRevision ?: if (confirmed) row.revision else row.base_revision ?: row.revision
        // The comparison's base: the confirmed content the first pending change started from, kept by every later one.
        val from = baseContent ?: first?.base ?: if (confirmed) loadRecord(ns, definition.id)?.definition?.let(::writeContent) else null
        val version = baseVersion ?: first?.baseScheduleVersion ?: row.schedule_version.takeIf { confirmed && baseContent == null }
        saveDefinition(ns, definition.copy(revision = row.revision), SyncState.LOCAL_PENDING, base)
        check(queueWrite(ns, definition.id, writeOf(definition, base, from, version), idempotencyKey, now)) { "duplicate idempotency key $idempotencyKey" }
        true
    }

    /**
     * The snooze length of the account's personal alarm [alarmId] changed here: a participation write on the confirmed one (D6:
     * a change elsewhere wins, [refuseAlarmWrite]); it applies once the server took it.
     */
    fun writeSnoozeMinutes(ns: String, alarmId: String, userId: String, minutes: Int, idempotencyKey: String, now: Instant): Boolean =
        writePreferences(ns, alarmId, userId, minutes, null, idempotencyKey, now)

    /**
     * The snooze length [minutes] and, when not null, the [sound] (sound-plan 4) chosen here for the account's alarm [alarmId]: one
     * participation write, as [writeSnoozeMinutes]. A null [sound] leaves it as the server has it.
     */
    fun writePreferences(ns: String, alarmId: String, userId: String, minutes: Int, sound: String?, idempotencyKey: String, now: Instant): Boolean =
        db.transactionWithResult {
            val confirmed = loadConsent(ns, alarmId, userId)?.confirmed ?: return@transactionWithResult false
            check(queueWrite(ns, participationAggregate(alarmId), snoozeWrite(confirmed, minutes, sound), idempotencyKey, now)) { "duplicate idempotency key $idempotencyKey" }
            true
        }

    /**
     * Joining the group alarm [alarmId] from here (FR-008 opt-in): a participation write on the revision known (0: no row yet),
     * with what [wish] says — by default the remote consents off and both scopes this device's own. Nothing is confirmed here: it
     * rings once the answer made the participation joined ([completeParticipationWrite]). It waits behind a write of the same
     * participation still open and for this alarm's unsent leave and revokes (selectDueOutbox).
     */
    fun writeJoin(ns: String, alarmId: String, userId: String, idempotencyKey: String, now: Instant, wish: JoinWish = JoinWish()): Boolean = db.transactionWithResult {
        val on = loadConsent(ns, alarmId, userId)?.confirmed ?: Participation(alarmId, userId, false, 0, null)
        check(queueWrite(ns, participationAggregate(alarmId), AlarmWrite(AlarmWrite.Op.PARTICIPATION, alarmId, on.revision, participation = ParticipationUpdate(true,
            wish.snoozeMinutes ?: on.snoozeMinutes, wish.dismissScope, wish.snoozeScope, wish.allowRemoteDismiss, wish.allowRemoteSnooze, on.revision,
            consentConfirmed = wish.allowRemoteDismiss || wish.allowRemoteSnooze, sound = wish.sound), join = true), idempotencyKey, now)) { "duplicate idempotency key $idempotencyKey" }
        true
    }

    /**
     * Turned off again while its join is still open. Held behind this alarm's leave or a revoke it was never sent: it just ends.
     * Otherwise it may be on its way, so the off waits behind it and goes on its answer. False when no join is open.
     */
    fun writeJoinWithdrawn(ns: String, alarmId: String, userId: String, idempotencyKey: String, now: Instant): Boolean = db.transactionWithResult {
        if (wantedParticipating(ns, alarmId) != true) return@transactionWithResult false
        val first = sync.selectOpenWrite(ns, participationAggregate(alarmId)).executeAsOne()
        if (sync.selectOpenOptOut(ns, alarmId).executeAsOneOrNull()?.let { it.id < first.id } == true || heldByRevoke(ns, alarmId, first.id)) {
            sync.endOpenWrites(JOIN_WITHDRAWN, ns, participationAggregate(alarmId))
            return@transactionWithResult true
        }
        val on = loadConsent(ns, alarmId, userId)?.confirmed ?: Participation(alarmId, userId, false, 0, null)
        check(queueWrite(ns, participationAggregate(alarmId), AlarmWrite(AlarmWrite.Op.PARTICIPATION, alarmId, on.revision, participation = ParticipationUpdate(false,
            on.snoozeMinutes, ActionScope.SELF_DEVICES, ActionScope.SELF_DEVICES, false, false, on.revision)), idempotencyKey, now)) { "duplicate idempotency key $idempotencyKey" }
        true
    }

    /**
     * My settings of the group alarm [alarmId] saved here (FR-010/011): what the server is to have — taking part as chosen last,
     * [snoozeMinutes], the scopes — a participation write on the revision known, the consents as they stand here: off while a
     * revoke waits, on with a provisional grant (FR-025; `consentConfirmed`: the two-step sheet said yes, [grantConsentLocally]). It
     * waits for the alarm's revokes, whose answers move it ([followRevokes]); a change elsewhere meets it as a 409 and wins (D6).
     * A grant no longer on its base is refused here (it never goes on a newer one, [ReconsentCas]). False with nothing to write.
     */
    fun writeMySettings(
        ns: String, alarmId: String, userId: String, snoozeMinutes: Int, dismissScope: ActionScope, snoozeScope: ActionScope, idempotencyKey: String, now: Instant,
        sound: String? = null,
    ): Boolean = db.transactionWithResult {
        val c = (loadConsent(ns, alarmId, userId) ?: LocalConsent(Participation(alarmId, userId, false, 0, null))).let { settleGrant(ns, it) }
        val leaving = optOutPending(ns, alarmId)
        val takingPart = wantedParticipating(ns, alarmId) ?: (c.confirmed.optedIn && !leaving)
        val granted = c.pendingGrant?.types.orEmpty()
        fun on(t: ActionType) = takingPart && (c.allows(t) || t in granted)
        fun scope(t: ActionType, chosen: ActionScope) = if (on(t)) chosen else ActionScope.SELF_DEVICES
        val body = ParticipationUpdate(takingPart, snoozeMinutes, scope(ActionType.DISMISS, dismissScope), scope(ActionType.SNOOZE, snoozeScope), on(ActionType.DISMISS), on(ActionType.SNOOZE),
            c.confirmed.revision, consentConfirmed = takingPart && granted.isNotEmpty(), sound = sound?.takeIf { it != wantedSound(ns, alarmId, userId) })
        val last = wantedParticipation(ns, alarmId)
        val same = if (last != null) last.copy(baseRevision = body.baseRevision) == body else body.says(standing(c, leaving))
        if (same) return@transactionWithResult false
        check(queueWrite(ns, participationAggregate(alarmId), AlarmWrite(AlarmWrite.Op.PARTICIPATION, alarmId, body.baseRevision, participation = body), idempotencyKey, now)) {
            "duplicate idempotency key $idempotencyKey"
        }
        true
    }

    /** Where the server ends up with what is queued anyway: the unsent revokes, a leave. */
    private fun standing(c: LocalConsent, leaving: Boolean) =
        if (leaving) ConsentPolicy.revoke(c.confirmed, ActionType.entries.toSet()).copy(optedIn = false) else ConsentPolicy.revoke(c.confirmed, c.pendingRevoke)

    /** A provisional grant whose revokes were all answered: still on its base it may go; otherwise it is refused now, the server's value adopted. */
    private fun settleGrant(ns: String, c: LocalConsent): LocalConsent {
        if (c.pendingGrant == null || c.pendingRevoke.isNotEmpty()) return c
        val base = c.reconsentBase() as? ReconsentCas.Base.Rejected ?: return c
        return c.rejectGrant(base.server).also { saveConsent(ns, it) }
    }

    /** What this member last chose for [alarmId] by a write still open: its latest row, unless a leave came after it. Null with none. */
    fun wantedParticipation(ns: String, alarmId: String): ParticipationUpdate? {
        val last = sync.selectOpenWrites(ns, participationAggregate(alarmId)).executeAsList().lastOrNull() ?: return null
        if (sync.selectOpenOptOut(ns, alarmId).executeAsOneOrNull()?.let { it.id > last.id } == true) return null
        return decodeWrite(last.payload).participation
    }

    /** Whether this member last chose to take part in [alarmId] by a write still open; null with none open. */
    fun wantedParticipating(ns: String, alarmId: String): Boolean? = wantedParticipation(ns, alarmId)?.optedIn

    /** The snooze length this device last chose for [alarmId]: its latest write still open, else the confirmed one. */
    fun wantedSnoozeMinutes(ns: String, alarmId: String, userId: String): Int? =
        sync.selectOpenWrites(ns, participationAggregate(alarmId)).executeAsList().lastOrNull()?.let { decodeWrite(it.payload).participation?.snoozeMinutes }
            ?: loadConsent(ns, alarmId, userId)?.confirmed?.snoozeMinutes

    /** The sound this member last chose for [alarmId]: the latest write still open that sets one, else the confirmed one; null with neither. */
    fun wantedSound(ns: String, alarmId: String, userId: String): String? =
        sync.selectOpenWrites(ns, participationAggregate(alarmId)).executeAsList().mapNotNull { decodeWrite(it.payload).participation?.sound }.lastOrNull()
            ?: loadConsent(ns, alarmId, userId)?.confirmed?.sound

    /** Whether a write of [alarmId] from here still waits for the server (저장 대기). */
    fun writePending(ns: String, alarmId: String): Boolean = listOf(alarmId, participationAggregate(alarmId), bindingAggregate(alarmId))
        .any { sync.selectOpenWrite(ns, it).executeAsOneOrNull() != null }

    /**
     * The ALARM_WRITE row [outboxId] got its 2xx: [answer] (the alarm after it) is the confirmed definition now and the row ends,
     * in one transaction. Changed here again while it was on its way: what waited goes next on the revision just taken. False when
     * the row is not open any more (a repeat), or is not the request [sentKey] answered. The revision taken is reported at once
     * ([queueSavedReport]; a group draft's too — FR-015 applies it only now).
     */
    fun completeAlarmWrite(ns: String, outboxId: Long, answer: AlarmDefinition, now: Instant, sentKey: String? = null): Boolean = db.transactionWithResult {
        val (row, sent) = openWrite(ns, outboxId, sentKey) ?: return@transactionWithResult false
        require(sent.op != AlarmWrite.Op.PARTICIPATION && sent.op != AlarmWrite.Op.BINDING && (sent.op == AlarmWrite.Op.CREATE || answer.id == sent.alarmId)) {
            "answer for another write"
        }
        sync.markOutboxDone(row.id)
        val waiting = waitingBehind(ns, row)
        val state = defs.selectDefinition(ns, answer.id).executeAsOneOrNull()?.sync_state
        val local = loadRecord(ns, answer.id)?.definition
        takeServer(ns, "write:${row.idempotency_key}", answer)
        queueSavedReport(ns, answer.id, answer.revision, answer.isDeleted, row.idempotency_key, now)
        val answered = answer.takeIf { !it.isDeleted }?.let(::writeContent)
        val group = draft(ns, sent.alarmId)?.takeIf { it.scope == AlarmScope.GROUP }
        if (group != null) {
            // A group's draft (FR-015: never applied here): taken, it goes — unless it was edited again on its way, then that goes
            // next on the revision just taken (a new alarm's draft now under the server's ID).
            defs.deleteDraft(ns, sent.alarmId)
            val edited = draftContent(group.draft).takeIf { waiting != null && answered != null && it != answered }
            if (edited != null) {
                saveDraft(ns, DraftPolicy.resolved(group.copy(alarmId = answer.id), answer, group.draft, waiting!!.idempotency_key, Instant.fromEpochMilliseconds(row.created_at_ms)))
                follow(waiting, AlarmWrite(AlarmWrite.Op.UPDATE, answer.id, answer.revision, edited, answered), answer.id)
            } else waiting?.let { follow(it, null) }
        } else if (waiting != null) {
            val next = decodeWrite(waiting.payload)
            if (answered == null || (next.op != AlarmWrite.Op.DELETE && next.content == answered)) follow(waiting, null) // the server has it
            else {
                if (state == SyncState.LOCAL_PENDING.name && local != null) saveDefinition(ns, local.copy(revision = answer.revision), SyncState.LOCAL_PENDING, answer.revision)
                follow(waiting, next.copy(baseRevision = answer.revision, base = answered, baseScheduleVersion = answer.scheduleVersion))
            }
        }
        true
    }

    /** A participation write's 2xx: [answer] is taken like any server participation and the row ends; a later choice goes on it. */
    fun completeParticipationWrite(ns: String, outboxId: Long, answer: Participation, sentKey: String? = null): Boolean = db.transactionWithResult {
        val (row, sent) = openWrite(ns, outboxId, sentKey) ?: return@transactionWithResult false
        require(sent.op == AlarmWrite.Op.PARTICIPATION && answer.alarmId == sent.alarmId) { "answer for another write" }
        sync.markOutboxDone(row.id)
        takeOwnAnswer(ns, sent.participation!!, answer)
        val leave = sync.selectOpenOptOut(ns, answer.alarmId).executeAsOneOrNull()
        // What waited behind a leave queued since goes on that leave's answer ([followLeave]).
        waitingBehind(ns, row)?.takeIf { leave == null || leave.id > it.id }?.let { w ->
            val next = decodeWrite(w.payload)
            val wanted = next.participation!!
            follow(w, if (wanted.says(answer)) null else next.copy(baseRevision = answer.revision, participation = wanted.copy(baseRevision = answer.revision)))
        }
        true
    }

    /**
     * The answer to my own write [sent]: the confirmed value if newer. A grant it carried ends with it ([LocalConsent.acceptGrant]);
     * one made since waits in what is queued behind, on this answer. A leave queued since moves past it ([followOwnWrite]).
     */
    private fun takeOwnAnswer(ns: String, sent: ParticipationUpdate, answer: Participation) {
        val local = loadConsent(ns, answer.alarmId, answer.userId) ?: return applyServerConsent(ns, answer).let {}
        val grant = local.pendingGrant
        val carried = grant?.types.orEmpty().filter { sent.consentConfirmed && sent.allows(it) }.toSet()
        val next = when {
            carried.isEmpty() -> local.applyServer(answer).first
            else -> local.copy(pendingGrant = grant!!.copy(types = carried)).acceptGrant(answer).let { taken ->
                val later = grant.types - carried
                if (later.isEmpty()) taken
                else taken.copy(pendingGrant = PendingGrant(later, taken.confirmed.revision, ActionType.entries.filter { taken.confirmed.allows(it) }.toSet(), emptySet()))
            }
        }
        saveConsent(ns, next.copy(unmet = next.unmet.filterNot { next.confirmed.allows(it) }.toSet())) // a consent on is no longer refused
        if (next.confirmed.revision > local.confirmed.revision) followOwnWrite(ns, local.confirmed, next.confirmed)
    }

    /** Whether the server's [p] already is what this write asks for, whatever its base. */
    private fun ParticipationUpdate.says(p: Participation) = optedIn == p.optedIn && snoozeMinutes == p.snoozeMinutes && dismissScope == p.dismissScope &&
        snoozeScope == p.snoozeScope && allowRemoteDismiss == p.allowRemoteDismiss && allowRemoteSnooze == p.allowRemoteSnooze && (sound == null || sound == p.sound)

    /**
     * The ALARM_WRITE row [outboxId] was refused for good ([outcome] of the shared draft rules: [DraftPolicy.Outcome.Conflict] or
     * [DraftPolicy.Outcome.Rejected]; [latest]: the alarm as the server has it, from a 409's body; [currentRevision]: the 409's
     * current revision; [status]: the answer's HTTP status). A changed definition in conflict becomes a draft to compare (base,
     * mine — the latest change made here —, latest: REVISION_CONFLICT) and the latest rings here meanwhile; refused otherwise it is
     * a draft with the reason (보내지 못했어요), and refused by policy or for the right (422, 403) the alarm here goes back to what
     * the write started from (A3). A personal alarm deleted on the server (410, 404) is deleted here too. A deletion in conflict
     * wins: sent again on the latest revision. A participation write gives way to the server's (D6). This device's binding in
     * conflict goes again, as the switch is now, on the current revision — whatever it is (an install from before v12 knew none:
     * base 0; after the server's restore it may be lower); refused (422 PARTICIPATION_REQUIRED, 403) the switch goes back to
     * what it was. What waited behind the row goes with it. False when the row is not open (or not the request [sentKey]
     * answered), or for an outcome that is not final.
     */
    fun refuseAlarmWrite(
        ns: String, outboxId: Long, outcome: DraftPolicy.Outcome, latest: AlarmDefinition?, latestParticipation: Participation?, now: Instant,
        currentRevision: Long? = null, sentKey: String? = null, status: Int? = null, userId: String? = null,
    ): Boolean = db.transactionWithResult {
        if (outcome !is DraftPolicy.Outcome.Rejected && outcome != DraftPolicy.Outcome.Conflict) return@transactionWithResult false
        val (row, sent) = openWrite(ns, outboxId, sentKey) ?: return@transactionWithResult false
        val code = (outcome as? DraftPolicy.Outcome.Rejected)?.code ?: REVISION_CONFLICT
        val waiting = waitingBehind(ns, row)
        val wanted = waiting?.let { decodeWrite(it.payload) } ?: sent
        val again = { base: Long ->
            waiting?.let { sync.markOutboxDone(it.id) } // merged into the row sent again
            sync.rebaseOutbox(encodeWrite(wanted.copy(baseRevision = base)), "${row.idempotency_key.substringBefore(":r")}:r$base", row.id)
        }
        when {
            sent.op == AlarmWrite.Op.PARTICIPATION -> {
                val server = latestParticipation?.takeIf { it.alarmId == sent.alarmId }
                // A grant it carried is refused with it: the server's value adopted, 재동의 미반영 until the next save (never sent again on a newer base).
                val local = (server?.userId ?: userId)?.let { loadConsent(ns, sent.alarmId, it) }
                val refusedGrant = local?.pendingGrant != null && (sent.participation!!.consentConfirmed || wanted.participation?.consentConfirmed == true)
                when {
                    refusedGrant && server != null -> rejectConsentGrant(ns, server)
                    refusedGrant -> saveConsent(ns, local!!.rejectGrant(local.confirmed))
                    else -> server?.let { applyServerConsent(ns, it) }
                }
                // A join changes only whether this member takes part, so a revision that moved (the web's change) does not undo it: that
                // alone goes again on the server's value. What it asked of consents does not (ReconsentCas: never on a newer base), it
                // is asked for again. My settings changed while joined give way to the server's, left elsewhere too (D6).
                val rejoin = wanted.takeIf { it.join && outcome == DraftPolicy.Outcome.Conflict && server != null && !server.optedIn && server.revision != sent.baseRevision }
                if (rejoin == null) sync.endOpenWrites(code, ns, row.aggregate_id) // a later choice was made on the same base: it gives way too
                else {
                    waiting?.let { sync.markOutboxDone(it.id) }
                    sync.rebaseOutbox(encodeWrite(bareJoin(rejoin, server!!)), "${row.idempotency_key.substringBefore(":r")}:r${server.revision}", row.id)
                }
                if (wanted.join) (server?.userId ?: userId)?.let { askAgain(ns, sent.alarmId, it, wanted.participation!!) }
            }
            sent.op == AlarmWrite.Op.BINDING -> {
                val current = currentRevision?.takeIf { outcome == DraftPolicy.Outcome.Conflict && it != sent.baseRevision }
                if (current != null) { takeBindingRevision(ns, sent.alarmId, current, now, restored = true); again(current) }
                else {
                    sync.endOpenWrites(code, ns, row.aggregate_id)
                    if (status in PUT_BACK) sent.baseEnabled?.let { switchBack(ns, sent.alarmId, it, now) }
                }
            }
            wanted.op == AlarmWrite.Op.DELETE && outcome == DraftPolicy.Outcome.Conflict && latest != null && !latest.isDeleted -> again(latest.revision)
            status in GONE && defs.selectDefinition(ns, sent.alarmId).executeAsOneOrNull()?.scope == AlarmScope.PERSONAL.name -> {
                // Deleted on the server (or not this account's to see): deleted here, at a revision above the one known — the
                // server's own tombstone, when it comes, changes nothing more.
                sync.endOpenWrites(code, ns, row.aggregate_id)
                val known = loadRecord(ns, sent.alarmId)!!.revision
                applyAlarmDelete(ns, "refused:${row.idempotency_key}", sent.alarmId, known + 1, now)
                defs.confirmDefinition(loadRecord(ns, sent.alarmId)!!.revision, ns, sent.alarmId)
            }
            else -> {
                sync.endOpenWrites(code, ns, row.aggregate_id)
                val definition = defs.selectDefinition(ns, sent.alarmId).executeAsOneOrNull()
                val mine = loadRecord(ns, sent.alarmId)?.definition?.takeIf { definition?.sync_state == SyncState.LOCAL_PENDING.name && !it.isDeleted }
                    ?.let(::writeContent) ?: draft(ns, sent.alarmId)?.draft?.let(::draftContent) ?: wanted.content ?: sent.content
                if (mine != null && wanted.op != AlarmWrite.Op.DELETE) {
                    val base = sent.base ?: latest?.let(::writeContent) ?: mine
                    // Its key is the request that carries this content (what waited, never sent, when there was one).
                    saveDraft(ns, DefinitionDraft(sent.alarmId, if (sent.groupId != null || definition?.scope == AlarmScope.GROUP.name) AlarmScope.GROUP else AlarmScope.PERSONAL,
                        sent.groupId ?: definition?.group_id, sent.baseRevision, base.takeIf { sent.baseRevision > 0 }?.toDraft(), mine.toDraft(),
                        DraftPolicy.Status.REJECTED, code, (waiting ?: row).idempotency_key, Instant.fromEpochMilliseconds(row.created_at_ms), now))
                }
                if (latest != null) takeServer(ns, "refused:${row.idempotency_key}", latest)
                else if (status in PUT_BACK && definition?.sync_state == SyncState.LOCAL_PENDING.name) revertToBase(ns, sent, "refused:${row.idempotency_key}")
            }
        }
        true
    }

    /** [join] on the server's value [server], which has this member out: only taking part, the consents off and the scopes mine. */
    private fun bareJoin(join: AlarmWrite, server: Participation) = join.copy(baseRevision = server.revision,
        participation = ParticipationUpdate(true, server.snoozeMinutes, ActionScope.SELF_DEVICES, ActionScope.SELF_DEVICES, false, false, server.revision))

    /** The consents [asked] of [alarmId] took the two-step sheet's yes for and the server did not take: 재동의 미반영, until an explicit save. */
    private fun askAgain(ns: String, alarmId: String, userId: String, asked: ParticipationUpdate) {
        if (!asked.consentConfirmed) return
        val c = loadConsent(ns, alarmId, userId) ?: return
        val missing = ActionType.entries.filter { asked.allows(it) && !c.confirmed.allows(it) }
        if (missing.isNotEmpty()) saveConsent(ns, c.copy(unmet = c.unmet + missing))
    }

    /** The open ALARM_WRITE row [outboxId] and what it carries; null when it is not open, or not the request [sentKey] answered. */
    private fun openWrite(ns: String, outboxId: Long, sentKey: String? = null): Pair<Outbox, AlarmWrite>? {
        val row = sync.selectOutboxById(outboxId).executeAsOneOrNull() ?: return null
        require(row.owner_ns == ns && row.kind == OutboxKind.ALARM_WRITE.name) { "outbox row $outboxId is not an ALARM_WRITE of $ns" }
        if (row.status != PENDING || (sentKey != null && sentKey != row.idempotency_key)) return null
        return row to decodeWrite(row.payload)
    }

    /**
     * [write] queued for [aggregate]: first, or in the one row waiting behind the open one — that one is never changed, it may be
     * on its way. A participation write without a sound (keep it) that replaces a waiting one keeps the sound that one carried:
     * never sent, it is still the last choice (callers compare with [wantedSound], which reads it). False when [idempotencyKey]
     * was used already.
     */
    private fun queueWrite(ns: String, aggregate: String, write: AlarmWrite, idempotencyKey: String, now: Instant): Boolean {
        val waiting = sync.selectOpenWrites(ns, aggregate).executeAsList().drop(1).lastOrNull()
        if (waiting != null) {
            val kept = write.participation?.takeIf { it.sound == null }?.let { p ->
                decodeWrite(waiting.payload).participation?.sound?.let { write.copy(participation = p.copy(sound = it)) }
            } ?: write
            return sync.rebaseOutbox(encodeWrite(kept), idempotencyKey, waiting.id).value == 1L
        }
        return sync.insertOutbox(ns, idempotencyKey, OutboxKind.ALARM_WRITE.name, aggregate, encodeWrite(write), now.toEpochMilliseconds(), now.toEpochMilliseconds()).value == 1L
    }

    /** The write that waited behind [answered] (never sent), if any. */
    private fun waitingBehind(ns: String, answered: Outbox): Outbox? =
        sync.selectOpenWrites(ns, answered.aggregate_id).executeAsList().firstOrNull { it.id > answered.id }

    /** What waited goes as [next] (under [aggregate]); null: it ends, the server has what it says. */
    private fun follow(waiting: Outbox, next: AlarmWrite?, aggregate: String = waiting.aggregate_id) {
        if (next == null) sync.markOutboxDone(waiting.id) else sync.followOutbox(aggregate, encodeWrite(next), waiting.id)
    }

    /** This device's switch of [alarmId] back to [enabled] (its binding refused for good); how it rings stays. */
    private fun switchBack(ns: String, alarmId: String, enabled: Boolean, now: Instant) {
        device.selectDeviceSetting(ns, alarmId).executeAsOneOrNull()?.let {
            device.upsertDeviceSetting(it.copy(enabled = if (enabled) 1 else 0, updated_at_ms = now.toEpochMilliseconds()))
        }
    }

    /**
     * A change of a personal alarm refused for good without the latest in the answer (A3): it does not ring here — the alarm goes
     * back to what the write started from, its [AlarmWrite.base] at its [AlarmWrite.baseRevision] and the version that is here (the
     * one the write names, else the latest with that rule); the versions the change made go.
     */
    private fun revertToBase(ns: String, sent: AlarmWrite, eventId: String) {
        val base = sent.base ?: return
        val record = loadRecord(ns, sent.alarmId) ?: return
        val definition = record.definition ?: return
        val rule = base.toDraft().rule
        val version = record.versions.firstOrNull { it.version == sent.baseScheduleVersion && it.rule == rule } ?: record.versions.lastOrNull { it.rule == rule } ?: return
        takeServer(ns, eventId, definition.copy(title = base.title, revision = sent.baseRevision, schedule = version, deletedAt = null))
    }

    /** The server's definition of an alarm becomes the confirmed one here (newer only; a deletion's answer confirms the tombstone). */
    private fun takeServer(ns: String, eventId: String, server: AlarmDefinition) {
        if (server.isDeleted) {
            applyAlarmDelete(ns, eventId, server.id, server.revision, server.deletedAt!!)
            defs.confirmDefinition(server.revision, ns, server.id)
            return
        }
        val record = loadRecord(ns, server.id)
        if (record != null && server.revision <= record.revision && defs.selectDefinition(ns, server.id).executeAsOneOrNull()?.sync_state == SyncState.CONFIRMED.name) return
        val versions = (record?.versions.orEmpty().filter { it.version < server.scheduleVersion } + server.schedule)
        saveRecord(ns, AlarmRecord(server.id, server, versions, server.revision, null, record?.seen ?: SeenEvents()), SyncState.CONFIRMED, null)
        adoptServerVersions(ns, server, emptyList()) // its current version is the server's as it says it
    }

    private fun writeOf(definition: AlarmDefinition, baseRevision: Long, base: AlarmWrite.Content?, baseVersion: Long?): AlarmWrite =
        if (definition.isDeleted) AlarmWrite(AlarmWrite.Op.DELETE, definition.id, baseRevision, base = base, baseScheduleVersion = baseVersion)
        else AlarmWrite(AlarmWrite.Op.UPDATE, definition.id, baseRevision, writeContent(definition), base, baseScheduleVersion = baseVersion)

    /** The snooze length [minutes] (and the [sound], when not null) on the participation [on] (the rest of it as it is there). */
    private fun snoozeWrite(on: Participation, minutes: Int, sound: String? = null) = AlarmWrite(AlarmWrite.Op.PARTICIPATION, on.alarmId, on.revision,
        participation = ParticipationUpdate(on.optedIn, minutes, on.dismissScope, on.snoozeScope, on.allowRemoteDismiss, on.allowRemoteSnooze, on.revision,
            sound = sound))

    private fun writeContent(d: AlarmDefinition) = d.schedule.rule.let { r ->
        AlarmWrite.Content(d.title, ScheduleRuleDto(r.localTime, r.weekdays.bits, r.zoneId, r.startDate, r.endDate, r.enabled))
    }

    private fun draftContent(d: DraftContent) = AlarmWrite.Content(d.title,
        d.rule.let { r -> ScheduleRuleDto(r.localTime, r.weekdays.bits, r.zoneId, r.startDate, r.endDate, r.enabled) })
    private fun writeContent(d: DraftContent) = draftContent(d)

    private fun AlarmWrite.Content.toDraft() = DraftContent(title, ScheduleRule(schedule.localTime, WeekdaySet(schedule.weekdays), schedule.zoneId,
        schedule.startDate, schedule.endDate, schedule.enabled))

    private fun encodeWrite(w: AlarmWrite) = ProtocolJson.strict.encodeToString(AlarmWrite.serializer(), w)
    private fun decodeWrite(payload: String) = ProtocolJson.tolerant.decodeFromString(AlarmWrite.serializer(), payload)

    // ---------------- group schedule drafts (I3-5, FR-015: 그룹 정의는 초안으로만) ----------------

    /**
     * A group schedule change kept on this device ([draft], the shared DraftPolicy: base and key kept on re-edit): never applied
     * here — the confirmed schedule keeps ringing — and an ALARM_WRITE row carries it (CREATE for a new alarm under its
     * placeholder ID, UPDATE on the draft's base), behind a write still open for it ([queueWrite]; what waited goes after its
     * answer, [completeAlarmWrite]). False when its key was used already.
     */
    fun queueGroupDraft(ns: String, draft: DefinitionDraft, now: Instant): Boolean = db.transactionWithResult {
        require(draft.scope == AlarmScope.GROUP) { "a group's draft" }
        saveDraft(ns, draft)
        queueWrite(ns, draft.alarmId, if (draft.isNew) AlarmWrite(AlarmWrite.Op.CREATE, draft.alarmId, 0, draftContent(draft.draft), groupId = draft.groupId)
            else AlarmWrite(AlarmWrite.Op.UPDATE, draft.alarmId, draft.baseRevision, draftContent(draft.draft), draftContent(draft.base!!)), draft.idempotencyKey, now)
    }

    /** 초안 버리기: the kept draft of [alarmId] goes with its unsent write; the confirmed schedule stays. False when there was none. */
    fun dropDraft(ns: String, alarmId: String): Boolean = db.transactionWithResult {
        val had = draft(ns, alarmId) != null
        defs.deleteDraft(ns, alarmId)
        sync.endOpenWrites(DRAFT_DROPPED, ns, alarmId)
        had
    }

    /**
     * A change that met a newer one on the server (a 409 answered at once, not through the outbox): kept as the comparison's draft
     * ([draft], REVISION_CONFLICT) and the latest ([latest], from the 409's body) taken, so it rings meanwhile.
     */
    fun keepConflict(ns: String, draft: DefinitionDraft, latest: AlarmDefinition?) = db.transaction {
        require(draft.rejectCode == REVISION_CONFLICT) { "a comparison's draft" }
        sync.endOpenWrites(REVISION_CONFLICT, ns, draft.alarmId)
        saveDraft(ns, draft)
        latest?.let { takeServer(ns, "conflict:${draft.idempotencyKey}", it) }
    }

    /** The alarms whose change met a newer one on the server: their comparison waits (비교 필요). */
    fun conflicted(ns: String): Set<String> = drafts(ns).filter { it.rejectCode == REVISION_CONFLICT }.map { it.alarmId }.toSet()

    /**
     * ROLE_CHANGED (G10): this user may edit [groupId]'s schedule again — its drafts refused for the role are sent again
     * unchanged, on their base and with their key (DraftPolicy.retry). A draft whose content is not what its key's request
     * carried (edited again meanwhile) goes as it is now, under a new key — never the old content first (I3-5 review 4).
     * Returns how many.
     */
    fun retryRefusedDrafts(ns: String, groupId: String, now: Instant): Int = db.transactionWithResult {
        drafts(ns).filter { it.groupId == groupId && it.status == DraftPolicy.Status.REJECTED && it.rejectCode in ROLE_REFUSALS }.count { d ->
            val retried = DraftPolicy.retry(d, now)
            val sent = sync.selectOutboxByKey(d.idempotencyKey).executeAsOneOrNull()?.takeIf { it.kind == OutboxKind.ALARM_WRITE.name && it.status == "DEAD" }
            if (sent != null && runCatching { decodeWrite(sent.payload).content }.getOrNull() == draftContent(d.draft)) {
                saveDraft(ns, retried)
                sync.reviveOutbox(d.idempotencyKey)
            } else {
                queueGroupDraft(ns, retried.copy(idempotencyKey = "${d.idempotencyKey.substringBefore(":e")}:e${now.toEpochMilliseconds()}"), now)
            }
            true
        }
    }

    // ---------------- alarms made before sign-in, moved to the account (I3-5, FR-003) ----------------

    /**
     * Moving [alarms] (this install's, made before sign-in) to the account's namespace [accountNs]: one IMPORT row, `POST /imports`
     * with [importId] as its key. The alarms ring here as before until the server answered (FR-003: ownership moves after it).
     */
    fun queueImport(accountNs: String, importId: String, alarms: List<ImportAlarm>, now: Instant): Boolean {
        if (alarms.isEmpty()) return false
        val body = ProtocolJson.strict.encodeToString(ImportRequest.serializer(), ImportRequest(importId, alarms))
        return sync.insertOutbox(accountNs, importId, OutboxKind.IMPORT.name, importId, body, now.toEpochMilliseconds(), now.toEpochMilliseconds()).value == 1L
    }

    /** What the open imports of [accountNs] are moving: each local alarm's content as it was sent. */
    fun importing(accountNs: String): Map<String, ImportAlarm> = sync.selectOpenImports(accountNs).executeAsList()
        .flatMap { row -> runCatching { ProtocolJson.tolerant.decodeFromString(ImportRequest.serializer(), row.payload).alarms }.getOrDefault(emptyList()) }
        .associateBy { it.localAlarmId }

    /** The open import [outboxId] of [accountNs] as it was sent, null when it is not open any more (a repeat). */
    fun openImport(accountNs: String, outboxId: Long): ImportRequest? {
        val row = sync.selectOutboxById(outboxId).executeAsOneOrNull() ?: return null
        require(row.owner_ns == accountNs && row.kind == OutboxKind.IMPORT.name) { "outbox row $outboxId is not an IMPORT of $accountNs" }
        if (row.status != PENDING) return null
        return ProtocolJson.tolerant.decodeFromString(ImportRequest.serializer(), row.payload)
    }

    /**
     * The import kept the local alarm's ID ([alarmId]): its rows move from this install's namespace [from] (its local owner
     * [fromUser]) to the account's [to] ([toUser]) in one transaction — its definition (the account's now, at the server's
     * [revision], confirmed), versions, occurrences with their member states, journal, effects, marks and seen events,
     * reservations, device setting and its participation copy. Its occurrence IDs stay and one namespace holds them, never
     * both (the same IDs in two namespaces would be found in the wrong one). False when the account already holds the alarm — or
     * its tombstone, deleted on the server before the import's answer came ([tombstoned]) — or the local one is not here.
     */
    fun moveAlarm(from: String, fromUser: String, to: String, toUser: String, alarmId: String, revision: Long, now: Instant? = null): Boolean = db.transactionWithResult {
        if (defs.selectDefinition(from, alarmId).executeAsOneOrNull() == null) return@transactionWithResult false
        if (defs.selectDefinition(to, alarmId).executeAsOneOrNull() != null || defs.selectRevisionMark(to, KIND_ALARM, alarmId).executeAsOneOrNull() != null ||
            occ.selectOccurrencesForAlarm(to, alarmId).executeAsList().isNotEmpty()) {
            return@transactionWithResult false
        }
        // What hangs on the occurrences first: they are found in [from] until they move.
        device.moveReservations(to = to, from = from, alarmId = alarmId)
        mem.moveMembers(to = to, toUser = toUser, from = from, fromUser = fromUser, alarmId = alarmId)
        mem.moveJournal(to = to, toUser = toUser, from = from, fromUser = fromUser, alarmId = alarmId)
        mem.moveEffects(to = to, toUser = toUser, from = from, fromUser = fromUser, alarmId = alarmId)
        mem.moveMarks(to = to, toUser = toUser, from = from, fromUser = fromUser, alarmId = alarmId)
        mem.moveMemberSeen(to = to, toUser = toUser, from = from, fromUser = fromUser, alarmId = alarmId)
        mem.moveAlarmSeen(to = to, from = from, alarmId = alarmId)
        occ.moveOccurrences(to = to, from = from, alarmId = alarmId)
        defs.moveDefinition(to = to, toUser = toUser, revision = revision, from = from, alarmId = alarmId)
        defs.moveVersions(to = to, from = from, alarmId = alarmId)
        defs.moveRevisionMark(to = to, revision = revision, from = from, alarmId = alarmId)
        defs.moveDraft(to = to, from = from, alarmId = alarmId)
        moveDeviceSettingMerged(from, to, alarmId)
        moveConsentMerged(from, fromUser, to, toUser, alarmId, now)
        true
    }

    /**
     * This device's setting of [alarmId] to [to]. The account may hold one already: the server's binding of this device came before
     * the alarm did (a ParticipationChanged with ringsHere ahead of the AlarmUpserted, takeBindingRevision made a default row) —
     * then one row stays, with the user's choices from here (ringing mode, receive switch, this phone's own sound) and the binding
     * revision the server gave (vibrate-fix: the plain UPDATE broke the import on the primary key).
     */
    private fun moveDeviceSettingMerged(from: String, to: String, alarmId: String) {
        val mine = device.selectDeviceSetting(from, alarmId).executeAsOneOrNull() ?: return
        val there = device.selectDeviceSetting(to, alarmId).executeAsOneOrNull()
        if (there == null) {
            device.moveDeviceSetting(to = to, from = from, alarmId = alarmId)
            return
        }
        device.upsertDeviceSetting(mine.copy(owner_ns = to, binding_revision = there.binding_revision ?: mine.binding_revision,
            updated_at_ms = maxOf(mine.updated_at_ms, there.updated_at_ms)))
        device.deleteDeviceSetting(from, alarmId)
    }

    /**
     * The participation copy of [alarmId] to [to] / [toUser]. The account may hold the server's already (it came before the alarm):
     * that one stays — a confirmed copy never moves back — and the user's choices made here before sign-in that it does not have
     * (snooze length, sound) go to the server as a participation write on its revision, when [now] says when. The local copy ends.
     */
    private fun moveConsentMerged(from: String, fromUser: String, to: String, toUser: String, alarmId: String, now: Instant?) {
        val mine = sync.selectConsent(from, alarmId, fromUser).executeAsOneOrNull() ?: return
        val there = sync.selectConsent(to, alarmId, toUser).executeAsOneOrNull()
        if (there == null) {
            sync.moveConsent(to = to, toUser = toUser, from = from, alarmId = alarmId, fromUser = fromUser)
            return
        }
        sync.deleteConsent(from, alarmId)
        val minutes = mine.snooze_minutes.toInt()
        val sound = mine.sound.takeIf { it != there.sound }
        if (now != null && (minutes != there.snooze_minutes.toInt() || sound != null) && minutes in Participation.SNOOZE_MINUTES) {
            writePreferences(to, alarmId, toUser, minutes, sound, "moved-prefs:$alarmId:${there.revision}", now)
        }
    }

    /** Whether [ns] holds [alarmId]'s tombstone (deleted, the definition there or not). */
    fun tombstoned(ns: String, alarmId: String): Boolean = defs.selectRevisionMark(ns, KIND_ALARM, alarmId).executeAsOneOrNull()?.tombstoned == 1L

    /** The import [outboxId]'s answer was applied: the row ends. */
    fun completeImport(accountNs: String, outboxId: Long): Boolean = db.transactionWithResult {
        openImport(accountNs, outboxId) ?: return@transactionWithResult false
        sync.markOutboxDone(outboxId)
        true
    }

    /** [definition]'s content as a write carries it. */
    fun contentOf(definition: AlarmDefinition): AlarmWrite.Content = writeContent(definition)

    // ---------------- member state ----------------

    fun loadMember(ns: String, occurrenceId: String, userId: String): MemberOccurrence? {
        val row = mem.selectMember(ns, occurrenceId, userId).executeAsOneOrNull() ?: return null
        return MemberOccurrence(
            occurrenceId = occurrenceId,
            userId = userId,
            plannedAt = instant(row.planned_at_ms),
            membershipEpoch = row.membership_epoch,
            confirmed = OwnState(OwnKind.valueOf(row.kind), row.snooze_until_ms?.let(::instant), row.own_snooze_count.toInt(),
                row.remote_snooze_count.toInt(), row.revision, row.action_at_ms?.let(::instant), row.last_action_id),
            confirmedSeq = row.confirmed_seq,
            confirmedLearnedAt = row.confirmed_learned_at_ms?.let(::instant),
            journal = mem.selectJournal(ns, occurrenceId, userId).executeAsList().map {
                JournalEntry(it.action_id, ActionType.valueOf(it.type), ActionScope.valueOf(it.scope), instant(it.at_ms),
                    it.snooze_until_ms?.let(::instant), it.base_revision, JournalStatus.valueOf(it.status), it.seq)
            },
            effects = mem.selectEffects(ns, occurrenceId, userId).executeAsList().map {
                EffectRecord(it.effect_id, it.type?.let(ActionType::valueOf), it.applied == 1L, it.rejection?.let(EffectRejection::valueOf),
                    it.revoked == 1L, it.snooze_until_ms?.let(::instant), it.snooze_count?.toInt(), it.remote_snooze_count?.toInt(), it.seq, instant(it.learned_at_ms))
            },
            marks = mem.selectMarks(ns, occurrenceId, userId).executeAsList().map {
                when (it.kind) {
                    "RING" -> Mark.Ring(it.cycle_id!!, instant(it.at_ms), it.seq)
                    "DISMISSED_HERE" -> Mark.DismissedHere(instant(it.at_ms), it.seq)
                    else -> Mark.Miss(instant(it.at_ms), it.seq)
                }
            },
            seq = row.seq,
            seen = SeenEvents(mem.selectSeen(ns, memberScope(occurrenceId, userId)).executeAsList()),
        )
    }

    fun saveMember(ns: String, m: MemberOccurrence) = db.transaction { writeMember(ns, m) }

    private fun writeMember(ns: String, m: MemberOccurrence) {
        val c = m.confirmed
        mem.upsertMember(Member_state(ns, m.occurrenceId, m.userId, m.plannedAt.toEpochMilliseconds(), m.membershipEpoch, c.kind.name,
            c.snoozeUntil?.toEpochMilliseconds(), c.ownSnoozeCount.toLong(), c.remoteSnoozeCount.toLong(), c.revision,
            c.actionAt?.toEpochMilliseconds(), c.lastActionId, m.confirmedSeq, m.confirmedLearnedAt?.toEpochMilliseconds(), m.seq))
        m.journal.forEach { j ->
            mem.upsertJournal(Action_journal(ns, j.actionId, m.occurrenceId, m.userId, j.type.name, j.scope.name, j.at.toEpochMilliseconds(),
                j.snoozeUntil?.toEpochMilliseconds(), j.baseRevision, j.status.name, j.seq))
        }
        m.effects.forEach { e ->
            mem.upsertEffect(Effect_application(ns, e.effectId, m.occurrenceId, m.userId, e.type?.name, if (e.applied) 1 else 0, e.rejection?.name,
                if (e.revoked) 1 else 0, e.snoozeUntil?.toEpochMilliseconds(), e.snoozeCount?.toLong(), e.remoteSnoozeCount?.toLong(), e.seq, e.learnedAt.toEpochMilliseconds()))
        }
        m.marks.forEach { k ->
            when (k) {
                is Mark.Ring -> mem.insertMark(Execution_mark(ns, m.occurrenceId, m.userId, k.seq, "RING", k.cycleId, k.at.toEpochMilliseconds()))
                is Mark.Miss -> mem.insertMark(Execution_mark(ns, m.occurrenceId, m.userId, k.seq, "MISS", null, k.at.toEpochMilliseconds()))
                is Mark.DismissedHere -> mem.insertMark(Execution_mark(ns, m.occurrenceId, m.userId, k.seq, "DISMISSED_HERE", null, k.at.toEpochMilliseconds()))
            }
        }
        saveSeen(ns, memberScope(m.occurrenceId, m.userId), m.seen)
    }

    /** Load (or start from [initial]) → shared reducer → persist in one transaction. */
    fun reduceMember(ns: String, initial: MemberOccurrence, event: MemberEvent): MemberReducer.Reduced = db.transactionWithResult {
        val current = loadMember(ns, initial.occurrenceId, initial.userId) ?: initial
        MemberReducer.reduce(current, event).also { if (it.state != current) writeMember(ns, it.state) }
    }

    /**
     * The user's own dismiss/snooze: journal row and outbox row commit together or not at all, before the
     * device stops ringing (PRD 6.4 오프라인 행동: DB 원자 기록 후 즉시 실행). A rejected action writes nothing. [sendAt]: a
     * group action is held until then (PRD 4·6.4 개정 10) — recorded now, sent from then, narrowed by [narrowHeldAction] meanwhile.
     */
    fun recordLocalAction(ns: String, initial: MemberOccurrence, action: MemberEvent.LocalAction, upload: OutboxItem, now: Instant,
                          sendAt: Instant = now): MemberReducer.Reduced =
        db.transactionWithResult {
            val current = loadMember(ns, initial.occurrenceId, initial.userId) ?: initial
            val reduced = MemberReducer.reduce(current, action)
            if (reduced.outcome == Outcome.APPLIED) {
                writeMember(ns, reduced.state)
                val inserted = sync.insertOutbox(ns, upload.idempotencyKey, upload.kind.name, upload.aggregateId, upload.payload,
                    maxOf(sendAt, now).toEpochMilliseconds(), now.toEpochMilliseconds()).value
                check(inserted == 1L) { "duplicate idempotency key ${upload.idempotencyKey}" }
            }
            reduced
        }

    /**
     * 나만 (PRD 4 개정 10): [occurrenceId]'s own action still held before its first send goes to this user's devices only —
     * its outbox body rewritten by [narrowed] and its journal row set to SELF_DEVICES together, and due now (my other devices
     * stop without waiting out the hold). Null when none is held any more (sent, or due: the sender may already hold it), so a
     * group send is never half taken back; call it between the sender's passes (`OutboxSender.betweenPasses`). The action ID.
     */
    fun narrowHeldAction(ns: String, occurrenceId: String, now: Instant, narrowed: (String) -> String): String? = db.transactionWithResult {
        val row = sync.selectHeldActions(ns, occurrenceId, now.toEpochMilliseconds()).executeAsList().maxByOrNull { it.id } ?: return@transactionWithResult null
        sync.narrowHeldAction(narrowed(row.payload), now.toEpochMilliseconds(), row.id)
        mem.narrowJournalScope(ns, row.idempotency_key)
        row.idempotency_key
    }

    // ---------------- occurrences / reconcile ----------------

    fun occurrences(ns: String, alarmId: String): List<Occurrence> = occ.selectOccurrencesForAlarm(ns, alarmId).executeAsList()

    fun occurrence(ns: String, occurrenceId: String): Occurrence? = occ.selectOccurrence(ns, occurrenceId).executeAsOneOrNull()

    /** Rows still armed or ringing (ARMED/SNOOZE_ARMED), across alarms. */
    fun openOccurrences(ns: String): List<Occurrence> = occ.selectOpenOccurrences(ns).executeAsList()

    fun planned(row: Occurrence): PlannedOccurrence = row.toPlanned()

    /**
     * S1-d9 (14.14 "기록이 있으면 따른다"): occurrence [occurrenceId] of [alarmId] as a record kept elsewhere names it — the
     * server's own state of [userId] — written here as its plan has it when no row is here yet, so the [Reconciler] judges it
     * as recorded: the bound ([ScheduleTimeline.ringableFrom]) keeps the plan from making a past one anew. Null when the plan
     * has no such occurrence that is not expired yet (nothing left to follow).
     */
    fun recordedOccurrence(ns: String, alarmId: String, userId: String, occurrenceId: String, now: Instant): PlannedOccurrence? {
        occurrence(ns, occurrenceId)?.let { return it.toPlanned() }
        val timeline = timeline(ns, alarmId, userId) ?: return null
        val o = OccurrencePlanner.plan(timeline, now - RingingContract.OCCURRENCE_EXPIRY, now + 1.milliseconds)
            .firstOrNull { it.id == occurrenceId } ?: return null
        occ.insertOccurrenceIfAbsent(newOccurrence(ns, o, now.toEpochMilliseconds()))
        return o
    }

    private fun newOccurrence(ns: String, o: PlannedOccurrence, nowMs: Long) = Occurrence(ns, o.id, o.alarmId, o.scheduleVersion,
        o.plannedAt.toEpochMilliseconds(), o.localDate.toString(), "ARMED", o.plannedAt.toEpochMilliseconds(), AppliedState.NONE.name, null, null, null, nowMs)

    /**
     * Runs the shared [Reconciler] for one alarm and stores the desired reservation state in the same
     * transaction. MARK_MISSED/TIME_OUT are applied to the member state immediately; cancelled/finalized rows
     * are tombstones that later runs cannot re-arm. Returns the decisions for the platform adapter.
     *
     * [eligible] = false means this device must not ring the alarm now (group alarm not opted in, receive switch off):
     * the rule is ignored. A never-started row without any member state is released (deleted) instead of tombstoned,
     * because opting in again must arm the same deterministic ID; reusing it is safe exactly then, as nothing about it
     * exists yet (no ring, snooze count, response, journal or effect). A row with member state becomes a tombstone.
     * Started occurrences continue here; an explicit local opt-out closes them with [cancelStartedForOptOut].
     * [snoozeClock] carries same-boot monotonic snooze due times (PRD 6.3.9).
     */
    fun reconcileAlarm(
        ns: String, alarmId: String, userId: String, now: Instant, eligible: Boolean = true,
        snoozeClock: Map<String, MonotonicSnooze> = emptyMap(),
    ): List<ReconcileDecision> = db.transactionWithResult {
        val timeline = if (eligible) timeline(ns, alarmId, userId) else null
        val rows = occ.selectOccurrencesForReconcile(ns, alarmId, (now - RECONCILE_LOOKBACK).toEpochMilliseconds()).executeAsList()
        val ledger = rows.map { r ->
            LedgerEntry(r.toPlanned(), r.desired_state == "CANCELLED", r.desired_state == "FINALIZED", loadMember(ns, r.occurrence_id, userId))
        }
        val decisions = Reconciler.reconcile(timeline, ledger, now, snoozeClock = snoozeClock)
        val nowMs = now.toEpochMilliseconds()
        val known = rows.map { it.occurrence_id }.toSet()
        decisions.forEach { d ->
            val o = d.occurrence
            if (d.action == ReconcileAction.NONE && o.id !in known) return@forEach
            occ.insertOccurrenceIfAbsent(newOccurrence(ns, o, nowMs))
            val base = ledger.firstOrNull { it.occurrence.id == o.id }?.member ?: MemberOccurrence(o.id, userId, o.plannedAt, null)
            when (d.action) {
                ReconcileAction.REGISTER, ReconcileAction.LATE_RING, ReconcileAction.RESUME_RING ->
                    occ.setDesired("ARMED", d.at?.toEpochMilliseconds(), null, nowMs, ns, o.id)
                ReconcileAction.REGISTER_SNOOZE -> occ.setDesired("SNOOZE_ARMED", d.at?.toEpochMilliseconds(), null, nowMs, ns, o.id)
                ReconcileAction.CANCEL ->
                    if (!eligible && d.cancelReason == CancelReason.OUT_OF_PLAN && ledger.none { it.occurrence.id == o.id && it.member != null } &&
                        occ.releaseOccurrence(ns, o.id).value == 1L) Unit
                    else occ.setDesired("CANCELLED", null, d.cancelReason?.name, nowMs, ns, o.id)
                ReconcileAction.FINALIZE -> occ.finalizeOccurrence(base.status(now).name, nowMs, ns, o.id)
                ReconcileAction.MARK_MISSED, ReconcileAction.TIME_OUT -> {
                    val event = if (d.action == ReconcileAction.TIME_OUT) MemberEvent.RingTimedOut(base.currentRing!!.cycleId, now) else MemberEvent.RecoveryMissed(now)
                    val reduced = MemberReducer.reduce(base, event)
                    if (reduced.state != base) writeMember(ns, reduced.state)
                    occ.finalizeOccurrence(reduced.state.status(now).name, nowMs, ns, o.id)
                }
                ReconcileAction.NONE -> Unit
            }
        }
        decisions
    }

    /**
     * The user's own local opt-out (receive switch off) also closes this alarm's current ring/snooze on this device
     * (PRD 6.4 마지막 단락), without recording a user dismissal: the row becomes a LOCAL_OPT_OUT tombstone and the member
     * state (ring marks, snooze count) is kept as it was. Returns the closed occurrence IDs.
     */
    fun cancelStartedForOptOut(ns: String, alarmId: String, userId: String, now: Instant): List<String> = db.transactionWithResult {
        occ.selectOpenOccurrences(ns).executeAsList().filter { it.alarm_id == alarmId }.mapNotNull { row ->
            val status = loadMember(ns, row.occurrence_id, userId)?.status(now) ?: return@mapNotNull null
            if (status != MemberStatus.RINGING && status != MemberStatus.SNOOZED) return@mapNotNull null
            occ.setDesired("CANCELLED", null, CANCEL_LOCAL_OPT_OUT, now.toEpochMilliseconds(), ns, row.occurrence_id)
            row.occurrence_id
        }
    }

    /** Record what the OS adapter actually did, after the ledger commit. */
    fun markApplied(ns: String, occurrenceId: String, applied: AppliedState, at: Instant?, now: Instant) {
        occ.setApplied(applied.name, at?.toEpochMilliseconds(), now.toEpochMilliseconds(), ns, occurrenceId)
    }

    fun unapplied(ns: String): List<Occurrence> = occ.selectUnapplied(ns).executeAsList()

    /** OS adapter detail for diagnostics/KPI split; written after the OS call, removed when the reservation is released. */
    fun recordReservation(ns: String, occurrenceId: String, api: ReservationApi, triggerAt: Instant, now: Instant) {
        device.upsertReservation(Os_reservation(ns, occurrenceId, api.name, triggerAt.toEpochMilliseconds(), now.toEpochMilliseconds()))
    }

    fun clearReservation(ns: String, occurrenceId: String) { device.deleteReservation(ns, occurrenceId) }
    fun reservation(ns: String, occurrenceId: String): Os_reservation? = device.selectReservation(ns, occurrenceId).executeAsOneOrNull()
    fun reservations(ns: String): List<Os_reservation> = device.selectReservations(ns).executeAsList()

    // ---------------- device settings ----------------

    /** How this device rings [setting]'s alarm and its receive switch; the binding revision known for it stays. */
    fun saveDeviceSetting(ns: String, setting: DeviceAlarmSetting, now: Instant) = db.transaction {
        val row = device.selectDeviceSetting(ns, setting.alarmId).executeAsOneOrNull()
        device.upsertDeviceSetting(Device_alarm_setting(ns, setting.alarmId, setting.mode.name, if (setting.enabled) 1 else 0, now.toEpochMilliseconds(),
            row?.binding_revision, row?.sound_uri, row?.sound_title, row?.sound_missing ?: 0))
    }

    /**
     * This phone's own sound for [alarmId] (null [uri]: none any more), picked here and checked to open (sound-plan 6). Never goes to
     * the server. The alarm needs its device setting (every alarm this device rings has one); false without.
     */
    fun setDeviceSound(ns: String, alarmId: String, uri: String?, title: String?): Boolean = db.transactionWithResult {
        if (device.selectDeviceSetting(ns, alarmId).executeAsOneOrNull() == null) return@transactionWithResult false
        device.setDeviceSound(uri, title?.takeIf { uri != null }, ns, alarmId)
        true
    }

    /** Whether the last check (or a ring) could open [alarmId]'s own sound; nothing when it has none. */
    fun markDeviceSoundMissing(ns: String, alarmId: String, missing: Boolean) = device.setDeviceSoundMissing(if (missing) 1 else 0, ns, alarmId)

    /** This phone's own sound for [alarmId], null when it has none. */
    fun deviceSound(ns: String, alarmId: String): DeviceSound? = device.selectDeviceSetting(ns, alarmId).executeAsOneOrNull()?.let { r ->
        r.sound_uri?.let { DeviceSound(alarmId, it, r.sound_title, r.sound_missing == 1L) }
    }

    /** Every alarm of [ns] with a sound of this phone's own (for the checks on the way to the front and at reconcile). */
    fun deviceSounds(ns: String): List<DeviceSound> = device.selectDeviceSounds(ns).executeAsList().map {
        DeviceSound(it.alarm_id, it.sound_uri!!, it.sound_title, it.sound_missing == 1L)
    }

    // ---------------- this device's binding of an account alarm (I3-5) ----------------

    /** The server revision of this device's binding of [alarmId] (DeviceAlarmBinding), null when none is known. */
    fun bindingRevision(ns: String, alarmId: String): Long? = device.selectDeviceSetting(ns, alarmId).executeAsOneOrNull()?.binding_revision

    /**
     * This device's binding of [alarmId] as the server says it, at [revision]: taken only when newer than the one known here (an
     * older one — delivered out of order, an older snapshot — changes nothing: false) — or whatever it is when the server was
     * [restored] from a backup (its revisions went back). The switch itself is the caller's to set.
     */
    fun takeBindingRevision(ns: String, alarmId: String, revision: Long, now: Instant, restored: Boolean = false): Boolean = db.transactionWithResult {
        val row = device.selectDeviceSetting(ns, alarmId).executeAsOneOrNull()
        if (!restored && row?.binding_revision != null && revision <= row.binding_revision) return@transactionWithResult false
        if (row == null) device.upsertDeviceSetting(Device_alarm_setting(ns, alarmId, RingingModeSetting.SOUND.name, 1, now.toEpochMilliseconds(), revision, null, null, 0))
        else device.setBindingRevision(revision, ns, alarmId)
        true
    }

    /**
     * This device's receive switch of the account's alarm [alarmId] changed here ([enabled], from [wasEnabled]) — it applies here
     * at once (the engine's) and goes to the server as this device's binding on the revision known (`PUT /devices/{id}/alarm-
     * bindings/{alarmId}`), behind one still open for it ([queueWrite]). Refused for good, the switch goes back to what it was
     * before the first change still open.
     */
    fun writeBinding(ns: String, alarmId: String, deviceId: String, enabled: Boolean, idempotencyKey: String, now: Instant, wasEnabled: Boolean? = null): Boolean =
        db.transactionWithResult {
            val before = sync.selectOpenWrite(ns, bindingAggregate(alarmId)).executeAsOneOrNull()?.let { decodeWrite(it.payload).baseEnabled } ?: wasEnabled
            check(queueWrite(ns, bindingAggregate(alarmId), AlarmWrite(AlarmWrite.Op.BINDING, alarmId, bindingRevision(ns, alarmId) ?: 0, deviceId = deviceId,
                enabled = enabled, baseEnabled = before), idempotencyKey, now)) { "duplicate idempotency key $idempotencyKey" }
            true
        }

    /** The server was restored and has no binding of this device for [alarmId]: none is known here either (the next goes on 0). */
    fun forgetBindingRevision(ns: String, alarmId: String) = device.setBindingRevision(null, ns, alarmId)

    /** Whether this device's binding of [alarmId] is on its way to the server: the switch here is the latest word on it until answered. */
    fun bindingPending(ns: String, alarmId: String): Boolean = sync.selectOpenWrite(ns, bindingAggregate(alarmId)).executeAsOneOrNull() != null

    /**
     * A binding write's 2xx: its [revision] is the one known here now and the row ends; switched again since, that goes on it
     * (switched back, nothing more goes).
     */
    fun completeBindingWrite(ns: String, outboxId: Long, revision: Long, now: Instant, sentKey: String? = null): Boolean = db.transactionWithResult {
        val (row, sent) = openWrite(ns, outboxId, sentKey) ?: return@transactionWithResult false
        require(sent.op == AlarmWrite.Op.BINDING) { "not a binding write" }
        sync.markOutboxDone(row.id)
        takeBindingRevision(ns, sent.alarmId, revision, now)
        waitingBehind(ns, row)?.let { w -> decodeWrite(w.payload).let { next -> follow(w, next.copy(baseRevision = revision).takeIf { next.enabled != sent.enabled }) } }
        true
    }

    fun deviceSetting(ns: String, alarmId: String): DeviceAlarmSetting? = device.selectDeviceSetting(ns, alarmId).executeAsOneOrNull()?.let {
        DeviceAlarmSetting(it.alarm_id, RingingModeSetting.valueOf(it.ringing_mode), it.enabled == 1L)
    }

    /** Direct Boot minimum view: what to re-arm at LOCKED_BOOT_COMPLETED. */
    fun armed(ns: String): List<SelectArmed> = occ.selectArmed(ns).executeAsList()

    // ---------------- consent (one source per fact) ----------------
    //
    // confirmed = consent_state: the newest server value taken (sync, snapshot, event, a revoke's or grant's answer).
    // unsent    = the open CONSENT_REVOKE outbox rows of the alarm (payload type, unreadable = both); never copied anywhere.
    // receiving = confirmed ON and not unsent (LocalConsent.allows / receiver).
    // A revoke row ends only together with its answer (completeConsentRevoke) or as terminal (dead); from then on the confirmed
    // value alone decides, so a revoke can neither outlive the server taking it nor vanish before.

    /**
     * Stores the device copy: the confirmed value, the pending grant, source and badge. [LocalConsent.pendingRevoke] is not
     * stored — it is read back from the outbox — so it must already be queued there ([revokeConsentLocally]). A stale copy is
     * refused rather than written: the confirmed value never moves back (revision or a consent epoch lower than stored).
     */
    fun saveConsent(ns: String, consent: LocalConsent) = db.transaction {
        val p = consent.confirmed
        val queued = queuedConsentRevokes(ns, p.alarmId)
        require(queued.containsAll(consent.pendingRevoke)) { "pending revokes are read from the outbox: ${consent.pendingRevoke - queued} is not queued" }
        sync.selectConsent(ns, p.alarmId, p.userId).executeAsOneOrNull()?.let { s ->
            require(p.revision >= s.revision && p.dismissConsentEpoch >= s.dismiss_consent_epoch && p.snoozeConsentEpoch >= s.snooze_consent_epoch) {
                "stale copy of ${p.alarmId}: the confirmed value never moves back"
            }
        }
        val g = consent.pendingGrant
        fun flag(types: Set<ActionType>?, t: ActionType): Long = if (types != null && t in types) 1 else 0
        sync.upsertConsent(Consent_state(ns, p.alarmId, p.userId, if (p.optedIn) 1 else 0, p.revision, p.membershipEpoch, p.snoozeMinutes.toLong(),
            p.dismissScope.name, p.snoozeScope.name, if (p.allowRemoteDismiss) 1 else 0, if (p.allowRemoteSnooze) 1 else 0,
            p.dismissConsentEpoch, p.snoozeConsentEpoch,
            flag(g?.types, ActionType.DISMISS), flag(g?.types, ActionType.SNOOZE), g?.baseRevision,
            flag(g?.baseAllowed, ActionType.DISMISS), flag(g?.baseAllowed, ActionType.SNOOZE), flag(g?.revokedSince, ActionType.DISMISS),
            flag(g?.revokedSince, ActionType.SNOOZE), consent.source.name, flag(consent.unmet, ActionType.DISMISS), flag(consent.unmet, ActionType.SNOOZE),
            p.optedInAt?.toEpochMilliseconds(), p.sound))
    }

    /** The device copy with its queued revokes, read in one transaction. */
    fun loadConsent(ns: String, alarmId: String, userId: String): LocalConsent? = db.transactionWithResult {
        sync.selectConsent(ns, alarmId, userId).executeAsOneOrNull()?.let { r -> consent(ns, r) }
    }

    private fun consent(ns: String, r: Consent_state): LocalConsent {
        fun types(dismiss: Long, snooze: Long) = buildSet { if (dismiss == 1L) add(ActionType.DISMISS); if (snooze == 1L) add(ActionType.SNOOZE) }
        return LocalConsent(
            Participation(r.alarm_id, r.user_id, r.opted_in == 1L, r.revision, r.membership_epoch, r.snooze_minutes.toInt(), ActionScope.valueOf(r.dismiss_scope),
                ActionScope.valueOf(r.snooze_scope), r.allow_remote_dismiss == 1L, r.allow_remote_snooze == 1L, r.dismiss_consent_epoch, r.snooze_consent_epoch,
                r.opted_in_at_ms?.let(::instant), r.sound.takeIf(AlarmSound::isWellFormed) ?: AlarmSound.DEFAULT),
            queuedConsentRevokes(ns, r.alarm_id),
            r.grant_base_revision?.let { base ->
                PendingGrant(types(r.pending_grant_dismiss, r.pending_grant_snooze), base, types(r.grant_base_allow_dismiss, r.grant_base_allow_snooze),
                    types(r.grant_revoked_dismiss, r.grant_revoked_snooze))
            },
            ConsentSource.valueOf(r.source),
            types(r.unmet_dismiss, r.unmet_snooze),
        )
    }

    /**
     * Offline OFF→ON after the two-step consent (design/final 오프라인 재동의): stored as a pending grant on R0, never trusted for
     * incoming commands; the app sends it as a CAS after the pending revocations ([LocalConsent.reconsentBase]).
     */
    fun grantConsentLocally(ns: String, alarmId: String, userId: String, types: Set<ActionType>): LocalConsent = db.transactionWithResult {
        val current = requireNotNull(loadConsent(ns, alarmId, userId)) { "no participation for $alarmId" }
        current.grantLocally(types).also { saveConsent(ns, it) }
    }

    /**
     * Local revoke: blocks at once and queues the fail-safe server write in the same transaction. The payload is built here, so
     * what blocks is exactly what is sent.
     */
    fun revokeConsentLocally(ns: String, alarmId: String, userId: String, types: Set<ActionType>, idempotencyKey: String, now: Instant): LocalConsent =
        db.transactionWithResult {
            require(types.isNotEmpty()) { "nothing to revoke" }
            val current = requireNotNull(loadConsent(ns, alarmId, userId)) { "no participation for $alarmId" }
            val type = if (types.size == ActionType.entries.size) RevokeType.BOTH else RevokeType.valueOf(types.single().name)
            val payload = ProtocolJson.strict.encodeToString(ConsentRevokeRequest.serializer(), ConsentRevokeRequest(type))
            check(sync.insertOutbox(ns, idempotencyKey, OutboxKind.CONSENT_REVOKE.name, alarmId, payload, now.toEpochMilliseconds(),
                now.toEpochMilliseconds()).value == 1L) { "duplicate idempotency key $idempotencyKey" }
            current.revokeLocally(types).also { saveConsent(ns, it) }
        }

    /** A server value (sync, snapshot, event): taken only if newer ([LocalConsent.applyServer]); the first one creates the copy. */
    fun applyServerConsent(ns: String, server: Participation): Pair<LocalConsent, Outcome> = db.transactionWithResult {
        val before = loadConsent(ns, server.alarmId, server.userId)
        val (next, outcome) = before?.applyServer(server)
            ?: (LocalConsent(server, queuedConsentRevokes(ns, server.alarmId)) to Outcome.APPLIED)
        if (outcome == Outcome.APPLIED) {
            saveConsent(ns, next)
            followRevokes(ns, before?.confirmed, next.confirmed, onlyHeld = true)
            followServer(ns, before?.confirmed, next.confirmed, before?.pendingGrant)
        }
        next to outcome
    }

    /**
     * The revoke row [outboxId] got its 2xx: [answer] (the participation right after the revoke) is offered to the confirmed value
     * ([LocalConsent.revokeSettled]) and the row ends, in one transaction — never one without the other. Without a copy (the
     * answer came before the snapshot after a re-login) the answer becomes it. Only an open row takes its answer (M4 착수 조건 2):
     * a repeat for a row that already ended (an earlier answer, a terminal one) changes nothing and returns the current copy; a
     * row that no longer exists (purged after it ended) changes nothing and returns null.
     */
    fun completeConsentRevoke(ns: String, outboxId: Long, answer: Participation): LocalConsent? = db.transactionWithResult {
        val row = revocationRow(ns, outboxId, RevocationKind.CONSENT_REVOKE) ?: return@transactionWithResult null
        require(answer.alarmId == row.aggregate_id) { "answer for another alarm" }
        if (row.status != PENDING) return@transactionWithResult loadConsent(ns, answer.alarmId, answer.userId)
        val before = loadConsent(ns, answer.alarmId, answer.userId)
        val settled = before?.revokeSettled(revokeTypes(row.payload), answer)
            ?: LocalConsent(answer, source = ConsentSource.LOCAL_REVOKE)
        sync.markOutboxDone(outboxId)
        saveConsent(ns, settled)
        if (settled.confirmed.revision > (before?.confirmed?.revision ?: -1)) followServer(ns, before?.confirmed, settled.confirmed)
        followRevokes(ns, before?.confirmed, settled.confirmed, onlyHeld = false)
        // Its last revoke answered: the grant behind it is judged now (D6: another write in between refuses it, and what was queued with it gives way too).
        val queued = sync.selectOpenWrite(ns, participationAggregate(answer.alarmId)).executeAsOneOrNull() != null
        if (queued && settled.pendingGrant != null && settleGrant(ns, settled).pendingGrant == null) sync.endOpenWrites(REVISION_CONFLICT, ns, participationAggregate(answer.alarmId))
        loadConsent(ns, answer.alarmId, answer.userId)
    }

    /**
     * The server's value went from [before] to [after], or a revoke of mine was answered: my settings still queued keep up. A consent
     * off here stays off in them, a grant only while provisional (a revoke of it: it may already be its answer); nothing left to
     * ask of the server, the row ends. When the change is only revokes (mine, or elsewhere: `revokedOnly`, as a leave moves) they
     * go on its revision, as a new request. A join is left alone: what it carries was chosen after the revokes. [onlyHeld]: from a
     * server value, which comes at any time, only rows held behind a revoke — anything else may be on its way; a revoke's answer
     * comes from the sender, one row at a time, so nothing is.
     */
    private fun followRevokes(ns: String, before: Participation?, after: Participation, onlyHeld: Boolean) {
        val rows = sync.selectOpenWrites(ns, participationAggregate(after.alarmId)).executeAsList()
        if (rows.isEmpty() || !after.optedIn) return
        val c = loadConsent(ns, after.alarmId, after.userId) ?: return
        val leave = sync.selectOpenOptOut(ns, after.alarmId).executeAsOneOrNull()
        val moved = before != null && before.revision != after.revision && revokedOnly(before, after)
        val granted = c.pendingGrant?.types.orEmpty()
        for (row in rows) {
            if ((leave != null && leave.id < row.id) || (onlyHeld && !heldByRevoke(ns, after.alarmId, row.id))) continue
            val write = decodeWrite(row.payload).takeUnless { it.join } ?: continue
            val p = write.participation?.takeIf { it.optedIn } ?: continue
            fun on(t: ActionType) = p.allows(t) && (c.allows(t) || t in granted)
            fun scope(t: ActionType) = if (on(t)) p.scope(t) else ActionScope.SELF_DEVICES
            val base = if (moved && p.baseRevision == before!!.revision) after.revision else p.baseRevision
            val next = p.copy(dismissScope = scope(ActionType.DISMISS), snoozeScope = scope(ActionType.SNOOZE), allowRemoteDismiss = on(ActionType.DISMISS), allowRemoteSnooze = on(ActionType.SNOOZE),
                baseRevision = base, consentConfirmed = p.consentConfirmed && granted.isNotEmpty())
            when {
                next.says(standing(c, leaving = false)) -> {
                    sync.markOutboxDone(row.id)
                    if (next.consentConfirmed) saveConsent(ns, c.copy(pendingGrant = null)) // the server has it: nothing left to wait for
                }
                next != p -> sync.rebaseOutbox(encodeWrite(write.copy(baseRevision = base, participation = next)), "${row.idempotency_key.substringBefore(":r")}:r$base", row.id)
            }
        }
    }

    // ---------------- leaving a group alarm (v9, I3 start condition A4 review M2) ----------------
    //
    // An open OPT_OUT row is the only record of a leave the server has not taken: while it is open the alarm does not ring here.
    // It is a CAS on the confirmed participation revision (D6), queued with the alarm's consent revokes in one transaction and
    // sent after them (selectDueOutbox). A newer server value then decides ([followServer]): our own consent revokes move the
    // base along, anything else drops the leave and the server value stands.

    /**
     * Queues leaving [confirmed]'s alarm on its revision (PUT participation optedIn=false: both remote consents end, scopes SELF).
     * One open opt-out per alarm: false (nothing queued) when one is open already.
     */
    fun queueOptOut(ns: String, confirmed: Participation, idempotencyKey: String, now: Instant): Boolean = db.transactionWithResult {
        if (optOutPending(ns, confirmed.alarmId)) return@transactionWithResult false
        // What was never sent goes with this choice: what waited behind the first write, the first too when a revoke held it back. A
        // first that may be on its way goes first, and the leave moves past its answer.
        sync.selectOpenWrites(ns, participationAggregate(confirmed.alarmId)).executeAsList().forEachIndexed { i, row ->
            if (i > 0 || heldByRevoke(ns, confirmed.alarmId, row.id)) sync.markOutboxDead(LEFT_INSTEAD, row.id)
        }
        val payload = optOutBody(confirmed, confirmed.revision)
        check(sync.insertOutbox(ns, idempotencyKey, OutboxKind.OPT_OUT.name, confirmed.alarmId, payload, now.toEpochMilliseconds(),
            now.toEpochMilliseconds()).value == 1L) { "duplicate idempotency key $idempotencyKey" }
        true
    }

    /** Whether a leave of [alarmId] waits for the server (the alarm does not ring here meanwhile). */
    fun optOutPending(ns: String, alarmId: String): Boolean = sync.selectOpenOptOut(ns, alarmId).executeAsOneOrNull() != null

    /**
     * Joining again before the leave went out: the open opt-out ends unsent. Only one held behind a revoke queued before it was
     * certainly never sent — nothing marks a row handed to the sender, so never tried may still be on its way: joining is then
     * the server's write, waiting for the leave's answer ([writeJoin]). False when there is no such row.
     */
    fun cancelOptOut(ns: String, alarmId: String): Boolean = db.transactionWithResult {
        val row = sync.selectOpenOptOut(ns, alarmId).executeAsOneOrNull() ?: return@transactionWithResult false
        if (!heldByRevoke(ns, alarmId, row.id)) return@transactionWithResult false
        sync.markOutboxDead(OPT_OUT_CANCELLED, row.id)
        true
    }

    /** Whether row [id] of [alarmId] was never handed out: since it was queued, a revoke before it has held it back (selectDueOutbox). */
    private fun heldByRevoke(ns: String, alarmId: String, id: Long) = sync.countRevokesBefore(ns, alarmId, id).executeAsOne() > 0

    /** The opt-out row [outboxId] got its 2xx: [answer] (the participation after it) is taken like any server value and the row ends. */
    fun completeOptOut(ns: String, outboxId: Long, answer: Participation) = db.transaction {
        val row = sync.selectOutboxById(outboxId).executeAsOneOrNull() ?: return@transaction
        require(row.owner_ns == ns && row.kind == OutboxKind.OPT_OUT.name) { "outbox row $outboxId is not an OPT_OUT of $ns" }
        require(answer.alarmId == row.aggregate_id) { "answer for another alarm" }
        if (row.status != PENDING) return@transaction
        sync.markOutboxDone(outboxId)
        val server = applyServerConsent(ns, answer).first.confirmed
        followLeave(ns, row, server, own = server.sameState(answer))
        dropKeptCopy(ns, answer.alarmId)
    }

    /**
     * The leave [leave] ended and [server] is known: the write that waited for it (never sent) goes on that revision. [own]: that is
     * this leave's own result, all of what waited still stands. Otherwise another write came in between: a join then is taking part
     * only, as after a 409 (done if the server has it), what it asked of consents asked for again ([askAgain]); my settings give
     * way (D6: they say "not taking part", which the server's value no longer has to do with).
     */
    private fun followLeave(ns: String, leave: Outbox, server: Participation, own: Boolean) {
        val waiting = sync.selectOpenWrites(ns, participationAggregate(server.alarmId)).executeAsList().firstOrNull { it.id > leave.id } ?: return
        val next = decodeWrite(waiting.payload)
        when {
            own -> follow(waiting, next.copy(baseRevision = server.revision, participation = next.participation!!.copy(baseRevision = server.revision)))
            next.join -> {
                follow(waiting, bareJoin(next, server).takeIf { !server.optedIn })
                askAgain(ns, server.alarmId, server.userId, next.participation!!)
            }
            else -> follow(waiting, null)
        }
    }

    /**
     * A newer server participation [server] reached the copy (it was [before]): what it means for an open leave of that alarm.
     * Not newer than the leave's base: nothing. Not participating: the server has it already, the row ends. Exactly the revoke of
     * the consents that went off and nothing else (our queued revoke — one or both consents — or a revoke elsewhere; judged by the
     * shared [ConsentPolicy.revoke], so revisions, epochs and scopes all match): the leave moves to that revision, with a new key.
     * So does our own grant ([grant], still waiting for its 200) when it reaches here first through the sync (I3-3 review L3): one
     * write on the base that turns its types on and nothing off ([grantedOnly]). And our own write queued before it, its answer lost
     * ([writtenHere]).
     * Anything else (joined again elsewhere, another interval, a scope changed with the consents kept, more changes at once): D6,
     * the leave is dropped and the server value stands — the alarm rings here again as it says.
     */
    private fun followServer(ns: String, before: Participation?, server: Participation, grant: PendingGrant? = null) {
        val row = sync.selectOpenOptOut(ns, server.alarmId).executeAsOneOrNull() ?: return
        val base = runCatching { ProtocolJson.tolerant.decodeFromString(ParticipationUpdate.serializer(), row.payload).baseRevision }.getOrNull()
        when {
            base != null && server.revision <= base -> Unit
            !server.optedIn -> {
                sync.markOutboxDone(row.id)
                followLeave(ns, row, server, own = before != null && server.sameState(ConsentPolicy.revoke(before, ActionType.entries.toSet()).copy(optedIn = false, revision = before.revision + 1)))
                dropKeptCopy(ns, server.alarmId)
            }
            base != null && before != null && before.revision == base && (revokedOnly(before, server) || grantedOnly(grant, before, server) || writtenHere(ns, row, base, server)) ->
                sync.rebaseOutbox(optOutBody(server, server.revision), "${row.idempotency_key.substringBefore(":r")}:r${server.revision}", row.id)
            else -> { sync.markOutboxDead("$OPT_OUT_SUPERSEDED ${server.revision}", row.id); followLeave(ns, row, server, own = false); dropKeptCopy(ns, server.alarmId) }
        }
    }

    /** [server] is exactly the write this device queued before the leave [leave], on its base [base]: read before that write's answer. */
    private fun writtenHere(ns: String, leave: Outbox, base: Long, server: Participation) = server.revision == base + 1 &&
        sync.selectOpenWrites(ns, participationAggregate(server.alarmId)).executeAsList().any { row ->
            row.id < leave.id && decodeWrite(row.payload).participation?.let { it.baseRevision == base && it.says(server) } == true
        }

    /**
     * The answer [server] to this device's own write on [before] (a grant CAS sent before the leave: one change, I3 re-review L1):
     * ours like our revoke, so the leave moves past it — unless more than that one change happened, then the usual rule ([followServer]).
     */
    private fun followOwnWrite(ns: String, before: Participation, server: Participation) {
        val row = sync.selectOpenOptOut(ns, server.alarmId).executeAsOneOrNull() ?: return
        val base = runCatching { ProtocolJson.tolerant.decodeFromString(ParticipationUpdate.serializer(), row.payload).baseRevision }.getOrNull()
        if (base != null && before.revision == base && server.revision == base + 1 && server.optedIn) {
            sync.rebaseOutbox(optOutBody(server, server.revision), "${row.idempotency_key.substringBefore(":r")}:r${server.revision}", row.id)
        } else followServer(ns, before, server)
    }

    /**
     * A leave of [alarmId] ended: when its account is not signed in here ([signedIn]: logged out — the copy was kept only for this
     * leave, I3 review 2) and nothing else is queued for it, the kept copy goes too (I3 re-review L2).
     */
    private fun dropKeptCopy(ns: String, alarmId: String) {
        if (signedIn(ns)) return
        if (sync.selectOpenOptOut(ns, alarmId).executeAsOneOrNull() != null) return
        if (sync.selectOpenRevocationPayloads(ns, RevocationKind.CONSENT_REVOKE.name, alarmId).executeAsList().isNotEmpty()) return
        sync.deleteConsent(ns, alarmId)
    }

    /**
     * [after] is exactly our grant CAS on [before], read before its 200: [grant]'s types turned on by the shared rule (each its
     * consent epoch + 1, its scope kept — [ConsentPolicy.setAllow]) in one write (revision + 1), nothing else (2c54555 re-review N2).
     */
    private fun grantedOnly(grant: PendingGrant?, before: Participation, after: Participation): Boolean {
        val turnedOn = grant?.types.orEmpty().filter { !before.allows(it) }
        if (turnedOn.isEmpty()) return false
        return after.sameState(turnedOn.fold(before) { p, type -> ConsentPolicy.setAllow(p, type, true) }.copy(revision = before.revision + 1))
    }

    /** [after] is exactly [before] with the consents that went off revoked (the shared rule: one change each), nothing else. */
    private fun revokedOnly(before: Participation, after: Participation): Boolean {
        val turnedOff = ActionType.entries.filter { before.allows(it) && !after.allows(it) }.toSet()
        return turnedOff.isNotEmpty() && after.sameState(ConsentPolicy.revoke(before, turnedOff))
    }

    private fun optOutBody(p: Participation, baseRevision: Long): String = ProtocolJson.strict.encodeToString(ParticipationUpdate.serializer(),
        ParticipationUpdate(false, p.snoozeMinutes, ActionScope.SELF_DEVICES, ActionScope.SELF_DEVICES, allowRemoteDismiss = false, allowRemoteSnooze = false,
            baseRevision = baseRevision))

    /** The grant CAS answered 200 ([LocalConsent.acceptGrant]). */
    fun acceptConsentGrant(ns: String, response: Participation): LocalConsent = db.transactionWithResult {
        val before = loadConsent(ns, response.alarmId, response.userId)?.confirmed
        updateConsent(ns, response) { it.acceptGrant(response) }.also { next ->
            if (before != null && next.confirmed.revision > before.revision) followOwnWrite(ns, before, next.confirmed)
        }
    }

    /** The grant was rejected before sending ([app.larmu.shared.domain.ReconsentCas.Base.Rejected]) or by a 409 body ([LocalConsent.rejectGrant]). */
    fun rejectConsentGrant(ns: String, server: Participation): LocalConsent = db.transactionWithResult {
        val before = loadConsent(ns, server.alarmId, server.userId)?.confirmed
        updateConsent(ns, server) { it.rejectGrant(server) }.also { next ->
            if (next.confirmed.revision > (before?.revision ?: -1)) followServer(ns, before, next.confirmed)
        }
    }

    private fun updateConsent(ns: String, p: Participation, transition: (LocalConsent) -> LocalConsent): LocalConsent = db.transactionWithResult {
        transition(requireNotNull(loadConsent(ns, p.alarmId, p.userId)) { "no participation for ${p.alarmId}" }).also { saveConsent(ns, it) }
    }

    // ---------------- definition drafts (P8, design/final 대기 초안) ----------------

    fun saveDraft(ns: String, d: DefinitionDraft) {
        val b = d.base
        val r = d.draft.rule
        defs.upsertDraft(Definition_draft(ns, d.alarmId, d.scope.name, d.groupId, d.baseRevision,
            b?.title, b?.rule?.localTime?.let(::hhmm), b?.rule?.weekdays?.bits?.toLong(), b?.rule?.zoneId, b?.rule?.startDate?.toString(), b?.rule?.endDate?.toString(),
            b?.rule?.enabled?.let { if (it) 1L else 0L },
            d.draft.title, hhmm(r.localTime), r.weekdays.bits.toLong(), r.zoneId, r.startDate.toString(), r.endDate?.toString(), if (r.enabled) 1 else 0,
            d.status.name, d.rejectCode, d.idempotencyKey, d.createdAt.toEpochMilliseconds(), d.updatedAt.toEpochMilliseconds()))
    }

    fun draft(ns: String, alarmId: String): DefinitionDraft? = defs.selectDraft(ns, alarmId).executeAsOneOrNull()?.toDomain()

    fun drafts(ns: String): List<DefinitionDraft> = defs.selectDrafts(ns).executeAsList().map { it.toDomain() }

    /** Confirmed, or discarded by the user ("초안 버리기"; a new draft disappears from this device). */
    fun deleteDraft(ns: String, alarmId: String) { defs.deleteDraft(ns, alarmId) }

    private fun Definition_draft.toDomain(): DefinitionDraft {
        val base = base_title?.let {
            DraftContent(it, ScheduleRule(LocalTime.parse(base_local_time!!), WeekdaySet(base_weekdays!!.toInt()), base_zone_id!!, LocalDate.parse(base_start_date!!),
                base_end_date?.let(LocalDate::parse), base_enabled == 1L))
        }
        val draft = DraftContent(draft_title, ScheduleRule(LocalTime.parse(draft_local_time), WeekdaySet(draft_weekdays.toInt()), draft_zone_id,
            LocalDate.parse(draft_start_date), draft_end_date?.let(LocalDate::parse), draft_enabled == 1L))
        return DefinitionDraft(alarm_id, AlarmScope.valueOf(scope), group_id, base_revision, base, draft, DraftPolicy.Status.valueOf(status), reject_code,
            idempotency_key, instant(created_at_ms), instant(updated_at_ms))
    }

    // ---------------- outbox ----------------

    fun enqueue(ns: String, item: OutboxItem, now: Instant): Boolean =
        sync.insertOutbox(ns, item.idempotencyKey, item.kind.name, item.aggregateId, item.payload, now.toEpochMilliseconds(), now.toEpochMilliseconds()).value == 1L

    /**
     * s1-verification 3.1 자기가 저장한 변경 (G1): the server's answer to a write of this device — [alarmId] at [revision], its
     * definition or its tombstone — said at once with `POST /sync/acks` `alarms` (an ACK row). The server does not push a change
     * back to the device that made it, so without this report that device stays UNKNOWN until a later ACK. Only while this
     * device holds it: exactly [revision] — one taken over it meanwhile (newer, or the tombstone) is acknowledged with its own
     * event, and an answer not taken here is not reported — or, [deleted], the alarm gone here (an alarm has one deletion; a
     * personal one is gone here before its answer, under the revision it was deleted on). Keyed by the write's idempotency [key]
     * (`applied:saved:<key>`): once per answer.
     */
    fun queueSavedReport(ns: String, alarmId: String, revision: Long, deleted: Boolean, key: String, now: Instant): Boolean {
        val record = loadRecord(ns, alarmId) ?: return false
        val held = if (deleted) record.isTombstoned else !record.isTombstoned && record.revision == revision
        if (!held) return false
        val body = ProtocolJson.strict.encodeToString(AckBatch.serializer(), AckBatch(alarms = listOf(AlarmApplyReport(alarmId, revision))))
        return enqueue(ns, OutboxItem("applied:saved:$key", OutboxKind.ACK, alarmId, body), now)
    }

    /**
     * Queues a device receive-off or sharing-off already applied on this device (design/final 철회 outbox): sent before other
     * rows, kept on purge, ended only with its answer ([completeReceiveOff], [completeShareOff]). [aggregateId] is the device or
     * the group. A consent revoke goes through [revokeConsentLocally], which builds its payload.
     */
    @RevocationOutboxApi
    fun enqueueRevocation(ns: String, kind: RevocationKind, aggregateId: String, payload: String, idempotencyKey: String, now: Instant): Boolean {
        require(kind != RevocationKind.CONSENT_REVOKE) { "consent revokes go through revokeConsentLocally" }
        return sync.insertOutbox(ns, idempotencyKey, kind.name, aggregateId, payload, now.toEpochMilliseconds(), now.toEpochMilliseconds()).value == 1L
    }

    // Device receiving and response sharing follow the consent model: the server value (device_receive / share_state, written from
    // server answers only) and the queued off (open outbox row) are kept apart and combined when read.

    /** A device's receiving as the server answered (POST/GET/PATCH /devices). DeviceDto has no version: the latest answer wins. */
    fun applyServerReceive(ns: String, deviceId: String, alarmEnabled: Boolean) {
        sync.upsertDeviceReceive(Device_receive(ns, deviceId, if (alarmEnabled) 1 else 0))
    }

    /** Response sharing in [groupId] as the server answered (GroupDto, SharingDto, SHARING_CHANGED): only a newer shareRevision is taken. */
    fun applyServerSharing(ns: String, groupId: String, shareResponse: Boolean, shareRevision: Long): Outcome = db.transactionWithResult {
        RevisionGuard.decide(sync.selectShareState(ns, groupId).executeAsOneOrNull()?.share_revision, shareRevision).also {
            if (it == Outcome.APPLIED) sync.upsertShareState(Share_state(ns, groupId, if (shareResponse) 1 else 0, shareRevision))
        }
    }

    /**
     * "스냅숏보다 pending revoke 우선" (design/final): receiving as the app must treat it — false while an off is queued for
     * [deviceId], otherwise the server value; null while no server value is known. Both are read in one transaction.
     */
    fun receiveEnabled(ns: String, deviceId: String): Boolean? = db.transactionWithResult {
        if (openRevocations(ns, RevocationKind.DEVICE_RECEIVE_OFF, deviceId).isNotEmpty()) false
        else sync.selectDeviceReceive(ns, deviceId).executeAsOneOrNull()?.let { it == 1L }
    }

    /** The share revision of [groupId] as the server last answered it (the base of turning sharing on), null if never known. */
    fun shareRevision(ns: String, groupId: String): Long? = sync.selectShareState(ns, groupId).executeAsOneOrNull()?.share_revision

    /** Whether a [kind] off of [aggregateId] is still queued (the app shows it as waiting for the server). */
    fun hasOpenRevocation(ns: String, kind: RevocationKind, aggregateId: String): Boolean = openRevocations(ns, kind, aggregateId).isNotEmpty()

    /** Same rule for response sharing in [groupId]. */
    fun shareResponse(ns: String, groupId: String): Boolean? = db.transactionWithResult {
        if (openRevocations(ns, RevocationKind.SHARE_OFF, groupId).isNotEmpty()) false
        else sync.selectShareState(ns, groupId).executeAsOneOrNull()?.let { it.share_response == 1L }
    }

    /**
     * The receive-off row got its 2xx: the answer (the device's alarmEnabled after it) is stored and the row ends, together. Only an
     * open row takes it: receiving has no version, so a repeated answer (two passes at once) would undo a newer value.
     */
    fun completeReceiveOff(ns: String, outboxId: Long, alarmEnabled: Boolean) = db.transaction {
        val row = revocationRow(ns, outboxId, RevocationKind.DEVICE_RECEIVE_OFF) ?: return@transaction
        if (row.status != PENDING) return@transaction
        applyServerReceive(ns, row.aggregate_id, alarmEnabled)
        sync.markOutboxDone(outboxId)
    }

    /** The sharing-off row got its 2xx: the answer (SharingDto) is offered like any server value and the row ends, together (open rows only). */
    fun completeShareOff(ns: String, outboxId: Long, shareResponse: Boolean, shareRevision: Long) = db.transaction {
        val row = revocationRow(ns, outboxId, RevocationKind.SHARE_OFF) ?: return@transaction
        if (row.status != PENDING) return@transaction
        applyServerSharing(ns, row.aggregate_id, shareResponse, shareRevision)
        sync.markOutboxDone(outboxId)
    }

    /** Outbox row [id] if it still exists; it must be a [kind] row of [ns]. */
    private fun revocationRow(ns: String, id: Long, kind: RevocationKind): Outbox? = sync.selectOutboxById(id).executeAsOneOrNull()?.also {
        require(it.owner_ns == ns && it.kind == kind.name) { "outbox row $id is not a ${kind.name} of $ns" }
    }

    private fun openRevocations(ns: String, kind: RevocationKind, aggregateId: String): List<String> =
        sync.selectOpenRevocationPayloads(ns, kind.name, aggregateId).executeAsList()

    /** Types of the consent revokes still queued for [alarmId]. */
    private fun queuedConsentRevokes(ns: String, alarmId: String): Set<ActionType> =
        openRevocations(ns, RevocationKind.CONSENT_REVOKE, alarmId).flatMap(::revokeTypes).toSet()

    /** What one consent revoke row turns off; a payload that cannot be read counts as both (fail-safe). */
    private fun revokeTypes(payload: String): Set<ActionType> =
        when (runCatching { ProtocolJson.tolerant.decodeFromString(ConsentRevokeRequest.serializer(), payload).type }.getOrNull()) {
            RevokeType.DISMISS -> setOf(ActionType.DISMISS)
            RevokeType.SNOOZE -> setOf(ActionType.SNOOZE)
            else -> ActionType.entries.toSet()
        }

    /**
     * Counts for the logout warning: only what actually exists is mentioned (design/final 로그아웃). Drafts include the changes of
     * the account's alarms not on the server yet (I3-5): a logout drops them too.
     */
    fun logoutWarning(ns: String) =
        LogoutWarning(defs.countDrafts(ns).executeAsOne() + sync.countOpenWrites(ns).executeAsOne(), sync.countPendingRevocations(ns).executeAsOne(),
            sync.countPendingOptOuts(ns).executeAsOne())

    fun due(ns: String, now: Instant, limit: Long = 50): List<Outbox> = sync.selectDueOutbox(ns, now.toEpochMilliseconds(), limit).executeAsList()

    /**
     * A 2xx for any other row. A revocation ends only together with its answer ([completeConsentRevoke], [completeReceiveOff],
     * [completeShareOff]), and so does a leave ([completeOptOut]): ended bare, the alarm would ring here again before the
     * participation it answered is known.
     */
    fun complete(id: Long) {
        val kind = sync.selectOutboxById(id).executeAsOneOrNull()?.kind ?: return
        require(!OutboxRouting.isRevocation(kind) && kind != OutboxKind.OPT_OUT.name) { "a $kind row ends only together with the server answer" }
        sync.markOutboxDone(id)
    }

    /**
     * Row [id] got a non-2xx answer [status] (null: none — offline, timeout). When [OutboxRouting.ends] it, the row becomes DEAD
     * and is never retried; for a revocation that is only 403/404/410 (PRD 6.4), and the off ends with it — the alarm,
     * membership or device is gone and the server value decides. Otherwise the row stays queued (a revocation keeps blocking,
     * FR-025) and is tried again at [nextAttemptAt] — exponential backoff with jitter, same idempotency key — with [error] kept
     * on it for the app ([revocationErrors]); a revocation the server refused ([OutboxRouting.refused]) no longer holds the
     * session revoke. Returns true if the row ended. A row that already ended (a late answer after its 2xx or terminal answer)
     * stays as it is (M4 착수 조건 2) and false is returned; so does one moved on since [sentKey] went (a new base, a new request).
     */
    fun fail(id: Long, status: Int?, error: String, nextAttemptAt: Instant, sentKey: String? = null): Boolean = db.transactionWithResult {
        require(status == null || status !in 200..299) { "a 2xx completes the row" }
        val row = sync.selectOutboxById(id).executeAsOneOrNull() ?: return@transactionWithResult false
        if (row.status != PENDING || (sentKey != null && sentKey != row.idempotency_key)) return@transactionWithResult false
        val kind = row.kind
        val text = "${status ?: NO_ANSWER}: $error"
        val ends = OutboxRouting.ends(kind, status)
        when {
            ends -> sync.markOutboxDead(text, id)
            OutboxRouting.refused(kind, status) -> sync.markOutboxRefused(nextAttemptAt.toEpochMilliseconds(), text, status!!.toLong(), id)
            else -> sync.markOutboxRetry(nextAttemptAt.toEpochMilliseconds(), text, id)
        }
        ends
    }

    /**
     * Re-login or reconnect (design/final 로그아웃·재로그인: revocations go before anything else): every open revocation of [ns]
     * waiting for a later attempt is due at [now] again, a refused one too (its backoff runs up to 6 hours), and an open leave
     * (OPT_OUT, still after its alarm's revokes) with the write it waits for. Other rows keep their backoff. Returns the number of rows moved.
     */
    fun expediteRevocations(ns: String, now: Instant): Long = sync.expediteRevocations(now.toEpochMilliseconds(), ns).value

    /**
     * A row of a kind the uploader does not route and that is not a revocation: ended as DEAD with [reason] instead of staying
     * queued forever. Revocations are never dropped ([OutboxRouting.keepWhenUnmapped]). Returns true if the row ended. (The
     * `outbox.kind` CHECK constraint admits only this schema's kinds, so an unknown kind needs a downgrade to appear at all.)
     */
    fun drop(id: Long, reason: String): Boolean = db.transactionWithResult {
        val row = sync.selectOutboxById(id).executeAsOneOrNull() ?: return@transactionWithResult false
        require(!OutboxRouting.keepWhenUnmapped(row.kind)) { "a ${row.kind} row is never dropped" }
        if (row.status != PENDING) return@transactionWithResult false
        sync.markOutboxDead(reason, id)
        true
    }

    /** Revocations still queued after a failed attempt, oldest first (the app shows them; see [RevocationError]). */
    fun revocationErrors(ns: String): List<RevocationError> = sync.selectRevocationErrors(ns).executeAsList().map { r ->
        val text = r.last_error!!
        RevocationError(RevocationKind.valueOf(r.kind), r.aggregate_id, r.attempt, text.substringBefore(": ").toIntOrNull(), text.substringAfter(": "),
            r.refused_status?.toInt())
    }
    fun outboxCount(ns: String, status: String): Long = sync.countOutbox(ns, status).executeAsOne()

    // ---------------- cursor / session ----------------

    fun cursor(ns: String): Long? = sync.selectCursor(ns).executeAsOneOrNull()

    /**
     * The incremental sync read up to [eventSeq]: an existing cursor moves forward, the high-water mark with it. Only a snapshot
     * makes a cursor ([takeSnapshotCursor]) — a page read for a namespace that ended (and began again) meanwhile makes none
     * (I3-4 review M2). A FULL_SYNC_REQUIRED (410) calls [resetCursor] explicitly.
     */
    fun advanceCursor(ns: String, eventSeq: Long, now: Instant) = db.transaction {
        val current = cursor(ns) ?: return@transaction
        if (eventSeq > current) sync.setCursor(Sync_cursor(ns, eventSeq, now.toEpochMilliseconds()))
        if (eventSeq > (reached(ns) ?: -1)) sync.setReached(ns, eventSeq)
    }

    /** The cursor goes (410: the next sync is a snapshot); how far it reached stays ([logWentBack]). */
    fun resetCursor(ns: String) { sync.resetCursor(ns) }

    /** v11: the highest eventSeq the cursor of [ns] ever reached, null if it never had one. */
    fun reached(ns: String): Long? = sync.selectReached(ns).executeAsOneOrNull()

    /**
     * Whether a snapshot at [snapshotCursor] comes from a server restored since this namespace's cursor last reached its mark: a
     * later sync generation, or a cursor that went back (shared `SyncCursor.serverRestored`, S1-d6). Its values then replace the ones here.
     */
    fun logWentBack(ns: String, snapshotCursor: Long): Boolean = app.larmu.shared.protocol.SyncCursor.serverRestored(reached(ns) ?: return false, snapshotCursor)

    /** A snapshot was applied: the cursor is its cursor, and so is the high-water mark (after a restore, the server's again). */
    fun takeSnapshotCursor(ns: String, snapshotCursor: Long, now: Instant) = db.transaction {
        sync.setCursor(Sync_cursor(ns, snapshotCursor, now.toEpochMilliseconds()))
        sync.setReached(ns, snapshotCursor)
    }

    fun saveSession(session: Session) { sync.upsertSession(session) }
    fun session(ns: String): Session? = sync.selectSession(ns).executeAsOneOrNull()
    fun sessions(): List<Session> = sync.selectSessions().executeAsList()

    /**
     * Logout/account switch: removes exactly one namespace (reservations are cancelled by the adapter first), drafts included
     * (the user chose "초안 버리고 로그아웃"). Pending revocations and opt-outs stay for the same account's next login, and with a
     * leave the write queued before it (it may have reached the server: the leave goes on its answer) and the confirmed copy of that
     * alarm's participation it was based on (I3 review 2): the answers after the next login (its revokes', the sync's) are judged
     * against it, before any snapshot — and how far its cursor reached, so that login's snapshot
     * knows a server restored meanwhile ([logWentBack]). [keepQueued] false (a deleted account, S1-d5): those go too — there is
     * no next login to send them with.
     */
    fun purgeNamespace(ns: String, keepQueued: Boolean = true) = db.transaction {
        listOf(if (keepQueued) sync::purgeOutbox else sync::purgeOutboxAll, sync::purgeDrafts, if (keepQueued) sync::purgeConsent else sync::purgeConsentAll, sync::purgeDeviceReceive, sync::purgeShareState, sync::purgeCursor,
            sync::purgeSession, sync::purgeDefinitions, sync::purgeVersions,
            sync::purgeRevisionMarks, sync::purgeOccurrences, sync::purgeMembers, sync::purgeJournal, sync::purgeEffects, sync::purgeMarks,
            sync::purgeSeen, device::purgeDeviceSettings, device::purgeReservations).forEach { it(ns) }
        if (!keepQueued) sync.purgeReached(ns)
    }

    // ---------------- helpers ----------------

    private fun saveSeen(ns: String, scope: String, seen: SeenEvents) {
        mem.deleteSeen(ns, scope)
        seen.ids.forEachIndexed { i, id -> mem.insertSeen(Seen_event(ns, scope, id, i.toLong())) }
    }

    private fun Schedule_version.toDomain() = ScheduleVersion(schedule_version, instant(effective_at_ms), ScheduleRule(
        LocalTime.parse(local_time), WeekdaySet(weekdays.toInt()), zone_id, LocalDate.parse(start_date), end_date?.let(LocalDate::parse), enabled == 1L))

    private fun hhmm(t: LocalTime) = t.toString().take(5)

    private fun ScheduleVersion.toRow(ns: String, alarmId: String) = Schedule_version(ns, alarmId, version, effectiveAt.toEpochMilliseconds(),
        hhmm(rule.localTime), rule.weekdays.bits.toLong(), rule.zoneId, rule.startDate.toString(), rule.endDate?.toString(), if (rule.enabled) 1 else 0)

    private fun Occurrence.toPlanned() = PlannedOccurrence(occurrence_id, alarm_id, schedule_version, instant(planned_at_ms), LocalDate.parse(local_date))

    private companion object {
        const val KIND_ALARM = "ALARM"
        /** A 409 on an account alarm write: its change is a draft to compare (DraftPolicy.Outcome.Conflict). */
        const val REVISION_CONFLICT = "REVISION_CONFLICT"
        /** An alarm the account no longer sees: its unsent writes end with this. */
        const val ALARM_GONE = "ALARM_GONE"
        /** 초안 버리기: its unsent write ends with this. */
        const val DRAFT_DROPPED = "DRAFT_DROPPED"
        /**
         * Refusals of a group schedule write for the role (403 ROLE_REQUIRED or FORBIDDEN, 404 for a group hidden from a non-member):
         * sent again when the role is back. An archived group's refusal (422 GROUP_ARCHIVED) is final and not among them.
         */
        val ROLE_REFUSALS = setOf("ROLE_REQUIRED", "FORBIDDEN", "NOT_FOUND", "HTTP_403")
        /** A join turned off again before it went: its row ends with this. */
        const val JOIN_WITHDRAWN = "JOIN_WITHDRAWN"
        /** Final refusals of a change that put this device's copy back to what the change started from: policy (422) and right (403). */
        val PUT_BACK = setOf(422, 403)
        /** The alarm is gone on the server (410 ALARM_DELETED) or not this account's to see (404): a personal one goes here too. */
        val GONE = setOf(410, 404)
        /** The outbox aggregate of an alarm's participation write (one open per alarm, apart from its definition's). */
        fun participationAggregate(alarmId: String) = "p:$alarmId"
        /** The outbox aggregate of this device's binding write of an alarm. */
        fun bindingAggregate(alarmId: String) = "b:$alarmId"
        const val PENDING = "PENDING"
        /** last_error of an opt-out ended unsent by joining again, and of one a newer server value replaced (D6). */
        const val OPT_OUT_CANCELLED = "CANCELLED: joined again before it was sent"
        const val LEFT_INSTEAD = "LEFT: the alarm was left before this was sent"
        const val OPT_OUT_SUPERSEDED = "SUPERSEDED: the server participation changed elsewhere, revision"
        /** Status text of a failed attempt without any answer (offline, timeout). */
        const val NO_ANSWER = "no answer"
        /** cancel_reason of a started occurrence closed by the user's own local opt-out (not a CancelReason of the plan). */
        const val CANCEL_LOCAL_OPT_OUT = "LOCAL_OPT_OUT"
        /** Terminal rows older than this are left out of reconcile input (see selectOccurrencesForReconcile). */
        val RECONCILE_LOOKBACK = 2.days
        fun instant(ms: Long) = Instant.fromEpochMilliseconds(ms)
        fun alarmScope(alarmId: String) = "alarm:$alarmId"
        fun memberScope(occurrenceId: String, userId: String) = "member:$occurrenceId:$userId"
    }
}
