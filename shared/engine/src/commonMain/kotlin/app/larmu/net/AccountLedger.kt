package app.larmu.net

import app.larmu.client.OutboxEntry
import app.larmu.client.OutboxStore
import app.larmu.engine.EngineAccess
import app.larmu.shared.domain.AlarmDefinition
import app.larmu.shared.domain.DefinitionDraft
import app.larmu.shared.protocol.AckBatch
import app.larmu.shared.protocol.AckRequest
import app.larmu.shared.protocol.AlarmApplyReport
import app.larmu.shared.protocol.DeviceDto
import app.larmu.shared.protocol.ExecutionReport
import app.larmu.shared.protocol.ParticipationDto
import app.larmu.shared.protocol.ProtocolJson
import app.larmu.shared.protocol.SharingDto
import app.larmu.storage.LocalLedger
import app.larmu.storage.LogoutWarning
import app.larmu.storage.OutboxItem
import app.larmu.storage.OutboxKind
import app.larmu.storage.RevocationError
import app.larmu.storage.RevocationKind
import app.larmu.storage.RevocationOutboxApi
import app.larmu.sync.LedgerOutboxStore
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant

/**
 * The signed-in account's namespace (`account:<userId>`) in this device's ledger, as the network side uses it (I1): this
 * device's receiving and the response sharing as the server last answered them, an off queued at once (design/final 철회
 * outbox: kept on this device, sent first, ended only with its answer) and what sign-out removes. Every call runs on the engine
 * thread; whatever turns this device's receiving off or on re-judges the account's alarms there (I3-4). The engine is the
 * platform's ([EngineAccess]: Android's EngineHost, the desktop app's engine thread, M10 L2). [publish] shows 오늘 on the
 * engine thread (the platform's alarm list: Android's AndroidAlarmsPort, the desktop's DesktopAlarmsPort).
 */
class AccountLedger(private val engine: EngineAccess, private val publish: (app.larmu.engine.EngineCore) -> Unit = {}) {
    /** On the engine thread; a change of this device's receiving is re-judged there at once (I3-4, [app.larmu.engine.EngineCore.withAccountLedger]). */
    private fun <T> onLedger(block: (LocalLedger) -> T): T? = engine.call { it.withAccountLedger(block) }

    /** This device's receiving as the app must treat it: off while an off is queued, else the server's value; null if never known. */
    fun receiving(userId: String, deviceId: String): Boolean? = onLedger { it.receiveEnabled(ns(userId), deviceId) }

    /** A server answer about a device's receiving (sign-in, `GET /devices`, a write's answer). Call it under the client's receive fence. */
    fun serverReceive(userId: String, deviceId: String, enabled: Boolean) { onLedger { it.applyServerReceive(ns(userId), deviceId, enabled) } }

    /** Response sharing in [groupId] as the app must treat it (off while queued), null if never known. */
    fun sharing(userId: String, groupId: String): Boolean? = onLedger { it.shareResponse(ns(userId), groupId) }

    fun serverSharing(userId: String, groupId: String, shareResponse: Boolean, shareRevision: Long) {
        onLedger { it.applyServerSharing(ns(userId), groupId, shareResponse, shareRevision) }
    }

    /** The group's share revision as the server last answered it (sharing writes and reads, the off's answer too). */
    fun shareRevision(userId: String, groupId: String): Long? = onLedger { it.shareRevision(ns(userId), groupId) }

    /** Queues an off already applied here ([kind] receive or sharing); false when CE is locked. */
    @OptIn(RevocationOutboxApi::class)
    fun queueOff(userId: String, kind: RevocationKind, aggregateId: String, payload: String, key: String): Boolean =
        onLedger { it.enqueueRevocation(ns(userId), kind, aggregateId, payload, key, Clock.System.now()) } == true

    /** Whether an off of [aggregateId] (the device or the group) still waits for the server. */
    fun offPending(userId: String, kind: RevocationKind, aggregateId: String): Boolean = onLedger { it.hasOpenRevocation(ns(userId), kind, aggregateId) } == true

    /**
     * Queues the ACKs of messages handled here (I2, `POST /sync/acks`; delivery ≠ applied, PRD 7.3) — sent with the account's
     * other rows, kept across a restart. The key is the first event's, so FCM delivering the same message twice queues it once.
     * Only while the session of [sessionEpoch] that checked them is still the account's here (I3-4 re-review Low, as [pageRead]).
     */
    fun queueAcks(userId: String, sessionEpoch: Long, acks: List<AckRequest>): Boolean {
        val item = ackItem(acks) ?: return false
        return onLedger { it.heldBy(userId, sessionEpoch) && it.enqueue(ns(userId), item, Clock.System.now()) } == true
    }

    private fun ackItem(acks: List<AckRequest>): OutboxItem? {
        val first = acks.firstOrNull() ?: return null
        val key = "ack:${first.eventId}:${first.status.name}" + if (acks.size > 1) ":${acks.size}" else ""
        return OutboxItem(key, OutboxKind.ACK, first.eventId, ProtocolJson.strict.encodeToString(AckBatch.serializer(), AckBatch(acks = acks)))
    }

    /**
     * PRD 7.3 실행 보고: how a ring of the account's occurrence ended ([RingReporter]), kept until the server has it and sent with
     * the account's other rows (a later report with a higher seq wins there; a RINGING report is never queued — late, it would say
     * the phone rings when it does not). Keyed by the report itself, so it is queued once. False when the account is not here.
     */
    fun queueExecution(userId: String, report: ExecutionReport): Boolean = onLedger { l ->
        val body = ProtocolJson.strict.encodeToString(AckBatch.serializer(), AckBatch(executions = listOf(report)))
        l.session(ns(userId)) != null &&
            l.enqueue(ns(userId), OutboxItem("exec:${report.occurrenceId}:${report.executionSeq}", OutboxKind.ACK, report.occurrenceId, body), Clock.System.now())
    } == true

    /** Whether the account's namespace here is still the session of [sessionEpoch]'s (not ended and begun again since). */
    private fun LocalLedger.heldBy(userId: String, sessionEpoch: Long) = session(ns(userId))?.session_epoch == sessionEpoch

    /**
     * A page of `GET /sync` read with the session of [sessionEpoch]: its ACKs queued and the cursor moved to [reached], in one
     * step on the engine thread — only while that session is still the account's here (I3-4 review M2: a namespace ended and
     * begun again meanwhile gets nothing of the page; its first sync stays a snapshot). False when it is not.
     */
    fun pageRead(userId: String, sessionEpoch: Long, acks: List<AckRequest>, reached: Long): Boolean = onLedger { l ->
        if (!l.heldBy(userId, sessionEpoch)) return@onLedger false
        val now = Clock.System.now()
        ackItem(acks)?.let { l.enqueue(ns(userId), it, now) }
        l.advanceCursor(ns(userId), reached, now)
        true
    } == true

    /**
     * After a snapshot (I3-4, G1): the definition revision this device holds of each of its alarms ([held]), said with
     * `POST /sync/acks` `alarms` in rows of 100 — there is no event to acknowledge for them. Keyed by the snapshot's cursor.
     */
    fun queueApplied(userId: String, sessionEpoch: Long, snapshotCursor: Long, held: Map<String, Long>): Boolean = onLedger { l ->
        if (!l.heldBy(userId, sessionEpoch)) return@onLedger false
        val now = Clock.System.now()
        held.entries.chunked(ACK_BATCH).withIndex().map { (i, chunk) ->
            val body = ProtocolJson.strict.encodeToString(AckBatch.serializer(), AckBatch(alarms = chunk.map { AlarmApplyReport(it.key, it.value) }))
            l.enqueue(ns(userId), OutboxItem("applied:$snapshotCursor:$i", OutboxKind.ACK, "snapshot:$snapshotCursor", body), now)
        }.all { it }
    } == true

    /**
     * s1-verification 3.1 자기가 저장한 변경: a write of this device the server answered at once (a group's schedule saved or
     * deleted online), taken here at [revision] — reported with `POST /sync/acks` `alarms` ([LocalLedger.queueSavedReport]), only
     * while the session of [sessionEpoch] that sent it is still the account's here. False when nothing was queued.
     */
    fun queueSaved(userId: String, sessionEpoch: Long, alarmId: String, revision: Long, deleted: Boolean, key: String): Boolean =
        onLedger { l -> l.heldBy(userId, sessionEpoch) && l.queueSavedReport(ns(userId), alarmId, revision, deleted, key, Clock.System.now()) } == true

    // ---------------- I3-5: group schedule drafts ----------------

    /** The draft kept for [alarmId] in the account's namespace (a group's offline change, a comparison), null when none. */
    fun draft(userId: String, alarmId: String): DefinitionDraft? = onLedger { it.draft(ns(userId), alarmId) }

    /** The account's alarm [alarmId] as confirmed here. */
    fun confirmed(userId: String, alarmId: String): AlarmDefinition? = onLedger { it.loadRecord(ns(userId), alarmId)?.definition }

    fun queueGroupDraft(userId: String, draft: DefinitionDraft): Boolean = onLedger { it.queueGroupDraft(ns(userId), draft, Clock.System.now()) } == true

    fun dropDraft(userId: String, alarmId: String): Boolean = onLedger { it.dropDraft(ns(userId), alarmId) } == true

    /** A save answered 409 at once: kept to compare, the latest taken — and re-judged in the engine (it may ring differently now). */
    fun keepConflict(userId: String, draft: DefinitionDraft, latest: AlarmDefinition?) {
        engine.call { core -> core.withAccountAlarm(draft.alarmId) { it.keepConflict(ns(userId), draft, latest) } }
    }

    /** ROLE_CHANGED: [groupId]'s drafts refused for the role go again (the role is back). How many. */
    fun retryRefusedDrafts(userId: String, groupId: String): Int = onLedger { it.retryRefusedDrafts(ns(userId), groupId, Clock.System.now()) } ?: 0

    /** The account's event cursor (`GET /sync`); null before its first snapshot (I3). */
    fun cursor(userId: String): Long? = onLedger { it.cursor(ns(userId)) }

    /** 410 FULL_SYNC_REQUIRED: the next sync is a snapshot. */
    fun resetCursor(userId: String) { onLedger { it.resetCursor(ns(userId)) } }

    /** Revocations of the account still queued after a failed attempt (the settings screen shows them). */
    fun revocationErrors(userId: String): List<RevocationError> = onLedger { it.revocationErrors(ns(userId)) }.orEmpty()

    /** What a logout would leave of the account's namespace. */
    fun logoutWarning(userId: String): LogoutWarning? = onLedger { it.logoutWarning(ns(userId)) }

    /**
     * Sign-out or a session ended elsewhere: the namespace goes (PRD 6.4 세션); pending revocations and opt-outs stay for the same
     * account's next login ([LocalLedger.purgeNamespace]). A deleted account ([keepQueued] false): everything goes. 오늘 shows it
     * at once ([shown]) — not while CE is locked (nothing ended).
     */
    fun end(userId: String, keepQueued: Boolean = true) { engine.call { if (it.endAccount(ns(userId), keepQueued)) shown(it) } }

    /**
     * I3: the account rings here from now on — its namespace in the engine, with this session's epoch (another account still
     * there is ended first, A→B, and leaves 오늘 at once). Its alarms come with the sync.
     */
    fun start(userId: String, installationId: String, sessionEpoch: Long, deviceId: String) {
        engine.call { if (it.signIn(userId, installationId, sessionEpoch, deviceId)) shown(it) }
    }

    /**
     * At start ([AccountCore.align]): the engine rings the account the session store has, no other — a session ended while the
     * engine did not hear of it (an older version, a crash in between) is ended there now, keeping nothing queued for the account
     * [deletedAccount]; and a session the engine does not know is started. One engine step: what it rings is read and acted on
     * with nothing in between; 오늘 is published when the account there changed.
     */
    fun align(session: SessionStore.Session?, installationId: String, deletedAccount: String? = null) {
        engine.call { core ->
            val ringing = core.accountNamespace()
            val changed = when {
                session == null -> ringing != null && core.endAccount(ringing, keepQueued = ringing != deletedAccount?.let(::ns))
                // Started, or brought up to date (a pre-v10 row learns this device's ID); nothing when it is the same session.
                else -> core.signIn(session.userId, installationId, session.epoch, session.deviceId) && ringing != ns(session.userId)
            }
            if (changed) shown(core) // ended here, another account ended, or this one started
        }
    }

    /**
     * On the engine thread, right after the account's namespace ended or began: 오늘 (the list and its next-ring head) without
     * the alarms that went, in the same step — not only when the app comes to the front again (DI-10: signed out, the account's
     * alarms stayed on 오늘 until then, the phone no longer armed for them). Whoever ended it: a sign-out, a session ended
     * elsewhere, a deletion, another account, the start's [align].
     */
    private fun shown(core: app.larmu.engine.EngineCore) { publish(core) }

    /** The outbox of [userId]'s namespace as the client's sender sees it, every call on the engine thread. */
    fun outbox(userId: String): OutboxStore = object : OutboxStore {
        override val ownerUserId: String = userId
        private fun <T> store(block: (LedgerOutboxStore) -> T): T? = onLedger { block(LedgerOutboxStore(it, ns(userId), userId)) }
        override fun due(now: Instant, limit: Int): List<OutboxEntry> = store { it.due(now, limit) }.orEmpty()
        override fun complete(entry: OutboxEntry, answer: String) { store { it.complete(entry, answer) } }
        override fun completeConsentRevoke(entry: OutboxEntry, answer: ParticipationDto) { store { it.completeConsentRevoke(entry, answer) } }
        override fun completeReceiveOff(entry: OutboxEntry, answer: DeviceDto) { store { it.completeReceiveOff(entry, answer) } }
        override fun completeShareOff(entry: OutboxEntry, answer: SharingDto) { store { it.completeShareOff(entry, answer) } }
        override fun completeOptOut(entry: OutboxEntry, answer: ParticipationDto) { store { it.completeOptOut(entry, answer) } }
        /** I3-5: the alarms the import kept are moved to the account here at once (the engine's, it re-judges them). */
        override fun completeImport(entry: OutboxEntry, answer: app.larmu.shared.protocol.ImportResult) {
            engine.call { core -> core.importAnswered(userId, entry.id, answer.items.map { it.localAlarmId to (it.alarmId to it.revision) }) }
        }
        /** I3-5: settled in the ledger and the alarm re-judged in the engine at once (its definition may have changed). */
        override fun answerAlarmWrite(entry: OutboxEntry, status: Int, body: String): Boolean = engine.call { core ->
            core.withAccountAlarm(alarmOf(entry)) { LedgerOutboxStore(it, ns(userId), userId).answerAlarmWrite(entry, status, body) }
        } == true
        override fun fail(entry: OutboxEntry, status: Int?, error: String, nextAttemptAt: Instant): Boolean =
            store { it.fail(entry, status, error, nextAttemptAt) } == true
        override fun expediteRevocations(now: Instant) { store { it.expediteRevocations(now) } }
        override fun drop(entry: OutboxEntry, reason: String) { store { it.drop(entry, reason) } }
    }

    /** The alarm an ALARM_WRITE row is about (a participation write's aggregate is `p:<alarmId>`, a binding write's `b:<alarmId>`). */
    private fun alarmOf(entry: OutboxEntry) = entry.aggregateId.removePrefix("p:").removePrefix("b:")

    companion object {
        /** `POST /sync/acks` takes at most 100 of each kind. */
        private const val ACK_BATCH = 100
        const val PREFIX = "account:"
        fun ns(userId: String) = "$PREFIX$userId"
    }
}
