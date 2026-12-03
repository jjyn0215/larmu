package app.larmu.engine

import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.AlarmDefinition
import app.larmu.shared.domain.AlarmEditor
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.AlarmSound
import app.larmu.shared.domain.CompactOccurrence
import app.larmu.shared.domain.CompactPhase
import app.larmu.shared.domain.DefinitionDraft
import app.larmu.shared.domain.DraftContent
import app.larmu.shared.domain.DraftPolicy
import app.larmu.shared.domain.EditResult
import app.larmu.shared.domain.LedgerEntry
import app.larmu.shared.domain.LocalConsent
import app.larmu.shared.domain.Mark
import app.larmu.shared.domain.MemberActionGate
import app.larmu.shared.domain.MemberEvent
import app.larmu.shared.domain.MemberOccurrence
import app.larmu.shared.domain.MemberReducer
import app.larmu.shared.domain.MemberStatus
import app.larmu.shared.domain.MonotonicSnooze
import app.larmu.shared.domain.Outcome
import app.larmu.shared.domain.OwnKind
import app.larmu.shared.domain.Participation
import app.larmu.shared.domain.PlannedOccurrence
import app.larmu.shared.domain.ReceiverConsent
import app.larmu.shared.domain.ReconcileAction
import app.larmu.shared.domain.ReconcileDecision
import app.larmu.shared.domain.Reconciler
import app.larmu.shared.domain.RemoteEffect
import app.larmu.shared.domain.RingingContract
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.ScheduleVersion
import app.larmu.shared.domain.WallTime
import app.larmu.shared.protocol.AlarmWrite
import app.larmu.shared.protocol.ImportAlarm
import app.larmu.shared.protocol.OccurrenceActionRequest
import app.larmu.shared.protocol.ParticipationUpdate
import app.larmu.shared.protocol.ProtocolJson
import app.larmu.shared.protocol.ScheduleRuleDto
import app.larmu.storage.AppliedState
import app.larmu.storage.DeviceAlarmSetting
import app.larmu.storage.DeviceSound
import app.larmu.storage.JoinWish
import app.larmu.storage.LocalLedger
import app.larmu.storage.LogoutWarning
import app.larmu.storage.Occurrence
import app.larmu.storage.OutboxItem
import app.larmu.storage.OutboxKind
import app.larmu.storage.RevocationError
import app.larmu.storage.RingingModeSetting
import app.larmu.storage.Session
import app.larmu.sync.AccountChange
import app.larmu.sync.AccountSnapshot
import app.larmu.sync.RemoteApplier
import app.larmu.sync.ServerAlarm
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.datetime.Clock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.atTime
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime

/**
 * Android alarm engine core (PRD 6.3). Plain Kotlin over ports so it runs in JVM tests; all calls come from one
 * engine thread. It never plans or judges by itself: the shared [Reconciler] decides what to arm/ring/close and the
 * shared [MemberReducer] decides whether an event or action applies. This class only orders the side effects:
 *
 * - CE (credential storage) unlocked: the SQLDelight [LocalLedger] is the authority. Every own execution event is first
 *   appended to the DE journal (write-ahead), then applied to CE, then the DE copy is re-projected (PRD 6.3.7, 6.4).
 * - CE locked (Direct Boot): only the DE copy exists. It is judged with [Reconciler.reconcilePinned]; events wait in the
 *   DE journal and are merged idempotently after unlock. Session expiry/membership is never guessed while locked.
 * - Recovery paths only schedule (an overdue or interrupted ring gets an immediate OS trigger); the ringing service is
 *   started only from an alarm trigger (M0 contract, boot FGS limits).
 */
class EngineCore(
    private val ledgerAccess: () -> LocalLedger?,
    private val de: DirectBootStore,
    private val os: OsAlarmPort,
    private val ringing: RingingPort,
    private val env: EngineEnv,
    private val clock: Clock,
    private val newId: () -> String,
    private val log: EngineLog,
    private val optOuts: LocalOptOuts = MemoryOptOuts(),
) : RemoteApplier {
    data class EngineSession(val ns: String, val userId: String)

    data class NewAlarm(
        val title: String,
        val rule: ScheduleRule,
        val mode: RingingMode = RingingMode.SOUND,
        val snoozeMinutes: Int = Participation.DEFAULT_SNOOZE_MINUTES,
        /** The participation's sound (sound-plan 4): an [AlarmSound] id. */
        val sound: String = AlarmSound.DEFAULT,
    )

    // ------------------------------------------------------------------ session / alarm definitions

    /**
     * This install's local namespace (PRD 7.1 로컬 전용 원장), made with a local owner on first use. Its alarms ring here signed in
     * or not: alarms made before sign-in that were not moved to the account stay this device's (FR-003, design `migrate`).
     */
    fun session(ledger: LocalLedger): EngineSession {
        ledger.sessions().firstOrNull { it.account_id == null }?.let { return EngineSession(it.owner_ns, it.local_owner_id!!) }
        val owner = newId()
        val session = Session("local:$owner", owner, null, newId(), 0, null, null)
        ledger.saveSession(session)
        return EngineSession(session.owner_ns, owner)
    }

    /** The signed-in account's namespace (I3, `account:<userId>`), null while signed out. One account at a time. */
    fun accountSession(ledger: LocalLedger): EngineSession? =
        ledger.sessions().firstOrNull { it.account_id != null }?.let { EngineSession(it.owner_ns, it.account_id!!) }

    /** Every namespace that rings here, never mixed: the local one, then the account's. */
    private fun sessions(ledger: LocalLedger): List<EngineSession> = listOfNotNull(session(ledger), accountSession(ledger))

    /** The namespace holding [alarmId] (its definition or tombstone), null when none does. */
    private fun sessionOf(ledger: LocalLedger, alarmId: String): EngineSession? =
        sessions(ledger).firstOrNull { ledger.loadRecord(it.ns, alarmId) != null }

    /** The namespace holding [occurrenceId], with its row. */
    private fun occurrenceOf(ledger: LocalLedger, occurrenceId: String): Pair<EngineSession, Occurrence>? =
        sessions(ledger).firstNotNullOfOrNull { s -> ledger.occurrence(s.ns, occurrenceId)?.let { s to it } }

    /**
     * Signed in as [accountId] (I1 → I3): its namespace exists from now on, with this session's epoch and this installation's
     * device ID on the server ([deviceId]: whether this device receives is read with it) (PRD 6.4 세션: background receiving reads
     * the same store). Another account still here is ended first (A→B, never mixed). Its alarms arrive with the
     * sync; pending revocations and opt-outs the same account left at its last logout are still there and go first.
     */
    fun signIn(accountId: String, installationId: String, sessionEpoch: Long, deviceId: String? = null): Boolean {
        val ledger = ledgerAccess() ?: return false
        val ns = accountNs(accountId)
        accountSession(ledger)?.takeIf { it.ns != ns }?.let { endAccount(ledger, it, keepQueued = true, reason = "ACCOUNT_SWITCH") }
        val known = ledger.session(ns)
        val device = deviceId ?: known?.device_id
        if (known?.account_id == accountId && known.session_epoch == sessionEpoch && known.device_id == device) return true
        ledger.saveSession(Session(ns, null, accountId, installationId, sessionEpoch, known?.import_id, device))
        reconcileAll("SIGN_IN")
        log.event("SIGNED_IN", "epoch" to sessionEpoch)
        return true
    }

    /**
     * The account of namespace [ns] is over here (PRD 6.4 세션, 8 로그아웃 누수 — signed out, ended elsewhere, deleted): its rings
     * here end at once (not a dismissal), its reservations and Direct Boot copy go, then its namespace — drafts too; revocations and
     * opt-outs stay for the same account's next login unless [keepQueued] is false (a deleted account). The local namespace keeps
     * ringing. False while CE is locked.
     */
    fun endAccount(ns: String, keepQueued: Boolean = true): Boolean {
        val ledger = ledgerAccess() ?: return false
        val account = accountSession(ledger)?.takeIf { it.ns == ns }
        if (account != null) endAccount(ledger, account, keepQueued, "ENDED")
        else ledger.purgeNamespace(ns, keepQueued) // nothing of it rang here: its server rows only
        return true
    }

    /** The account's namespace this engine rings (null signed out) — what the session store is aligned with at start. */
    fun accountNamespace(): String? = ledgerAccess()?.let { accountSession(it)?.ns }

    private fun endAccount(ledger: LocalLedger, s: EngineSession, keepQueued: Boolean, reason: String) {
        val now = clock.now()
        val open = ledger.openOccurrences(s.ns)
        // DE first: before the first unlock after a reboot nothing of this account may come back.
        if (open.isNotEmpty()) {
            val snapshot = de.load()
            val marks = open.map { DeCancel(it.occurrence_id, ledger.planned(it).expiresAt.toEpochMilliseconds()) }
            de.save(snapshot.copy(cancelled = snapshot.cancelled.filterNot { c -> marks.any { it.occurrenceId == c.occurrenceId } } + marks))
        }
        open.forEach { os.disarm(it.occurrence_id); ringing.stop(it.occurrence_id, StopReason.CLOSED) }
        ledger.reservations(s.ns).forEach { os.disarm(it.occurrence_id) }
        ledger.purgeNamespace(s.ns, keepQueued)
        project(ledger, now)
        log.event("ACCOUNT_ENDED", "reason" to reason, "open" to open.size)
    }

    /**
     * Creates a personal alarm owned by this install, with [id] when the caller marked it beforehand (the 1-minute test).
     * Returns null while CE is locked (no definition edits before unlock).
     */
    fun createLocalAlarm(spec: NewAlarm, id: String? = null): String? {
        val ledger = ledgerAccess() ?: return null
        val s = session(ledger)
        val now = clock.now()
        val alarmId = id ?: newId()
        val definition = AlarmDefinition(alarmId, AlarmScope.PERSONAL, s.userId, null, spec.title, 1, ScheduleVersion(1, now, spec.rule))
        ledger.inTransaction {
            ledger.saveDefinition(s.ns, definition)
            ledger.saveConsent(s.ns, LocalConsent(Participation(alarmId, s.userId, true, 1, null, spec.snoozeMinutes, sound = spec.sound)))
            ledger.saveDeviceSetting(s.ns, DeviceAlarmSetting(alarmId, spec.mode.setting(), true), now)
        }
        reconcileAndApply(ledger, s, alarmId, now)
        project(ledger, now)
        log.event("ALARM_CREATED", "alarmId" to alarmId, "mode" to spec.mode.name, "oneTime" to spec.rule.isOneTime)
        return alarmId
    }

    /** Rule/title edit through the shared editor (new scheduleVersion only when the rule changes). */
    fun editLocalAlarm(alarmId: String, title: String, rule: ScheduleRule): Boolean {
        val ledger = ledgerAccess() ?: return false
        val s = sessionOf(ledger, alarmId) ?: return false
        val now = clock.now()
        val current = ledger.loadRecord(s.ns, alarmId)?.definition ?: return false
        val result = AlarmEditor.edit(current, current.revision, title, rule, now) as? EditResult.Accepted ?: return false
        if (result.newScheduleVersion) markCancelled(ledger, s, alarmId, now, includeStarted = false)
        saveEdit(ledger, s, result.definition, now)
        reconcileAndApply(ledger, s, alarmId, now)
        project(ledger, now)
        log.event("ALARM_EDITED", "alarmId" to alarmId, "scheduleVersion" to result.definition.scheduleVersion)
        return true
    }

    /**
     * Deletion closes future occurrences only; a ringing/snoozed one is finished by the user (PRD 6.3). Personal alarms only: a
     * group alarm is deleted on the server by its Owners and Admins (`GroupSchedulePort.delete`) and arrives here as a tombstone —
     * refused before anything is cancelled, so the Direct Boot copy never hears of a deletion that did not happen.
     */
    fun deleteLocalAlarm(alarmId: String): Boolean {
        val ledger = ledgerAccess() ?: return false
        val s = sessionOf(ledger, alarmId) ?: return false
        val now = clock.now()
        val current = ledger.loadRecord(s.ns, alarmId)?.definition?.takeIf { it.scope == AlarmScope.PERSONAL } ?: return false
        val result = AlarmEditor.delete(current, current.revision, now) as? EditResult.Accepted ?: return false
        markCancelled(ledger, s, alarmId, now, includeStarted = false)
        saveEdit(ledger, s, result.definition, now)
        reconcileAndApply(ledger, s, alarmId, now)
        project(ledger, now)
        log.event("ALARM_DELETED", "alarmId" to alarmId)
        return true
    }

    fun setRingingMode(alarmId: String, mode: RingingMode): Boolean {
        val ledger = ledgerAccess() ?: return false
        val s = sessionOf(ledger, alarmId) ?: return false
        val now = clock.now()
        val setting = ledger.deviceSetting(s.ns, alarmId) ?: DeviceAlarmSetting(alarmId, mode.setting(), true)
        ledger.saveDeviceSetting(s.ns, setting.copy(mode = mode.setting()), now)
        project(ledger, now)
        return true
    }

    /**
     * This device's receive switch (local copy of DeviceAlarmBinding). Off is the user's own local opt-out (PRD 6.4 마지막
     * 단락): the current ring/snooze of this alarm is closed too (tombstone, no fake dismissal, member state kept), unstarted
     * occurrences without member state are released so switching on again arms the same IDs; started ones never come back.
     */
    fun setReceiving(alarmId: String, enabled: Boolean): Boolean {
        val ledger = ledgerAccess() ?: return false
        val s = sessionOf(ledger, alarmId) ?: return false
        val now = clock.now()
        val was = ledger.deviceSetting(s.ns, alarmId)?.enabled ?: true
        val closed = switchHere(ledger, s, alarmId, enabled, now)
        // The account's alarm: this device's binding on the server follows (I3-5), else the next sync would set it back.
        if (isAccount(s)) ledger.session(s.ns)?.device_id?.let { device -> ledger.writeBinding(s.ns, alarmId, device, enabled, newId(), now, wasEnabled = was) }
        reconcileAndApply(ledger, s, alarmId, now)
        project(ledger, now)
        log.event("RECEIVE_SWITCH", "alarmId" to alarmId, "enabled" to enabled, "closedStarted" to closed)
        return true
    }

    /** The receive switch of [alarmId] here set to [enabled] ([setReceiving], or this device's binding from the server). Returns how many started rings it closed. */
    private fun switchHere(ledger: LocalLedger, s: EngineSession, alarmId: String, enabled: Boolean, now: Instant): Int {
        val setting = ledger.deviceSetting(s.ns, alarmId) ?: DeviceAlarmSetting(alarmId, RingingModeSetting.SOUND, enabled)
        if (!enabled) markCancelled(ledger, s, alarmId, now, includeStarted = true)
        val closed = ledger.inTransaction {
            ledger.saveDeviceSetting(s.ns, setting.copy(enabled = enabled), now)
            if (enabled) emptyList() else ledger.cancelStartedForOptOut(s.ns, alarmId, s.userId, now)
        }
        closed.forEach { release(ledger, s, it, now) }
        return closed.size
    }

    private fun isAccount(s: EngineSession) = s.ns.startsWith(ACCOUNT_NS)

    // ------------------------------------------------------------------ I3-5: alarms made before sign-in, moved to the account (FR-003)

    /**
     * Moving [alarmIds] — this install's personal alarms — to the signed-in account: one `POST /imports` queued. They ring here as
     * before until the server answered ([importAnswered]: ownership moves after it). Returns how many are on their way (an alarm
     * already in an open import is not queued twice); 0 signed out or while CE is locked.
     */
    fun moveToAccount(alarmIds: Set<String>): Int {
        val ledger = ledgerAccess() ?: return 0
        val account = accountSession(ledger) ?: return 0
        val local = session(ledger)
        val moving = ledger.importing(account.ns).keys
        val alarms = alarmIds.filter { it !in moving }.mapNotNull { id ->
            ledger.loadRecord(local.ns, id)?.definition?.takeIf { it.scope == AlarmScope.PERSONAL && !it.isDeleted }?.let { d ->
                val r = d.schedule.rule
                // PRD rev 11: the snooze length and sound chosen here go with it and become the account's participation.
                ImportAlarm(id, d.title, d.scheduleVersion, d.schedule.effectiveAt, ScheduleRuleDto(r.localTime, r.weekdays.bits, r.zoneId, r.startDate, r.endDate, r.enabled),
                    ledger.wantedSnoozeMinutes(local.ns, id, local.userId), ledger.wantedSound(local.ns, id, local.userId))
            }
        }
        if (alarms.isEmpty()) return 0
        ledger.queueImport(account.ns, newId(), alarms, clock.now())
        log.event("IMPORT_QUEUED", "alarms" to alarms.size)
        return alarms.size
    }

    // ------------------------------------------------------------------ I3-5: the 409 comparison (design/final 충돌)

    /** A change of the account's alarm kept to compare ([draft]: its base and mine) with the alarm as the server has it now ([latest]). */
    data class Comparison(val draft: DefinitionDraft, val latest: AlarmDefinition)

    /** The comparison kept for [alarmId]; null when there is none, or while CE is locked. */
    fun comparison(alarmId: String): Comparison? {
        val ledger = ledgerAccess() ?: return null
        val s = accountSession(ledger) ?: return null
        if (alarmId !in ledger.conflicted(s.ns)) return null
        val draft = ledger.draft(s.ns, alarmId) ?: return null
        val latest = ledger.loadRecord(s.ns, alarmId)?.definition?.takeIf { !it.isDeleted } ?: return null
        return Comparison(draft, latest)
    }

    /**
     * 고른 대로 저장: [merged] on the latest revision (DraftPolicy.resolved) — a personal alarm's applies here at once and goes as a
     * write, a group's goes as a draft (never applied here). The comparison ends. False when there is none any more.
     */
    fun resolveComparison(alarmId: String, merged: DraftContent): Boolean {
        val ledger = ledgerAccess() ?: return false
        val s = accountSession(ledger) ?: return false
        val c = comparison(alarmId) ?: return false
        val now = clock.now()
        when (c.latest.scope) {
            AlarmScope.PERSONAL -> {
                val edited = if (DraftContent.of(c.latest) == merged) null
                    else AlarmEditor.edit(c.latest, c.latest.revision, merged.title, merged.rule, now) as? EditResult.Accepted ?: return false
                if (edited?.newScheduleVersion == true) markCancelled(ledger, s, alarmId, now, includeStarted = false)
                ledger.inTransaction {
                    ledger.dropDraft(s.ns, alarmId)
                    edited?.let { saveEdit(ledger, s, it.definition, now) }
                }
            }
            AlarmScope.GROUP -> ledger.queueGroupDraft(s.ns, DraftPolicy.resolved(c.draft, c.latest, merged, newId(), now), now)
        }
        reconcileAndApply(ledger, s, alarmId, now)
        project(ledger, now)
        log.event("COMPARISON_RESOLVED", "alarmId" to alarmId)
        return true
    }

    /** 최신 그대로 두기: my change goes, the latest stays. */
    fun keepLatest(alarmId: String): Boolean {
        val ledger = ledgerAccess() ?: return false
        val s = accountSession(ledger) ?: return false
        if (alarmId !in ledger.conflicted(s.ns)) return false
        ledger.dropDraft(s.ns, alarmId)
        log.event("COMPARISON_KEPT_LATEST", "alarmId" to alarmId)
        return true
    }

    /** This install's alarms on the 오늘 list's terms (the sign-in's question which to move, design `SH.migrate`); null while CE is locked. */
    fun localAlarmSummaries(hidden: Set<String> = emptySet()): List<AlarmSummary>? {
        val ledger = ledgerAccess() ?: return null
        return summaries(ledger, session(ledger), hidden).filter { it.definition.scope == AlarmScope.PERSONAL }
    }

    /**
     * `POST /imports` answered for the account [userId] ([mappings]: each local ID with the account's ID and revision). Under the
     * same ID (the server kept the local UUID, as it does when it is free) the alarm moves here as it is — its rings, reservations
     * and history with it ([LocalLedger.moveAlarm]); what changed here since the import was sent then goes as a write. Under
     * another ID the server made a new alarm: this install's copy is deleted the usual way, the account's comes with the sync.
     * False when it cannot be applied now (CE locked, another account here, the import not open any more).
     */
    fun importAnswered(userId: String, outboxId: Long, mappings: List<Pair<String, Pair<String, Long>>>): Boolean {
        val ledger = ledgerAccess() ?: return false
        val account = accountSession(ledger)?.takeIf { it.userId == userId } ?: return false
        val sent = ledger.openImport(account.ns, outboxId) ?: return false
        val local = session(ledger)
        val now = clock.now()
        mappings.forEach { (localId, target) ->
            val alarmId = target.first
            val imported = sent.alarms.firstOrNull { it.localAlarmId == localId } ?: return@forEach
            if (alarmId == localId) adopt(ledger, local, account, localId, imported, now)
            else ledger.loadRecord(local.ns, localId)?.definition?.takeIf { !it.isDeleted }?.let { deleteLocalAlarm(localId) }
        }
        ledger.completeImport(account.ns, outboxId)
        project(ledger, now)
        log.event("IMPORTED", "alarms" to mappings.size, "kept" to mappings.count { it.first == it.second.first })
        return true
    }

    /**
     * This install's alarm [alarmId] is the account's now: moved as it is (its open occurrence rows keep their IDs: one namespace
     * holds them), at the revision the import made it (1) — not the one the answer says (I3-5 review A2: a retry of the import's
     * key answers with the alarm as it is now, maybe changed on the web; that comes with the sync as newer). Changed here (or
     * deleted) since it was sent as [imported]: that goes as a write on 1, the imported content its base — in the same
     * transaction as the move (review A4).
     */
    private fun adopt(ledger: LocalLedger, local: EngineSession, account: EngineSession, alarmId: String, imported: ImportAlarm, now: Instant) {
        if (ledger.tombstoned(account.ns, alarmId)) return dropDeletedImport(ledger, local, alarmId, now)
        val moved = ledger.inTransaction {
            val serverCopy = ledger.loadConsent(account.ns, alarmId, account.userId) != null
            if (!ledger.moveAlarm(local.ns, local.userId, account.ns, account.userId, alarmId, IMPORTED_REVISION, now)) return@inTransaction false
            changedSinceImport(ledger, ledger.loadRecord(account.ns, alarmId)?.definition, imported)?.let { here ->
                ledger.writePersonal(account.ns, here, newId(), now, baseContent = contentOf(imported), baseVersion = imported.scheduleVersion, baseRevision = IMPORTED_REVISION)
            }
            if (!serverCopy) preferencesSinceImport(ledger, account, alarmId, imported, now)
            true
        }
        if (!moved) return
        reconcileAndApply(ledger, account, alarmId, now)
        log.event("ALARM_MOVED", "alarmId" to alarmId)
    }

    /**
     * The import's answer came after the account's tombstone of [alarmId] (the answer lost, the web deleted it meanwhile): this
     * install's copy goes — its current ring or snooze ends (not a dismissal), its reservations and the Direct Boot copy's
     * marks with the deletion.
     */
    private fun dropDeletedImport(ledger: LocalLedger, local: EngineSession, alarmId: String, now: Instant) {
        val here = ledger.loadRecord(local.ns, alarmId)?.definition?.takeIf { !it.isDeleted } ?: return
        closeStarted(ledger, local, alarmId, now)
        val deleted = AlarmEditor.delete(here, here.revision, now) as? EditResult.Accepted ?: return
        markCancelled(ledger, local, alarmId, now, includeStarted = false)
        ledger.saveDefinition(local.ns, deleted.definition)
        reconcileAndApply(ledger, local, alarmId, now)
        log.event("IMPORT_DELETED_ELSEWHERE", "alarmId" to alarmId)
    }

    /**
     * PRD rev 11: the import carried the snooze length and sound chosen here; one changed on this device since it was sent goes on as
     * a participation write on the import's revision (an older import without them: nothing to compare). Only when the move took
     * this install's copy as it is: when the server's copy was here first, the move kept it and already queued the choices made
     * here against it (LocalLedger.moveAlarm) — comparing that server copy with the import would queue the server's values over them.
     */
    private fun preferencesSinceImport(ledger: LocalLedger, account: EngineSession, alarmId: String, imported: ImportAlarm, now: Instant) {
        val minutes = imported.snoozeMinutes ?: return
        val mine = ledger.loadConsent(account.ns, alarmId, account.userId)?.confirmed ?: return
        val sound = mine.sound.takeIf { it != (imported.sound ?: AlarmSound.DEFAULT) }
        if (mine.snoozeMinutes != minutes || sound != null) ledger.writePreferences(account.ns, alarmId, account.userId, mine.snoozeMinutes, sound, newId(), now)
    }

    /** [here] when it is not what the import sent ([imported]): changed or deleted on this device since. */
    private fun changedSinceImport(ledger: LocalLedger, here: AlarmDefinition?, imported: ImportAlarm?): AlarmDefinition? =
        here?.takeIf { imported != null && (it.isDeleted || ledger.contentOf(it) != contentOf(imported)) }

    private fun contentOf(imported: ImportAlarm) = AlarmWrite.Content(imported.title, imported.schedule)

    private fun contentOf(d: DraftContent) = d.rule.let { r -> AlarmWrite.Content(d.title, ScheduleRuleDto(r.localTime, r.weekdays.bits, r.zoneId, r.startDate, r.endDate, r.enabled)) }

    /**
     * An account alarm whose ID is one of this install's alarms reached the sync before the import's answer (the answer lost, or
     * a later login of the same account): it is that alarm, imported — moved here before the server's definition is taken, so the
     * two never ring side by side. What changed here since the import was sent goes on as a write.
     */
    private fun adoptFromLocal(ledger: LocalLedger, account: EngineSession, alarmId: String, now: Instant): AlarmDefinition? {
        val local = session(ledger)
        val here = ledger.loadRecord(local.ns, alarmId)?.definition ?: return null
        val imported = ledger.importing(account.ns)[alarmId]
        val serverCopy = ledger.loadConsent(account.ns, alarmId, account.userId) != null
        // At the revision the import made it (1): the server's definition is then taken when newer, as any.
        if (!ledger.moveAlarm(local.ns, local.userId, account.ns, account.userId, alarmId, IMPORTED_REVISION, now)) return null
        log.event("ALARM_MOVED", "alarmId" to alarmId, "by" to "SYNC")
        // The snooze length and sound changed here since the import was sent go too: the late answer finds the alarm moved.
        if (imported != null && !serverCopy) preferencesSinceImport(ledger, account, alarmId, imported, now)
        return changedSinceImport(ledger, here.copy(ownerUserId = account.userId), imported)
    }

    /**
     * A personal alarm's change made here: this install's applies here only; the account's applies here at once and goes to the
     * server ([LocalLedger.writePersonal], I3-5 FR-015 — 로컬 반영·대기 표시, a 409 becomes a draft to compare).
     */
    private fun saveEdit(ledger: LocalLedger, s: EngineSession, definition: AlarmDefinition, now: Instant) {
        if (isAccount(s)) check(ledger.writePersonal(s.ns, definition, newId(), now)) { "not the account's personal alarm" }
        else ledger.saveDefinition(s.ns, definition)
    }

    /** The current ring or snooze of [alarmId] here ends — not a dismissal (a LOCAL_OPT_OUT tombstone, the member state kept). */
    private fun closeStarted(ledger: LocalLedger, s: EngineSession, alarmId: String, now: Instant): Int {
        markCancelled(ledger, s, alarmId, now, includeStarted = true)
        val closed = ledger.cancelStartedForOptOut(s.ns, alarmId, s.userId, now)
        closed.forEach { release(ledger, s, it, now) }
        return closed.size
    }

    /**
     * The personal on/off switch (FR-001 비활성화): a new schedule version with the rule switched (PRD 7.1, cancelled IDs are
     * never regenerated). Switching on a one-time alarm whose time has passed moves it to that time today or tomorrow, so
     * on means it rings. Off also closes this alarm's current ring or snooze here, like the receive switch (design
     * `toggleAlarm` clears it; tombstone, no fake dismissal). Group alarms are not switched here (participation, A4).
     */
    fun setAlarmEnabled(alarmId: String, enabled: Boolean): Boolean {
        val ledger = ledgerAccess() ?: return false
        val s = sessionOf(ledger, alarmId) ?: return false
        val now = clock.now()
        val current = ledger.loadRecord(s.ns, alarmId)?.definition ?: return false
        if (current.scope != AlarmScope.PERSONAL || current.isDeleted) return false
        val before = current.schedule.rule
        val rule = if (enabled && before.isOneTime) before.copy(enabled = true, startDate = nextOneTimeDate(before, now)) else before.copy(enabled = enabled)
        if (rule != before) {
            val result = AlarmEditor.edit(current, current.revision, current.title, rule, now) as? EditResult.Accepted ?: return false
            markCancelled(ledger, s, alarmId, now, includeStarted = !enabled)
            val closed = ledger.inTransaction {
                saveEdit(ledger, s, result.definition, now)
                if (enabled) emptyList() else ledger.cancelStartedForOptOut(s.ns, alarmId, s.userId, now)
            }
            closed.forEach { release(ledger, s, it, now) }
        }
        reconcileAndApply(ledger, s, alarmId, now)
        project(ledger, now)
        log.event("ALARM_SWITCH", "alarmId" to alarmId, "enabled" to enabled)
        return true
    }

    /** The one-time rule's own date while its time is still ahead, else that wall time today or, if passed, tomorrow. */
    private fun nextOneTimeDate(rule: ScheduleRule, now: Instant): LocalDate {
        val zone = rule.zone
        fun at(date: LocalDate) = WallTime.toInstant(date.atTime(rule.localTime), zone)
        if (!rule.isPast(now)) return rule.startDate
        val today = now.toLocalDateTime(zone).date
        return if (at(today) > now) today else today.plus(1, DateTimeUnit.DAY)
    }

    // ------------------------------------------------------------------ the editor (A3)

    /**
     * A personal alarm as the editor edits it: definition, how this device rings it, snooze length, its sound. [spent]: a one-time
     * alarm whose one ring is behind it ([AlarmSummary.spent]) — the editor takes it as off, as 오늘 shows it (DI-05 review).
     */
    data class LocalAlarm(val definition: AlarmDefinition, val mode: RingingMode, val snoozeMinutes: Int, val sound: String = AlarmSound.DEFAULT, val spent: Boolean = false)

    fun localAlarm(alarmId: String): LocalAlarm? {
        val ledger = ledgerAccess() ?: return null
        val s = sessionOf(ledger, alarmId) ?: return null
        val definition = ledger.loadRecord(s.ns, alarmId)?.definition?.takeIf { !it.isDeleted && it.scope == AlarmScope.PERSONAL } ?: return null
        val minutes = ledger.wantedSnoozeMinutes(s.ns, alarmId, s.userId) ?: Participation.DEFAULT_SNOOZE_MINUTES // the last chosen, on its way or not
        val open = ledger.openOccurrences(s.ns).any { it.alarm_id == alarmId && it.desired_at_ms != null }
        return LocalAlarm(definition, mode(ledger, s, alarmId), minutes, ledger.wantedSound(s.ns, alarmId, s.userId) ?: AlarmSound.DEFAULT,
            spent(definition, open, clock.now()))
    }

    /** DI-05: personal, on in its rule, one-time with its wall time behind [now], and nothing open for it here. */
    private fun spent(definition: AlarmDefinition, open: Boolean, now: Instant): Boolean =
        definition.scope == AlarmScope.PERSONAL && !open && definition.schedule.rule.let { it.enabled && it.isPast(now) }

    /**
     * Saves the editor's personal alarm on this device: the definition through the shared editor (a new schedule version
     * only when the rule changed), this device's ringing mode and the snooze length in one transaction; one reconcile at the end.
     * Local first (FR-015): no server write is waited for. [reedit]: 다시 편집 from the account alarm's comparison (I3-5 review
     * Medium 3) — the change goes on the base the comparison's mine started from (DraftPolicy.reedit: the server compares it
     * again) and the comparison ends meanwhile; the same as the latest, there is nothing to compare any more. Returns the alarm
     * ID, null when refused (locked, gone, invalid).
     */
    fun saveLocalAlarm(alarmId: String?, spec: NewAlarm, reedit: Boolean = false): String? {
        // Signed in, a new personal alarm is born here (it rings at once, FR-015) and moves to the account by the import, which
        // keeps its ID (I3-5).
        if (alarmId == null) return createLocalAlarm(spec)?.also { moveToAccount(setOf(it)) }
        val ledger = ledgerAccess() ?: return null
        val s = sessionOf(ledger, alarmId) ?: return null
        val now = clock.now()
        val current = ledger.loadRecord(s.ns, alarmId)?.definition ?: return null
        if (current.scope != AlarmScope.PERSONAL || current.isDeleted) return null
        if (spec.snoozeMinutes !in Participation.SNOOZE_MINUTES || !AlarmSound.isWellFormed(spec.sound)) return null
        // A sound chosen here is one this version knows; one kept as it was may be from a newer version (it rings the fallback here).
        if (!AlarmSound.isKnown(spec.sound) && spec.sound != ledger.wantedSound(s.ns, alarmId, s.userId)) return null
        val edited = if (current.title != spec.title || current.schedule.rule != spec.rule) {
            AlarmEditor.edit(current, current.revision, spec.title, spec.rule, now) as? EditResult.Accepted ?: return null
        } else null
        val compared = ledger.takeIf { reedit && isAccount(s) && alarmId in it.conflicted(s.ns) }?.draft(s.ns, alarmId)?.takeIf { it.base != null }
        // The DE copy hears of the cancelled occurrences first (as on every edit path), then one CE transaction (A3 review L1).
        if (edited?.newScheduleVersion == true) markCancelled(ledger, s, alarmId, now, includeStarted = false)
        ledger.inTransaction {
            compared?.let { ledger.dropDraft(s.ns, alarmId) }
            edited?.let {
                if (compared == null) saveEdit(ledger, s, it.definition, now)
                else check(ledger.writePersonal(s.ns, it.definition, newId(), now, baseContent = contentOf(compared.base!!), baseRevision = compared.baseRevision)) {
                    "not the account's personal alarm"
                }
            }
            val setting = ledger.deviceSetting(s.ns, alarmId) ?: DeviceAlarmSetting(alarmId, spec.mode.setting(), true)
            ledger.saveDeviceSetting(s.ns, setting.copy(mode = spec.mode.setting()), now)
            ledger.loadConsent(s.ns, alarmId, s.userId)?.let { consent ->
                when {
                    // The account's: the participation's, a write the server takes (D6); it applies with its answer (I3-5). Compared
                    // with the last one chosen: one on its way may be followed by a choice back to the confirmed length.
                    isAccount(s) -> {
                        val soundChanged = ledger.wantedSound(s.ns, alarmId, s.userId) != spec.sound
                        if (soundChanged || ledger.wantedSnoozeMinutes(s.ns, alarmId, s.userId) != spec.snoozeMinutes) {
                            ledger.writePreferences(s.ns, alarmId, s.userId, spec.snoozeMinutes, spec.sound.takeIf { soundChanged }, newId(), now)
                        }
                    }
                    consent.confirmed.snoozeMinutes == spec.snoozeMinutes && consent.confirmed.sound == spec.sound -> Unit
                    else -> ledger.saveConsent(s.ns, consent.copy(confirmed = consent.confirmed.copy(snoozeMinutes = spec.snoozeMinutes, sound = spec.sound)))
                }
            }
        }
        reconcileAndApply(ledger, s, alarmId, now)
        project(ledger, now)
        log.event("ALARM_SAVED", "alarmId" to alarmId, "mode" to spec.mode.name, "snooze" to spec.snoozeMinutes, "sound" to spec.sound)
        return alarmId
    }

    // ------------------------------------------------------------------ what the screens show (A2 오늘)

    /** One alarm as the 오늘 screen shows it; every field is read from the ledger, nothing is planned here. */
    data class AlarmSummary(
        val definition: AlarmDefinition,
        /** Whether it may ring here: its receive switch here and, for the account's alarms, this device's receiving (I3-4 review L1). */
        val receiving: Boolean,
        /** Group alarms: this member opted in and did not opt out here since, or chose to by a join still on its way (always true for personal ones). */
        val optedIn: Boolean,
        /** The earliest open occurrence on this device (armed or snooze-armed); null = it will not ring here. */
        val next: NextOccurrence?,
        /** A re-consent the server did not take (재동의 미반영) until the next explicit save. */
        val consentRejected: Boolean = false,
        /** A consent turned on here that the server has not taken yet. */
        val consentProvisional: Boolean = false,
        /** What other members may do to mine: confirmed and not being revoked, or waiting for the server (A8 계정·설정). */
        val remoteAllowed: Set<ActionType> = emptySet(),
        /** Group alarms: how far my own dismiss and snooze reach: the scope while its consent is on, else this user's devices (as the editor reads it). */
        val dismissScope: ActionScope = ActionScope.SELF_DEVICES,
        val snoozeScope: ActionScope = ActionScope.SELF_DEVICES,
        /** A change made here not on the server yet (I3-5: 저장 대기). */
        val waiting: Boolean = false,
        /** A change made here met a newer one on the server: the latest rings, the comparison waits (I3-5: 비교 필요). */
        val conflict: Boolean = false,
        /**
         * A personal one-time alarm whose one ring is behind it (dismissed, ended by itself, missed or closed): on in its rule but
         * nothing left to ring here, so 오늘 shows it off (DI-05) and its switch moves it ahead ([setAlarmEnabled]). The rule is not
         * rewritten: every device of an account alarm would send that change at once.
         */
        val spent: Boolean = false,
    )

    /** [failed]: the OS refused this reservation (적용 실패); [snoozeCount]: own + remote so far. */
    data class NextOccurrence(val at: Instant, val snoozed: Boolean, val snoozeCount: Int, val failed: Boolean)

    /** Live (not deleted) alarms except [hidden] ones (test rings), in ledger order; null while CE is still locked. */
    fun alarmSummaries(hidden: Set<String> = emptySet()): List<AlarmSummary>? {
        val ledger = ledgerAccess() ?: return null
        return sessions(ledger).flatMap { s -> summaries(ledger, s, hidden) }
    }

    private fun summaries(ledger: LocalLedger, s: EngineSession, hidden: Set<String>): List<AlarmSummary> {
        val now = clock.now()
        val open = ledger.openOccurrences(s.ns).filter { it.desired_at_ms != null }.groupBy { it.alarm_id }
        // This install's alarms on their way to the account wait for the server too (I3-5).
        val moving = if (isAccount(s)) emptySet() else accountSession(ledger)?.let { ledger.importing(it.ns).keys }.orEmpty()
        val conflicted = if (isAccount(s)) ledger.conflicted(s.ns) else emptySet()
        return ledger.alarmIds(s.ns).filter { it !in hidden }.mapNotNull { id ->
            val definition = ledger.loadRecord(s.ns, id)?.definition?.takeIf { !it.isDeleted } ?: return@mapNotNull null
            val row = open[id]?.minByOrNull { it.desired_at_ms!! }
            val next = row?.let {
                NextOccurrence(Instant.fromEpochMilliseconds(it.desired_at_ms!!), it.desired_state == "SNOOZE_ARMED",
                    ledger.loadMember(s.ns, it.occurrence_id, s.userId)?.totalSnoozeCount ?: 0, it.applied_state == AppliedState.FAILED.name)
            }
            val consent = ledger.loadConsent(s.ns, id, s.userId)
            val allowed = consent?.let { c -> ActionType.entries.filter { t -> (c.confirmed.allows(t) && t !in c.pendingRevoke) || t in c.pendingGrant?.types.orEmpty() }.toSet() }
            AlarmSummary(definition, ledger.deviceSetting(s.ns, id)?.enabled != false && receives(ledger, s), joined(ledger, s, definition, consent) || ledger.wantedParticipating(s.ns, id) == true, next,
                consent?.unmet?.isNotEmpty() == true, consent?.pendingGrant != null, allowed.orEmpty(), scopeHere(consent, ActionType.DISMISS), scopeHere(consent, ActionType.SNOOZE),
                (isAccount(s) && ledger.writePending(s.ns, id)) || id in moving, id in conflicted,
                spent = spent(definition, next != null, now))
        }
    }

    private fun scopeHere(consent: LocalConsent?, type: ActionType) = consent?.takeIf { it.allows(type) }?.confirmed?.scope(type) ?: ActionScope.SELF_DEVICES

    // ------------------------------------------------------------------ my part in a group alarm (A4)

    /** A group alarm as its editor shows it: the confirmed definition, my consent copy, an opt-out from here, how it rings here. */
    data class GroupAlarm(
        val definition: AlarmDefinition, val consent: LocalConsent, val optedOutHere: Boolean, val mode: RingingMode, val wanted: ParticipationUpdate? = null,
        /** The sound last chosen (sound-plan 4), on its way or not, and this phone's own sound for it (sound-plan 6). */
        val sound: String = AlarmSound.DEFAULT, val deviceSound: DeviceSound? = null,
    ) {
        /** Joined as far as this device's choice goes: the last write still open says so ([wanted]), else confirmed opted in and no unsent opt-out. Whether it rings: [joined]. */
        val optedIn: Boolean get() = wanted?.optedIn ?: (consent.confirmed.optedIn && !optedOutHere)
        /** A join not answered yet: taking part as chosen here, not on the server — unlike my settings changed while joined. */
        val joining: Boolean get() = wanted?.optedIn == true && (!consent.confirmed.optedIn || optedOutHere)
    }

    // ------------------------------------------------------------------ this phone's own sound (sound-plan 6)

    /** This phone's own sound for [alarmId]; null with none, or while CE is locked. */
    fun deviceSound(alarmId: String): DeviceSound? {
        val ledger = ledgerAccess() ?: return null
        val s = sessionOf(ledger, alarmId) ?: return null
        return ledger.deviceSound(s.ns, alarmId)
    }

    /**
     * Sets this phone's own sound for [alarmId] (null [uri]: none any more), already checked to open. Local only, never a server
     * write; the Direct Boot copy learns that there is one (so the fallback rings before unlock). False when the alarm is not here.
     */
    fun setDeviceSound(alarmId: String, uri: String?, title: String?): Boolean {
        val ledger = ledgerAccess() ?: return false
        val s = sessionOf(ledger, alarmId) ?: return false
        val current = ledger.deviceSound(s.ns, alarmId)
        // The same choice saved again (the editor saves what it read) changes nothing, a missing mark included: the next check decides.
        if (current?.uri == uri && (uri == null || current?.title == title)) return true
        if (!ledger.setDeviceSound(s.ns, alarmId, uri, title)) return false
        project(ledger, clock.now())
        log.event("DEVICE_SOUND_SET", "alarmId" to alarmId, "set" to (uri != null))
        return true
    }

    /**
     * Checks every alarm's own sound here (on the way to the front and at reconcile): [open] answers its current title, or null when
     * it cannot be opened. One that cannot, or whose title is not the one picked (another file behind the same media id after a
     * re-index or a device-to-device move), is marked missing: it rings the fallback, and the editor says so. Nothing is deleted.
     */
    fun checkDeviceSounds(open: (String) -> String?) {
        val ledger = ledgerAccess() ?: return
        for (s in sessions(ledger)) for (d in ledger.deviceSounds(s.ns)) {
            val title = open(d.uri)
            val missing = title == null || (d.title != null && title != d.title)
            if (missing != d.missing) {
                ledger.markDeviceSoundMissing(s.ns, d.alarmId, missing)
                log.event("DEVICE_SOUND_CHECKED", "alarmId" to d.alarmId, "missing" to missing)
            }
        }
    }

    fun groupAlarm(alarmId: String): GroupAlarm? {
        val ledger = ledgerAccess() ?: return null
        val s = sessionOf(ledger, alarmId) ?: return null
        adoptLegacyOptOut(ledger, s, alarmId, clock.now())
        return groupAlarm(ledger, s, alarmId)
    }

    private fun groupAlarm(ledger: LocalLedger, s: EngineSession, alarmId: String): GroupAlarm? {
        val definition = ledger.loadRecord(s.ns, alarmId)?.definition?.takeIf { !it.isDeleted && it.scope == AlarmScope.GROUP } ?: return null
        // No participation from the server yet: not joined, nothing allowed (PRD 7.1 defaults).
        val consent = ledger.loadConsent(s.ns, alarmId, s.userId) ?: LocalConsent(Participation(alarmId, s.userId, false, 0, null))
        return GroupAlarm(definition, consent, ledger.optOutPending(s.ns, alarmId), mode(ledger, s, alarmId), ledger.wantedParticipation(s.ns, alarmId),
            ledger.wantedSound(s.ns, alarmId, s.userId) ?: AlarmSound.DEFAULT, ledger.deviceSound(s.ns, alarmId))
    }

    /**
     * Others may no longer [types] me in this alarm (FR-025): blocked here and queued fail-safe in one transaction
     * ([LocalLedger.revokeConsentLocally], s1-verification 10). A provisional grant of a type goes the same way — it may be in
     * flight already, so it is revoked, not dropped. Returns the types revoked (none when none was on), null while locked.
     */
    fun revokeConsent(alarmId: String, types: Set<ActionType>): Set<ActionType>? {
        val ledger = ledgerAccess() ?: return null
        val s = sessionOf(ledger, alarmId) ?: return null
        groupAlarm(ledger, s, alarmId) ?: return null
        return revokeOn(ledger, s, alarmId, types).also { log.event("CONSENT_REVOKED", "alarmId" to alarmId, "types" to it.joinToString { t -> t.name }) }
    }

    private fun revokeOn(ledger: LocalLedger, s: EngineSession, alarmId: String, types: Set<ActionType>): Set<ActionType> {
        val consent = ledger.loadConsent(s.ns, alarmId, s.userId) ?: return emptySet()
        val on = types.filter { consent.allows(it) || it in consent.pendingGrant?.types.orEmpty() }.toSet()
        if (on.isNotEmpty()) ledger.revokeConsentLocally(s.ns, alarmId, s.userId, on, newId(), clock.now())
        return on
    }

    /**
     * Leaving a group alarm from this device (FR-008): it stops here at once — its current ring or snooze is closed as by the
     * receive switch (tombstone, no fake dismissal), unstarted occurrences are released — and both remote consents are
     * revoked with it (참여 끄기 = 동의 철회, s1-verification 3; re-joining never brings them back). The leave itself waits in the
     * ledger as an opt-out row ([LocalLedger.queueOptOut], sent after the revokes; the server value may still win, D6), queued in
     * the same transaction as the revokes. Returns the consent types revoked, null when refused or not joined.
     */
    fun optOut(alarmId: String): Set<ActionType>? {
        val ledger = ledgerAccess() ?: return null
        val s = sessionOf(ledger, alarmId) ?: return null
        val now = clock.now()
        val group = groupAlarm(ledger, s, alarmId)?.takeIf { it.optedIn } ?: return null
        return settleOptOut(ledger, s, alarmId, group.consent.confirmed, now)
    }

    /**
     * What leaving does, DE first then one CE transaction: this alarm's current ring or snooze closed here, the opt-out queued on
     * [confirmed], both consents revoked, started occurrences closed; then unstarted ones are released. A revoke only for what is
     * still on, a close only for what is still open.
     */
    private fun settleOptOut(ledger: LocalLedger, s: EngineSession, alarmId: String, confirmed: Participation, now: Instant): Set<ActionType> {
        markCancelled(ledger, s, alarmId, now, includeStarted = true)
        val (revoked, closed) = ledger.inTransaction {
            val revoked = revokeOn(ledger, s, alarmId, ActionType.entries.toSet())
            ledger.queueOptOut(s.ns, confirmed, newId(), now)
            revoked to ledger.cancelStartedForOptOut(s.ns, alarmId, s.userId, now)
        }
        closed.forEach { release(ledger, s, it, now) }
        reconcileAndApply(ledger, s, alarmId, now)
        project(ledger, now)
        log.event("OPTED_OUT", "alarmId" to alarmId, "revoked" to revoked.size, "closedStarted" to closed.size)
        return revoked
    }

    /**
     * An opt-out an older version kept in app preferences ([LocalOptOuts], before v9; its consents and ring may not have been
     * finished — A4 review M1) is moved into the ledger on the next full reconcile or read of that alarm: finished and queued
     * like a new one while the server still has this member joined, then the old mark goes. A mark of a leave the server already
     * has, or one already queued, just goes.
     */
    private fun adoptLegacyOptOut(ledger: LocalLedger, s: EngineSession, alarmId: String, now: Instant) {
        if (!optOuts.contains(s.ns, alarmId)) return
        val confirmed = ledger.loadConsent(s.ns, alarmId, s.userId)?.confirmed
        val queue = confirmed?.optedIn == true && !ledger.optOutPending(s.ns, alarmId)
        if (queue) settleOptOut(ledger, s, alarmId, confirmed!!, now)
        optOuts.remove(s.ns, alarmId)
        log.event("OPT_OUT_ADOPTED", "alarmId" to alarmId, "queued" to queue)
    }

    /**
     * Joining again before the leave was sent: the server still has this member opted in, so ending the unsent opt-out is all
     * it takes ([LocalLedger.cancelOptOut]). Released occurrences come back with the same IDs, closed ones do not; revoked
     * consents stay revoked. False when there is no such opt-out or it was tried already (joining is then the server's write, [joinGroupAlarm]).
     */
    fun cancelOptOut(alarmId: String): Boolean {
        val ledger = ledgerAccess() ?: return false
        val s = sessionOf(ledger, alarmId) ?: return false
        val now = clock.now()
        val group = groupAlarm(ledger, s, alarmId) ?: return false
        if (!group.optedOutHere || !group.consent.confirmed.optedIn) return false
        if (!ledger.cancelOptOut(s.ns, alarmId)) return false
        reconcileAndApply(ledger, s, alarmId, now)
        project(ledger, now)
        log.event("OPT_OUT_CANCELLED", "alarmId" to alarmId)
        return true
    }

    /**
     * Joining the group alarm [alarmId] (FR-008 opt-in): it goes to the server ([LocalLedger.writeJoin]) — offline it waits in the
     * outbox, 저장 대기 — and it rings only once the answer confirmed it. False with no account (nothing to join on) or no such alarm.
     */
    fun joinGroupAlarm(alarmId: String, wish: JoinWish = JoinWish()): Boolean {
        val ledger = ledgerAccess() ?: return false
        val s = sessionOf(ledger, alarmId)?.takeIf { isAccount(it) } ?: return false
        groupAlarm(ledger, s, alarmId) ?: return false
        val now = clock.now()
        if (!ledger.writeJoin(s.ns, alarmId, s.userId, newId(), now, wish)) return false
        project(ledger, now)
        log.event("JOIN_QUEUED", "alarmId" to alarmId)
        return true
    }

    /** Turned off while its join is still open ([LocalLedger.writeJoinWithdrawn]): it does not ring when that join's answer comes. */
    fun withdrawJoin(alarmId: String): Boolean {
        val ledger = ledgerAccess() ?: return false
        val s = sessionOf(ledger, alarmId) ?: return false
        val now = clock.now()
        if (!ledger.writeJoinWithdrawn(s.ns, alarmId, s.userId, newId(), now)) return false
        project(ledger, now)
        log.event("JOIN_WITHDRAWN", "alarmId" to alarmId)
        return true
    }

    /** Whether my part in [alarmId] has a server to go to: an account's alarm, not this install's. */
    fun writesToServer(alarmId: String): Boolean {
        val ledger = ledgerAccess() ?: return false
        return sessionOf(ledger, alarmId)?.let { isAccount(it) } == true
    }

    /**
     * My settings of the account's group alarm [alarmId] as saved in the editor go to the server ([LocalLedger.writeMySettings]),
     * with a new consent from [saveGroupSettings] — offline they wait in the outbox, 저장 대기 — and apply with its answer. False when
     * there was nothing to write.
     */
    fun writeMySettings(alarmId: String, snoozeMinutes: Int, dismissScope: ActionScope, snoozeScope: ActionScope, sound: String? = null): Boolean {
        val ledger = ledgerAccess() ?: return false
        val s = sessionOf(ledger, alarmId)?.takeIf { isAccount(it) } ?: return false
        groupAlarm(ledger, s, alarmId) ?: return false
        if (sound != null && !AlarmSound.isKnown(sound)) return false
        val now = clock.now()
        if (!ledger.writeMySettings(s.ns, alarmId, s.userId, snoozeMinutes, dismissScope, snoozeScope, newId(), now, sound)) return false
        project(ledger, now)
        log.event("SETTINGS_QUEUED", "alarmId" to alarmId)
        return true
    }

    /**
     * The group editor's save of what applies here without the server: how this device rings it, and new consents after the
     * two-step sheet — provisional until the server takes the CAS ([LocalLedger.grantConsentLocally], sent by [writeMySettings]
     * after the revocation outbox), never letting a command in before. An explicit save also clears 재동의 미반영. Grants only while
     * joined. False when refused (locked, not a group alarm).
     */
    fun saveGroupSettings(alarmId: String, mode: RingingMode, grant: Set<ActionType>): Boolean {
        val ledger = ledgerAccess() ?: return false
        val s = sessionOf(ledger, alarmId) ?: return false
        val now = clock.now()
        val group = groupAlarm(ledger, s, alarmId) ?: return false
        ledger.inTransaction {
            val setting = ledger.deviceSetting(s.ns, alarmId) ?: DeviceAlarmSetting(alarmId, mode.setting(), true)
            ledger.saveDeviceSetting(s.ns, setting.copy(mode = mode.setting()), now)
            val consent = ledger.loadConsent(s.ns, alarmId, s.userId)
            if (consent != null && group.optedIn && consent.confirmed.optedIn) {
                if (consent.unmet.isNotEmpty()) ledger.saveConsent(s.ns, consent.clearUnmet())
                val fresh = grant.filterNot { consent.allows(it) || it in consent.pendingGrant?.types.orEmpty() }.toSet()
                if (fresh.isNotEmpty()) ledger.grantConsentLocally(s.ns, alarmId, s.userId, fresh)
            }
        }
        project(ledger, now)
        log.event("GROUP_SETTINGS_SAVED", "alarmId" to alarmId, "mode" to mode.name, "granted" to grant.joinToString { it.name })
        return true
    }

    /** What making the 1-minute test came to (A2 review M2): scheduled at, refused by the OS, or no ledger yet. */
    sealed interface TestRingResult {
        data class Scheduled(val at: Instant) : TestRingResult
        data object Refused : TestRingResult
        data object Locked : TestRingResult
    }

    /**
     * The 1-minute test (FR-002): an ordinary personal alarm on the real path, made with the [alarmId] the app marked as a
     * test before (so a crash in between cannot leave an unmarked one). Reports whether its occurrence got an OS reservation.
     */
    fun createTestAlarm(alarmId: String, spec: NewAlarm): TestRingResult {
        createLocalAlarm(spec, alarmId) ?: return TestRingResult.Locked
        val next = alarmSummaries()?.firstOrNull { it.definition.id == alarmId }?.next
        if (next != null && !next.failed) return TestRingResult.Scheduled(next.at)
        // A2 re-check L-a: not left armed for later — once the permission is fixed it would ring out of the blue.
        deleteLocalAlarm(alarmId)
        return TestRingResult.Refused
    }

    /** How an alarm's ring ended on this device: dismissed, rang out unanswered, or never got to ring (closed or expired). */
    enum class RingEndKind { DISMISSED, TIMED_OUT, NOT_RUNG }

    data class RingEnd(val kind: RingEndKind, val at: Instant)

    /**
     * The latest ended occurrence of [alarmId] (the 1-minute test, FR-002 들렸나요); null while it is still to come,
     * ringing or snoozed, and while CE is locked. Read from the member state the reducer wrote, nothing is decided here.
     */
    fun lastRingEnd(alarmId: String): RingEnd? {
        val ledger = ledgerAccess() ?: return null
        val s = sessionOf(ledger, alarmId) ?: return null
        val now = clock.now()
        return ledger.occurrences(s.ns, alarmId).mapNotNull { row ->
            val planned = ledger.planned(row)
            val member = ledger.loadMember(s.ns, row.occurrence_id, s.userId)
            if (member == null) {
                val closed = row.desired_state == "CANCELLED" || row.desired_state == "FINALIZED" || now >= planned.expiresAt
                return@mapNotNull if (closed) RingEnd(RingEndKind.NOT_RUNG, planned.plannedAt) else null
            }
            when (member.status(now)) {
                MemberStatus.DISMISSED -> RingEnd(RingEndKind.DISMISSED, member.journal.filter { it.type == ActionType.DISMISS }.maxOfOrNull { it.at }
                    ?: member.marks.filterIsInstance<Mark.DismissedHere>().maxOfOrNull { it.at } ?: member.confirmed.actionAt ?: now)
                MemberStatus.MISSED, MemberStatus.EXPIRED -> {
                    val rang = member.marks.any { it is Mark.Ring }
                    val missedAt = member.marks.filterIsInstance<Mark.Miss>().maxOfOrNull { it.at } ?: planned.expiresAt
                    RingEnd(if (rang) RingEndKind.TIMED_OUT else RingEndKind.NOT_RUNG, missedAt)
                }
                else -> null
            }
        }.maxByOrNull { it.at }
    }

    /**
     * 이 기기 데이터 삭제 (A8, design `deleteLocal`): every alarm of this install's local namespace deleted the usual way
     * (reservations cancelled at once), then that namespace removed — its alarms, occurrences and history. Signed in too: the
     * account's namespace is the account's and stays, ringing (I3-3 review M1). False while CE is locked.
     */
    fun deleteLocalData(): Boolean {
        val ledger = ledgerAccess() ?: return false
        val s = session(ledger)
        ledger.alarmIds(s.ns).forEach { id -> if (ledger.loadRecord(s.ns, id)?.definition?.isDeleted == false) deleteLocalAlarm(id) }
        ledger.openOccurrences(s.ns).forEach { ringing.stop(it.occurrence_id, StopReason.CLOSED) } // one ringing now ends too
        ledger.purgeNamespace(s.ns)
        project(ledger, clock.now())
        log.event("LOCAL_DATA_DELETED")
        return true
    }

    /** Revocations that failed at least once and still wait (A8 계정·설정); null while CE is locked. */
    fun revocationErrors(): List<RevocationError>? {
        val ledger = ledgerAccess() ?: return null
        return sessions(ledger).flatMap { ledger.revocationErrors(it.ns) }
    }

    /**
     * What a logout would leave behind (A8 design `logoutPending`); null while CE is locked. An unsent opt-out counts with the
     * revocations (A4 review L4): it is kept for this account like them and sent when it signs in again.
     */
    fun logoutWarning(): LogoutWarning? {
        val ledger = ledgerAccess() ?: return null
        return sessions(ledger).map { ledger.logoutWarning(it.ns) }.fold(LogoutWarning(0, 0)) { a, w -> LogoutWarning(a.drafts + w.drafts, a.revocations + w.revocations + w.optOuts) }
    }

    /** One occurrence's member state on this device with its alarm's name, for 기록 (A7). */
    data class HistoryRecord(val alarmId: String, val title: String, val member: MemberOccurrence)

    /**
     * 기록 (A7): the member state of this device's occurrences planned since [since], every alarm with a stored definition
     * (a deleted one keeps its name and its past). Null while CE is locked. What each line says is the shared UI's.
     */
    fun history(since: Instant): List<HistoryRecord>? {
        val ledger = ledgerAccess() ?: return null
        return sessions(ledger).flatMap { s -> ledger.alarmIds(s.ns).map { s to it } }.flatMap { (s, id) ->
            val title = ledger.loadRecord(s.ns, id)?.definition?.title ?: return@flatMap emptyList()
            ledger.occurrences(s.ns, id).filter { ledger.planned(it).plannedAt >= since }
                .mapNotNull { row -> ledger.loadMember(s.ns, row.occurrence_id, s.userId)?.let { HistoryRecord(id, title, it) } }
        }
    }

    // ------------------------------------------------------------------ reconcile (PRD 6.3.6 self-healing)

    /**
     * Full reconcile + idempotent re-registration of every armed occurrence with the same PendingIntent (no OS listing).
     * Runs on app start/foreground, boot, unlock, package replace, time/zone change, exact-permission change, periodic work.
     */
    fun reconcileAll(reason: String) {
        val ledger = ledgerAccess() ?: return directBootReconcile(reason, triggered = null)
        val now = clock.now()
        mergeDirectBoot(ledger, now)
        var decisions = 0
        for (s in sessions(ledger)) {
            ledger.alarmIds(s.ns).forEach { adoptLegacyOptOut(ledger, s, it, now) }
            ledger.alarmIds(s.ns).forEach { decisions += reconcileAndApply(ledger, s, it, now).size }
        }
        // Journal entries whose occurrence only now exists in the ledger merge here; re-judge those alarms before projecting.
        mergeDirectBoot(ledger, now).values.filter { it.reduced.outcome == Outcome.APPLIED }
            .mapNotNull { occurrenceOf(ledger, it.occurrenceId)?.let { (s, row) -> s to row.alarm_id } }.toSet()
            .forEach { (s, alarmId) -> reconcileAndApply(ledger, s, alarmId, now) }
        project(ledger, now)
        log.event("RECONCILE", "reason" to reason, "storage" to "CE", "decisions" to decisions, "exact" to env.exactAlarmAllowed())
    }

    private fun reconcileAndApply(ledger: LocalLedger, s: EngineSession, alarmId: String, now: Instant, trigger: String? = null): List<ReconcileDecision> {
        val decisions = ledger.reconcileAlarm(s.ns, alarmId, s.userId, now, eligible(ledger, s, alarmId), snoozeClock(de.load(), now))
        decisions.forEach { if (it.occurrence.id != trigger) apply(ledger, s, it, now) }
        return decisions
    }

    /**
     * Group alarms ring only when opted in (and not opted out here since); any alarm only while its receive switch here is on,
     * and the account's only while this device receives them ([receives]).
     */
    private fun eligible(ledger: LocalLedger, s: EngineSession, alarmId: String): Boolean {
        if (ledger.deviceSetting(s.ns, alarmId)?.enabled == false) return false
        if (!receives(ledger, s)) return false
        val definition = ledger.loadRecord(s.ns, alarmId)?.definition ?: return true
        return joined(ledger, s, definition, ledger.loadConsent(s.ns, alarmId, s.userId))
    }

    /**
     * I3-4: whether this device receives the account's alarms — its receive switch as the server last said it, off while an off
     * from here waits (FR-025); not known yet counts as on. This install's local alarms are not the switch's: always.
     */
    private fun receives(ledger: LocalLedger, s: EngineSession): Boolean {
        if (!s.ns.startsWith(ACCOUNT_NS)) return true
        val device = ledger.session(s.ns)?.device_id ?: return true
        return ledger.receiveEnabled(s.ns, device) != false
    }

    /**
     * Personal alarms always; a group alarm when the confirmed participation is opted in, no opt-out from here waits and no off
     * chosen since waits behind a join (FR-008). A join not answered yet is not confirmed: it does not ring.
     */
    private fun joined(ledger: LocalLedger, s: EngineSession, definition: AlarmDefinition, consent: LocalConsent?): Boolean =
        definition.scope != AlarmScope.GROUP || (consent?.confirmed?.optedIn == true && !ledger.optOutPending(s.ns, definition.id) &&
            ledger.wantedParticipating(s.ns, definition.id) != false)

    private fun apply(ledger: LocalLedger, s: EngineSession, d: ReconcileDecision, now: Instant) {
        val o = d.occurrence
        when (d.action) {
            ReconcileAction.REGISTER -> arm(ledger, s, o, d.at!!, TriggerKind.PLANNED, now)
            ReconcileAction.REGISTER_SNOOZE -> arm(ledger, s, o, d.at!!, TriggerKind.SNOOZE, now)
            // Recovery only schedules: an overdue ring gets an immediate trigger, the alarm trigger starts the FGS.
            ReconcileAction.LATE_RING -> arm(ledger, s, o, now, TriggerKind.LATE, now)
            ReconcileAction.RESUME_RING -> {
                val ring = ledger.loadMember(s.ns, o.id, s.userId)?.currentRing
                if (ring == null || !ringing.isActive(o.id, ring.cycleId)) arm(ledger, s, o, now, TriggerKind.RESUME, now)
            }
            ReconcileAction.TIME_OUT, ReconcileAction.MARK_MISSED, ReconcileAction.FINALIZE, ReconcileAction.CANCEL -> release(ledger, s, o.id, now)
            ReconcileAction.NONE -> if (ledger.reservation(s.ns, o.id) != null) release(ledger, s, o.id, now)
        }
    }

    private fun arm(ledger: LocalLedger, s: EngineSession, o: PlannedOccurrence, at: Instant, kind: TriggerKind, now: Instant) {
        val api = os.arm(OsTrigger(o.id, o.alarmId, at, kind))
        if (api == null) {
            ledger.markApplied(s.ns, o.id, AppliedState.FAILED, at, now)
            log.event("ARM_FAILED", "occurrenceId" to o.id, "kind" to kind.name)
            return
        }
        ledger.markApplied(s.ns, o.id, AppliedState.REGISTERED, at, now)
        ledger.recordReservation(s.ns, o.id, api, at, now)
        log.event("ARMED", "occurrenceId" to o.id, "kind" to kind.name, "api" to api.name, "atMs" to at.toEpochMilliseconds())
    }

    /** OS reservation removed and any ring of a now closed occurrence stopped (e.g. dismissed through another path). */
    private fun release(ledger: LocalLedger, s: EngineSession, occurrenceId: String, now: Instant) {
        os.disarm(occurrenceId)
        ringing.stop(occurrenceId, StopReason.CLOSED)
        ledger.markApplied(s.ns, occurrenceId, AppliedState.REMOVED, null, now)
        ledger.clearReservation(s.ns, occurrenceId)
    }

    // ------------------------------------------------------------------ alarm trigger

    /** AlarmReceiver entry: the ledger is re-checked and the next occurrences replenished before anything rings. */
    fun onTrigger(occurrenceId: String, kind: TriggerKind) {
        val ledger = ledgerAccess() ?: return directBootReconcile("TRIGGER", triggered = occurrenceId)
        val now = clock.now()
        mergeDirectBoot(ledger, now)
        val (s, row) = occurrenceOf(ledger, occurrenceId) ?: run {
            os.disarm(occurrenceId)
            log.event("TRIGGER_STALE", "occurrenceId" to occurrenceId, "kind" to kind.name, "reason" to "UNKNOWN")
            return
        }
        val decisions = reconcileAndApply(ledger, s, row.alarm_id, now, trigger = occurrenceId)
        val d = decisions.firstOrNull { it.occurrence.id == occurrenceId }
        log.event("TRIGGER", "occurrenceId" to occurrenceId, "kind" to kind.name, "decision" to d?.action?.name,
            "lateMs" to (now - Instant.fromEpochMilliseconds(row.planned_at_ms)).inWholeMilliseconds, "storage" to "CE")
        when (d?.action) {
            ReconcileAction.LATE_RING -> startRing(ledger, s, d, now)
            ReconcileAction.RESUME_RING -> resumeRing(ledger, s, d)
            null -> os.disarm(occurrenceId)
            else -> apply(ledger, s, d, now)
        }
        project(ledger, now)
    }

    private fun startRing(ledger: LocalLedger, s: EngineSession, d: ReconcileDecision, now: Instant) {
        val o = d.occurrence
        val cycle = newId()
        val reduced = recordEvent(ledger, s, o, MemberEvent.RingStarted(cycle, now))
        // The trigger is consumed: no OS reservation exists while the occurrence rings.
        ledger.markApplied(s.ns, o.id, AppliedState.REMOVED, null, now)
        ledger.clearReservation(s.ns, o.id)
        if (reduced.outcome != Outcome.APPLIED) {
            log.event("RING_REJECTED", "occurrenceId" to o.id, "outcome" to reduced.outcome.name, "reason" to reduced.reason)
            return
        }
        startRinging(ringRequest(ledger, s, o, reduced.state, cycle, now, d.ringUntil!!, resumed = false))
    }

    private fun resumeRing(ledger: LocalLedger, s: EngineSession, d: ReconcileDecision) {
        val o = d.occurrence
        val member = ledger.loadMember(s.ns, o.id, s.userId) ?: return
        val ring = member.currentRing ?: return
        ledger.markApplied(s.ns, o.id, AppliedState.REMOVED, null, d.at!!)
        ledger.clearReservation(s.ns, o.id)
        if (ringing.isActive(o.id, ring.cycleId)) return
        startRinging(ringRequest(ledger, s, o, member, ring.cycleId, ring.at, d.ringUntil!!, resumed = true))
    }

    private fun ringRequest(
        ledger: LocalLedger, s: EngineSession, o: PlannedOccurrence, member: MemberOccurrence,
        cycle: String, startedAt: Instant, until: Instant, resumed: Boolean,
    ): RingRequest {
        val consent = ledger.loadConsent(s.ns, o.alarmId, s.userId)
        // The notification's snooze button and the screen start from it: the set length, shorter when that would end too late.
        val minutes = fittingSnooze(member, clock.now(), consent?.confirmed?.snoozeMinutes ?: Participation.DEFAULT_SNOOZE_MINUTES)
        // This phone's own sound marked missing (cannot be opened, or another file behind it now) rings the fallback, as the
        // Direct Boot copy does (DeEntry.ringSound) — never the chosen sound in its place, and never the URI.
        val own = ledger.deviceSound(s.ns, o.alarmId)
        val missing = own?.missing == true
        return RingRequest(
            o.id, o.alarmId, cycle, o.plannedAt, startedAt, until, mode(ledger, s, o.alarmId), minutes,
            // Any length the screen can offer (the shortest step) still ends before the occurrence closes (PRD 3.1 개정 10).
            member.canSnooze(clock.now(), Participation.SNOOZE_STEPS.first()), scopeOf(consent, ActionType.DISMISS) == ActionScope.CONSENTED_GROUP,
            scopeOf(consent, ActionType.SNOOZE) == ActionScope.CONSENTED_GROUP, ledger.loadRecord(s.ns, o.alarmId)?.definition?.title, resumed,
            // The last sound chosen, on its way or not; CE is readable here, so this phone's own sound may be opened (sound-plan 6).
            if (missing) AlarmSound.FALLBACK else ledger.wantedSound(s.ns, o.alarmId, s.userId) ?: AlarmSound.DEFAULT, own?.uri?.takeIf { !missing },
        )
    }

    private fun startRinging(request: RingRequest) {
        val result = ringing.start(request)
        log.event(if (request.resumed) "RING_RESUMED" else "RING_STARTED", "occurrenceId" to request.occurrenceId, "cycleId" to request.cycleId,
            "mode" to request.mode.name, "result" to result.name, "plannedMs" to request.plannedAt.toEpochMilliseconds(),
            "untilMs" to request.ringUntil.toEpochMilliseconds(), "lateMs" to (request.startedAt - request.plannedAt).inWholeMilliseconds)
    }

    /** Service timer at the ring deadline (10 min or occurrence expiry): unanswered, never a user dismissal (PRD 3.1). */
    fun onRingDeadline(occurrenceId: String, cycleId: String) {
        val now = clock.now()
        val ledger = ledgerAccess()
        if (ledger == null) {
            directBootEvent(occurrenceId, MemberEvent.RingTimedOut(cycleId, now))
            ringing.stop(occurrenceId, StopReason.TIMEOUT)
            directBootReconcile("TIMEOUT", triggered = null)
            return
        }
        ringing.stop(occurrenceId, StopReason.TIMEOUT)
        val (s, row) = occurrenceOf(ledger, occurrenceId) ?: return
        val reduced = recordEvent(ledger, s, ledger.planned(row), MemberEvent.RingTimedOut(cycleId, now))
        reconcileAndApply(ledger, s, row.alarm_id, now)
        project(ledger, now)
        log.event("RING_TIMEOUT", "occurrenceId" to occurrenceId, "cycleId" to cycleId, "outcome" to reduced.outcome.name)
    }

    // ------------------------------------------------------------------ the user's own actions (PRD 6.4 오프라인 행동)

    /**
     * Dismiss/snooze on this device: recorded atomically (journal + outbox) before ringing stops. [snoozeMinutes]: this
     * snooze's length as chosen on the ringing screen (one of [Participation.SNOOZE_STEPS], PRD 3.1 개정 10); null, the
     * alarm's set length. [holdGroup]: the ringing screen can take it back — an action that goes to the group is recorded and
     * stops ringing here now, but its send waits [GROUP_HOLD] for 나만 ([narrowHeld], PRD 4·6.4 개정 10). A personal or
     * own-devices action, and every action before the first unlock (group control deferred), is never held. [selfOnly]: the
     * screen knows from the server that a group action would reach no one ([app.larmu.shared.domain.GroupReach]) — this user's
     * devices only, sent at once; it only ever narrows.
     */
    fun localAction(occurrenceId: String, type: ActionType, snoozeMinutes: Int? = null, holdGroup: Boolean = false, selfOnly: Boolean = false): ActionResult {
        val elapsed = env.elapsedRealtimeMs()
        val ledger = ledgerAccess() ?: return directBootAction(occurrenceId, type, elapsed, snoozeMinutes)
        val now = clock.now()
        mergeDirectBoot(ledger, now)
        val (s, row) = occurrenceOf(ledger, occurrenceId) ?: run {
            // Not in the ledger (e.g. a fail-open ring): nothing to record, but the user must be able to stop it.
            ringing.stop(occurrenceId, StopReason.CLOSED)
            return ActionResult.Rejected("UNKNOWN_OCCURRENCE")
        }
        val o = ledger.planned(row)
        val consent = ledger.loadConsent(s.ns, o.alarmId, s.userId)
        val minutes = snoozeMinutes ?: fittingSnooze(initialMember(ledger, s, o), now, consent?.confirmed?.snoozeMinutes ?: Participation.DEFAULT_SNOOZE_MINUTES)
        val scope = if (selfOnly) ActionScope.SELF_DEVICES else scopeOf(consent, type)
        val action = MemberEvent.LocalAction(newId(), type, scope, now, if (type == ActionType.SNOOZE) minutes else null)
        val dryRun = MemberReducer.reduce(initialMember(ledger, s, o), action)
        if (dryRun.outcome != Outcome.APPLIED) return rejected(occurrenceId, type, dryRun)
        val heldUntil = if (holdGroup && action.scope == ActionScope.CONSENTED_GROUP) now + GROUP_HOLD else null
        val reduced = recordEvent(ledger, s, o, action, sendAt = heldUntil) { withSnoozeClock(it, occurrenceId, action, elapsed) }
        if (reduced.outcome != Outcome.APPLIED) return rejected(occurrenceId, type, reduced)
        ringing.stop(occurrenceId, if (type == ActionType.DISMISS) StopReason.DISMISS else StopReason.SNOOZE)
        reconcileAndApply(ledger, s, o.alarmId, now)
        project(ledger, now)
        val until = reduced.state.journal.last { it.actionId == action.actionId }.snoozeUntil
        log.event("ACTION", "occurrenceId" to occurrenceId, "type" to type.name, "scope" to action.scope.name, "storage" to "CE",
            "snoozeUntilMs" to until?.toEpochMilliseconds(), "held" to (heldUntil != null), "selfOnly" to selfOnly)
        return ActionResult.Applied(type, until, heldUntil)
    }

    /**
     * 나만 (PRD 4 개정 10): [occurrenceId]'s group action still held ([localAction] holdGroup) goes to this user's devices only —
     * the same action, its outbox body and journal row narrowed to SELF_DEVICES before it was ever sent. False once it is due
     * or sent (then it went as set), or when nothing is held.
     */
    fun narrowHeld(occurrenceId: String): Boolean {
        val ledger = ledgerAccess() ?: return false
        val (s, _) = occurrenceOf(ledger, occurrenceId) ?: return false
        val actionId = ledger.narrowHeldAction(s.ns, occurrenceId, clock.now()) { body ->
            val request = ProtocolJson.strict.decodeFromString(OccurrenceActionRequest.serializer(), body)
            ProtocolJson.strict.encodeToString(OccurrenceActionRequest.serializer(), request.copy(requestedScope = ActionScope.SELF_DEVICES))
        }
        log.event("ACTION_NARROWED", "occurrenceId" to occurrenceId, "narrowed" to (actionId != null))
        return actionId != null
    }

    /**
     * 이 기기만 해제 (A5, PRD 4 울림 화면 원칙): ends this occurrence on this device only — nothing is queued for the server, no
     * one else learns of it, and a later own-device or group snooze does not ring it here again ([MemberEvent.DismissedHere]).
     * Before the first unlock it is journaled in DE and merged after unlock, like an own action.
     */
    fun dismissHere(occurrenceId: String): ActionResult {
        val ledger = ledgerAccess() ?: return directBootDismissHere(occurrenceId)
        val now = clock.now()
        mergeDirectBoot(ledger, now)
        val (s, row) = occurrenceOf(ledger, occurrenceId) ?: run {
            ringing.stop(occurrenceId, StopReason.CLOSED)
            return ActionResult.Rejected("UNKNOWN_OCCURRENCE")
        }
        val o = ledger.planned(row)
        val event = MemberEvent.DismissedHere(now)
        val dryRun = MemberReducer.reduce(initialMember(ledger, s, o), event)
        if (dryRun.outcome != Outcome.APPLIED) return rejected(occurrenceId, ActionType.DISMISS, dryRun)
        val reduced = recordEvent(ledger, s, o, event)
        if (reduced.outcome != Outcome.APPLIED) return rejected(occurrenceId, ActionType.DISMISS, reduced)
        ringing.stop(occurrenceId, StopReason.DISMISS)
        reconcileAndApply(ledger, s, o.alarmId, now)
        project(ledger, now)
        log.event("DISMISSED_HERE", "occurrenceId" to occurrenceId, "storage" to "CE")
        return ActionResult.Applied(ActionType.DISMISS, null)
    }

    private fun rejected(occurrenceId: String, type: ActionType, reduced: MemberReducer.Reduced): ActionResult {
        val reason = reduced.reason ?: reduced.outcome.name
        log.event("ACTION_REJECTED", "occurrenceId" to occurrenceId, "type" to type.name, "reason" to reason)
        return ActionResult.Rejected(reason)
    }

    /**
     * A snooze with no length chosen on the screen (the notification's button, a volume key before the screen set one): the set
     * length, or the longest step under it that still ends before the occurrence closes (PRD 3.1 개정 10) — never refused for
     * ending too late while a shorter one fits. Nothing fits: the set length, which the reducer refuses as before.
     */
    private fun fittingSnooze(member: MemberOccurrence, now: Instant, set: Int): Int =
        Participation.SNOOZE_STEPS.filter { it <= set && member.canSnooze(now, it) }.maxOrNull() ?: set

    /** GROUP only with the user's own current consent for that action; a pending revoke falls back to SELF. */
    private fun scopeOf(consent: LocalConsent?, type: ActionType): ActionScope =
        if (consent != null && consent.allows(type)) consent.confirmed.scope(type) else ActionScope.SELF_DEVICES

    // ------------------------------------------------------------------ M3 seam: receiving server state/effects

    /**
     * GROUP_REMOTE STOP/SNOOZE for this user (PRD 6.4 수신자별 행동): judged by the shared EffectGuard against this
     * device's *current local* consent (pending revoke wins). While CE is locked group control is deferred (6.3.7): null.
     */
    override fun applyRemoteEffect(eventId: String, effect: RemoteEffect): MemberReducer.Reduced? {
        val ledger = ledgerAccess() ?: return null
        val now = clock.now()
        val (s, row) = occurrenceOf(ledger, effect.occurrenceId) ?: return null
        return remoteEffect(ledger, s, ledger.planned(row), eventId, effect, now).also { project(ledger, now) }
    }

    private fun remoteEffect(ledger: LocalLedger, s: EngineSession, o: PlannedOccurrence, eventId: String, effect: RemoteEffect, now: Instant): MemberReducer.Reduced {
        val consent = ledger.loadConsent(s.ns, o.alarmId, s.userId)?.receiver(effect.type) ?: ReceiverConsent(false, 0, false, null)
        return memberEvent(ledger, s, o, MemberEvent.EffectDelivered(eventId, effect, consent, now), now)
    }

    /** MEMBER_STATE_CHANGED / own-device commands / ACK results / revocations, through the shared reducer. */
    override fun applyServerEvent(occurrenceId: String, event: MemberEvent): MemberReducer.Reduced? {
        val ledger = ledgerAccess() ?: return null
        val (s, row) = occurrenceOf(ledger, occurrenceId) ?: return null
        return applyMemberEvent(ledger, s, ledger.planned(row), event, clock.now())
    }

    private fun applyMemberEvent(ledger: LocalLedger, s: EngineSession, o: PlannedOccurrence, event: MemberEvent, now: Instant): MemberReducer.Reduced =
        memberEvent(ledger, s, o, event, now).also { project(ledger, now) }

    /** [event] through the shared reducer, the alarm re-judged; the Direct Boot copy is the caller's to project. */
    private fun memberEvent(ledger: LocalLedger, s: EngineSession, o: PlannedOccurrence, event: MemberEvent, now: Instant): MemberReducer.Reduced {
        val reduced = ledger.reduceMember(s.ns, initialMember(ledger, s, o), event)
        if (reduced.state.status(now) != MemberStatus.RINGING) ringing.stop(o.id, StopReason.CLOSED)
        reconcileAndApply(ledger, s, o.alarmId, now)
        log.event("SERVER_EVENT", "occurrenceId" to o.id, "event" to event::class.simpleName, "outcome" to reduced.outcome.name, "reason" to reduced.reason)
        return reduced
    }

    // ------------------------------------------------------------------ I3-4: the account's state from the sync

    /**
     * An account change from the sync (an ALARM_UPSERT/DELETE, a participation, a consent, sharing — FCM or `GET /sync`), in the
     * signed-in account's namespace only. Each part through its own guard: the definition through the shared aggregate reducer
     * (newer only, a tombstone wins), the participation and consent through [LocalConsent.applyServer] (newer only; queued
     * revokes and a leave from here still win), sharing by its share revision. Then the alarm is re-judged here.
     */
    override fun applyAccountChange(userId: String, eventId: String, change: AccountChange): Outcome? {
        val ledger = ledgerAccess() ?: return null
        val s = accountSession(ledger)?.takeIf { it.userId == userId } ?: return null
        val now = clock.now()
        val outcome = when (change) {
            is AccountChange.AlarmUpserted -> takeAlarm(ledger, s, change.alarm, eventId, now) { ledger.applyAlarmUpsert(s.ns, eventId, it.definition) }
            is AccountChange.AlarmDeleted -> ledger.applyAlarmDelete(s.ns, eventId, change.alarmId, change.revision, change.deletedAt)
                .also { reconcileAndApply(ledger, s, change.alarmId, now) }
            is AccountChange.ParticipationChanged -> takeParticipation(ledger, s, change.participation, now).also { taken ->
                if (taken in TAKEN) change.ringsHere?.let { on -> bindHere(ledger, s, change.participation.alarmId, on, change.bindingRevision, now) }
                reconcileAndApply(ledger, s, change.participation.alarmId, now)
            }
            is AccountChange.ConsentChanged -> takeParticipation(ledger, s, change.participation, now)
                .also { reconcileAndApply(ledger, s, change.participation.alarmId, now) }
            is AccountChange.SharingChanged -> ledger.applyServerSharing(s.ns, change.groupId, change.shareResponse, change.shareRevision)
        }
        project(ledger, now)
        log.event("ACCOUNT_CHANGE", "change" to change::class.simpleName, "outcome" to outcome.name)
        return outcome
    }

    /** What a snapshot left here: whether the server was found restored, the definition revision held per snapshot alarm (G1), what was forgotten. */
    data class SnapshotApplied(val restored: Boolean, val held: Map<String, Long>, val forgotten: Int)

    /**
     * `GET /sync/snapshot` (I3-4, PRD 6.4 복구) for the signed-in account [userId]: this device's receiving first (the alarms are
     * judged with it: off ends the account's current rings here), sharing, every alarm the account sees ([takeAlarm] with the
     * snapshot's guard: newer only — so a snapshot older than a copy here, a confirmed participation kept for a leave included,
     * changes nothing), the tombstones; an alarm here the account no longer sees (its group left, deleted before the tombstone
     * window) is forgotten, its unstarted occurrences released and its started ring left to end. Then the cursor is the
     * snapshot's. A snapshot below where the cursor already was means the server was restored from a backup ([LocalLedger.logWentBack]):
     * its values replace the ones here whatever the revision (a leave still queued moves onto the restored participation).
     * Null while CE is locked or when [userId] is not the account here.
     */
    fun applySnapshot(userId: String, snapshot: AccountSnapshot): SnapshotApplied? {
        val ledger = ledgerAccess() ?: return null
        val s = accountSession(ledger)?.takeIf { it.userId == userId } ?: return null
        // Read with the session the account has here now (I3-4 review M2): not one ended (and begun again) meanwhile.
        if (ledger.session(s.ns)?.session_epoch != snapshot.sessionEpoch) return null
        val now = clock.now()
        val restored = ledger.logWentBack(s.ns, snapshot.cursor)
        val eventId = "snapshot:${snapshot.cursor}"
        val receivedBefore = receives(ledger, s)
        ledger.applyServerReceive(s.ns, snapshot.deviceId, snapshot.receiving)
        if (receivedBefore && !receives(ledger, s)) ledger.alarmIds(s.ns).forEach { closeStarted(ledger, s, it, now) }
        snapshot.sharing.forEach {
            if (restored) ledger.replaceServerSharing(s.ns, it.groupId, it.shareResponse, it.shareRevision)
            else ledger.applyServerSharing(s.ns, it.groupId, it.shareResponse, it.shareRevision)
        }
        snapshot.alarms.forEach { alarm ->
            takeAlarm(ledger, s, alarm, eventId, now, restored) { ledger.applySnapshotAlarm(s.ns, it.definition, it.versions, restored) }
        }
        snapshot.tombstones.forEach { ledger.applyAlarmDelete(s.ns, eventId, it.alarmId, it.revision, it.deletedAt) }
        val inSnapshot = snapshot.alarms.map { it.definition.id }.toSet()
        val seen = inSnapshot + snapshot.tombstones.map { it.alarmId }
        val lost = ledger.alarmIds(s.ns).filter { it !in seen && ledger.loadRecord(s.ns, it)?.isTombstoned == false }
        lost.forEach { id ->
            markCancelled(ledger, s, id, now, includeStarted = false)
            ledger.forgetAlarm(s.ns, id)
            reconcileAndApply(ledger, s, id, now)
        }
        ledger.alarmIds(s.ns).filter { it !in inSnapshot }.forEach { reconcileAndApply(ledger, s, it, now) } // the tombstones, the rest by receiving
        ledger.takeSnapshotCursor(s.ns, snapshot.cursor, now)
        project(ledger, now)
        val held = snapshot.alarms.mapNotNull { a ->
            ledger.loadRecord(s.ns, a.definition.id)?.takeIf { it.definition != null && !it.isTombstoned }?.let { a.definition.id to it.revision }
        }.toMap()
        log.event("SNAPSHOT", "alarms" to snapshot.alarms.size, "tombstones" to snapshot.tombstones.size, "forgotten" to lost.size, "restored" to restored)
        return SnapshotApplied(restored, held, lost.size)
    }

    /**
     * An alarm as the server has it: its definition ([define]), this user's participation and this device's binding, then its
     * occurrences (re-judged), then this user's member states and the remote effects still valid for them — each against the
     * occurrence it names here, if there is one. [restored]: the server went back — its participation replaces the copy here.
     * The binding is as new as the participation it came with (the server bumps the participation for it): it is taken only with
     * that participation (I3-4 review M1). Every state and effect is its own item for the reducer's duplicate check (review H1).
     */
    private fun takeAlarm(
        ledger: LocalLedger, s: EngineSession, alarm: ServerAlarm, eventId: String, now: Instant, restored: Boolean = false, define: (ServerAlarm) -> Outcome,
    ): Outcome {
        val id = alarm.definition.id
        // This install's alarm moved, the server's definition taken and what changed here meanwhile queued: one transaction.
        val outcome = ledger.inTransaction {
            val changedHere = adoptFromLocal(ledger, s, id, now)
            define(alarm).also {
                changedHere?.let { here ->
                    // Made on the import (1), whatever the server's is now (review A2): a newer one meets it as a 409.
                    val imported = ledger.importing(s.ns).getValue(id)
                    ledger.writePersonal(s.ns, here, newId(), now, baseContent = contentOf(imported), baseVersion = imported.scheduleVersion, baseRevision = IMPORTED_REVISION)
                }
            }
        }
        val joined = alarm.participation?.let { takeParticipation(ledger, s, it, now, restored) }
        if (joined in TAKEN) alarm.ringsHere?.let { bindHere(ledger, s, id, it, alarm.bindingRevision, now, restored) }
        // The restored server has no binding of this device for it: neither does this one (the next write goes on 0).
        if (restored && alarm.bindingRevision == null) ledger.forgetBindingRevision(s.ns, id)
        // S1-d9 (14.14): a record is followed. My own state the server holds (a snooze or dismissal reported, e.g. one made on
        // the importing device) goes into the ledger first, on its occurrence as the plan has it: the bound keeps the plan from
        // making a past occurrence anew, so without the row the reconcile would not see it and the state would be dropped.
        val recorded = if (!eligible(ledger, s, id)) emptySet() else alarm.ownStates.filter { (_, state) -> state.kind != OwnKind.NONE }
            .mapNotNullTo(mutableSetOf()) { (occurrenceId, state) ->
                if (ledger.occurrence(s.ns, occurrenceId) != null) return@mapNotNullTo null
                val o = ledger.recordedOccurrence(s.ns, id, s.userId, occurrenceId, now) ?: return@mapNotNullTo null
                ledger.reduceMember(s.ns, initialMember(ledger, s, o), MemberEvent.ServerState("$eventId:state:$occurrenceId", alarm.membershipEpoch, state, now))
                occurrenceId
            }
        reconcileAndApply(ledger, s, id, now)
        alarm.ownStates.forEach { (occurrenceId, state) ->
            if (occurrenceId in recorded) return@forEach
            ledger.occurrence(s.ns, occurrenceId)?.let {
                memberEvent(ledger, s, ledger.planned(it), MemberEvent.ServerState("$eventId:state:$occurrenceId", alarm.membershipEpoch, state, now), now)
            }
        }
        alarm.effects.forEach { effect ->
            ledger.occurrence(s.ns, effect.occurrenceId)?.let { remoteEffect(ledger, s, ledger.planned(it), "$eventId:effect:${effect.effectId}", effect, now) }
        }
        return outcome
    }

    /** This user's own participation (another member's is never stored here: REJECTED); after a server restore it replaces the copy. */
    private fun takeParticipation(ledger: LocalLedger, s: EngineSession, p: Participation, now: Instant, restored: Boolean = false): Outcome = when {
        p.userId != s.userId -> Outcome.REJECTED
        restored -> { ledger.replaceServerConsent(s.ns, p); Outcome.APPLIED }
        else -> ledger.applyServerConsent(s.ns, p).second
    }

    /**
     * This device's binding of [alarmId] as the server has it (another device or the web chose where it rings): the receive switch
     * here follows — unless this device's own switch is on its way (its answer, or its 409 sent again, settles it). [restored]: the
     * server went back to a backup, its binding is taken whatever its revision.
     */
    private fun bindHere(ledger: LocalLedger, s: EngineSession, alarmId: String, ringsHere: Boolean, revision: Long?, now: Instant, restored: Boolean = false) {
        // Its own revision first (I3-5): an older binding changes nothing, whatever came with it.
        if (revision != null && !ledger.takeBindingRevision(s.ns, alarmId, revision, now, restored)) return
        if (ledger.bindingPending(s.ns, alarmId)) return
        if ((ledger.deviceSetting(s.ns, alarmId)?.enabled ?: true) == ringsHere) return
        val closed = switchHere(ledger, s, alarmId, ringsHere, now)
        log.event("BINDING", "alarmId" to alarmId, "enabled" to ringsHere, "closedStarted" to closed)
    }

    /**
     * I3-5: [block] settles something of the account's alarm [alarmId] in the ledger (a write's answer) — then the alarm is
     * re-judged here at once, its definition may have changed; its receive switch put back to off (a refused binding) ends its
     * current ring here too, as switching it off does. Null while CE is locked.
     */
    fun <T> withAccountAlarm(alarmId: String, block: (LocalLedger) -> T): T? {
        val ledger = ledgerAccess() ?: return null
        val before = accountSession(ledger)?.let { ledger.deviceSetting(it.ns, alarmId)?.enabled }
        val result = block(ledger)
        accountSession(ledger)?.let { s ->
            val now = clock.now()
            if (before == true && ledger.deviceSetting(s.ns, alarmId)?.enabled == false) closeStarted(ledger, s, alarmId, now)
            reconcileAndApply(ledger, s, alarmId, now)
            project(ledger, now)
        }
        return result
    }

    /**
     * The ledger for the network side (I1–I3: this device's receiving and sharing as the server answered, queued offs, the
     * account's outbox and cursor), on the engine thread; null while CE is locked. When [block] changes whether this device
     * receives the account's alarms ([receives]: an off queued, the server's answer, an off that ended), they are re-judged at
     * once: off, their current rings here end (not a dismissal) and their reservations go; on, they are armed again.
     */
    fun <T> withAccountLedger(block: (LocalLedger) -> T): T? {
        val ledger = ledgerAccess() ?: return null
        val s = accountSession(ledger)
        val before = s?.let { receives(ledger, it) }
        val result = block(ledger)
        val account = accountSession(ledger)?.takeIf { it == s }
        if (account != null && receives(ledger, account) != before) receivingChanged(ledger, account, clock.now())
        return result
    }

    private fun receivingChanged(ledger: LocalLedger, s: EngineSession, now: Instant) {
        val on = receives(ledger, s)
        val closed = if (on) 0 else ledger.alarmIds(s.ns).sumOf { closeStarted(ledger, s, it, now) }
        ledger.alarmIds(s.ns).forEach { reconcileAndApply(ledger, s, it, now) }
        project(ledger, now)
        log.event("ACCOUNT_RECEIVING", "on" to on, "closedStarted" to closed)
    }

    // ------------------------------------------------------------------ CE write-ahead + Direct Boot projection

    private fun initialMember(ledger: LocalLedger, s: EngineSession, o: PlannedOccurrence): MemberOccurrence =
        ledger.loadMember(s.ns, o.id, s.userId)
            ?: MemberOccurrence(o.id, s.userId, o.plannedAt, ledger.loadConsent(s.ns, o.alarmId, s.userId)?.confirmed?.membershipEpoch)

    /** DE journal first (survives a crash and a reboot before unlock), then the idempotent merge applies it to CE. */
    private fun recordEvent(
        ledger: LocalLedger, s: EngineSession, o: PlannedOccurrence, event: MemberEvent, sendAt: Instant? = null, extra: (DeSnapshot) -> DeSnapshot = { it },
    ): MemberReducer.Reduced {
        val entry = DeEvent.of(o.id, event, sendAt)
        val snapshot = extra(de.load())
        de.save(snapshot.copy(journal = snapshot.journal.filterNot { it.key == entry.key } + entry))
        return mergeDirectBoot(ledger, clock.now())[entry.key]?.reduced
            ?: error("journal entry ${entry.key} was not merged")
    }

    /**
     * USER_UNLOCKED/BOOT merge (PRD 6.3.7 본인 행동 DE journal 병합) and the second half of every CE write. Replays are
     * idempotent: ring cycles and action IDs are deduplicated by the shared reducer, actions reuse their ID as outbox key.
     * Entries stay in the DE file until [project] rewrites it, so a crash in between replays them safely.
     */
    private data class Merged(val occurrenceId: String, val reduced: MemberReducer.Reduced)

    private fun mergeDirectBoot(ledger: LocalLedger, now: Instant): Map<String, Merged> {
        val journal = de.load().journal
        if (journal.isEmpty()) return emptyMap()
        val results = linkedMapOf<String, Merged>()
        journal.forEach { e ->
            // The DE journal knows occurrences only: each event goes to the namespace that holds its occurrence.
            val (s, row) = occurrenceOf(ledger, e.occurrenceId) ?: run {
                // Not (yet) in the ledger: kept in DE and retried after the next ledger update (see project()).
                log.event("DE_MERGE_PENDING", "occurrenceId" to e.occurrenceId, "kind" to e.kind.name, "key" to e.key)
                return@forEach
            }
            val o = ledger.planned(row)
            val initial = initialMember(ledger, s, o)
            results[e.key] = Merged(e.occurrenceId, when (val event = e.toMemberEvent()) {
                is MemberEvent.LocalAction -> ledger.recordLocalAction(s.ns, initial, event, actionOutbox(initial, o, event), now,
                    sendAt = e.sendAtMs?.let(Instant::fromEpochMilliseconds) ?: now)
                else -> ledger.reduceMember(s.ns, initial, event)
            })
        }
        log.event("DE_MERGE", "events" to journal.size, "applied" to results.values.count { it.reduced.outcome == Outcome.APPLIED },
            "pending" to (journal.size - results.size))
        return results
    }

    /** POST /occurrences/{id}/actions body; sent by the outbox sender (`:shared:client`), the action ID is the idempotency key. */
    private fun actionOutbox(member: MemberOccurrence, o: PlannedOccurrence, action: MemberEvent.LocalAction): OutboxItem {
        val request = OccurrenceActionRequest(action.actionId, action.type, action.scope, member.confirmed.revision, action.at,
            action.snoozeMinutes?.let { action.at + it.minutes })
        return OutboxItem(action.actionId, OutboxKind.ACTION, o.id, ProtocolJson.strict.encodeToString(OccurrenceActionRequest.serializer(), request))
    }

    /** Rewrites the DE copy from CE: open occurrences only, merged journal cleared, expired cancel marks dropped. */
    /** Rewrites the DE copy from CE, every namespace that rings here (the copy knows occurrences, not namespaces). */
    private fun project(ledger: LocalLedger, now: Instant) {
        val merged = mergeDirectBoot(ledger, now).keys
        val snapshot = de.load()
        val entries = sessions(ledger).flatMap { s -> ledger.openOccurrences(s.ns).map { s to it } }.mapNotNull { (s, row) ->
            val o = ledger.planned(row)
            val compact = CompactOccurrence.of(o, ledger.loadMember(s.ns, o.id, s.userId), now) ?: return@mapNotNull null
            val minutes = ledger.loadConsent(s.ns, o.alarmId, s.userId)?.confirmed?.snoozeMinutes ?: Participation.DEFAULT_SNOOZE_MINUTES
            DeEntry.of(compact, mode(ledger, s, o.alarmId), minutes, ledger.wantedSound(s.ns, o.alarmId, s.userId) ?: AlarmSound.DEFAULT,
                ledger.deviceSound(s.ns, o.alarmId) != null)
        }
        // Only merged events leave the journal. An unmerged one (its occurrence is not in the ledger) waits for a later ledger
        // update, bounded by occurrence expiry + the offline record window (30 days), then it is logged and dropped.
        val (expired, keepJournal) = snapshot.journal.filterNot { it.key in merged }
            .partition { now - Instant.fromEpochMilliseconds(it.atMs) > JOURNAL_RETENTION }
        expired.forEach { log.event("DE_JOURNAL_EXPIRED", "key" to it.key, "occurrenceId" to it.occurrenceId, "kind" to it.kind.name, "atMs" to it.atMs) }
        // A mark is obsolete once CE (committed) holds the occurrence open again, e.g. the receive switch turned back on.
        val open = entries.map { it.occurrenceId }.toSet()
        val cancelled = snapshot.cancelled.filter { it.untilMs > now.toEpochMilliseconds() && it.occurrenceId !in open }
        // A countdown matters only while that exact snooze is still pending in this boot.
        val snoozed = entries.filter { it.phase == CompactPhase.SNOOZED }.associate { it.occurrenceId to it.snoozeUntilMs }
        val clocks = snapshot.snoozeClocks.filter { snoozed[it.occurrenceId] == it.untilMs && it.boot == env.bootCount() }
        de.save(snapshot.copy(entries = entries, cancelled = cancelled, journal = keepJournal, snoozeClocks = clocks))
    }

    /**
     * Explicit local cancels reach DE before the CE commit (PRD 6.3.7: 이미 DE에 반영된 취소는 유지): future unstarted
     * occurrences, plus the ringing/snoozed ones for a local opt-out ([includeStarted]).
     */
    private fun markCancelled(ledger: LocalLedger, s: EngineSession, alarmId: String, now: Instant, includeStarted: Boolean) {
        val marks = ledger.openOccurrences(s.ns).filter { it.alarm_id == alarmId }.map { ledger.planned(it) }
            .filter {
                val status = ledger.loadMember(s.ns, it.id, s.userId)?.status(now) ?: MemberStatus.SCHEDULED
                (it.plannedAt > now && status == MemberStatus.SCHEDULED) || (includeStarted && (status == MemberStatus.RINGING || status == MemberStatus.SNOOZED))
            }
            .map { DeCancel(it.id, it.expiresAt.toEpochMilliseconds()) }
        if (marks.isEmpty()) return
        val snapshot = de.load()
        de.save(snapshot.copy(cancelled = snapshot.cancelled.filterNot { c -> marks.any { it.occurrenceId == c.occurrenceId } } + marks))
    }

    private fun mode(ledger: LocalLedger, s: EngineSession, alarmId: String): RingingMode =
        when (ledger.deviceSetting(s.ns, alarmId)?.mode) {
            RingingModeSetting.VIBRATE_ONLY -> RingingMode.VIBRATE_ONLY
            RingingModeSetting.SOUND_ONLY -> RingingMode.SOUND_ONLY
            RingingModeSetting.SOUND, null -> RingingMode.SOUND
        }

    // ------------------------------------------------------------------ same-boot monotonic snooze (PRD 6.3.9)

    /** Adds the countdown of an own snooze, measured on the monotonic clock of this boot ([elapsed] read with the action time). */
    private fun withSnoozeClock(snapshot: DeSnapshot, occurrenceId: String, action: MemberEvent.LocalAction, elapsed: Long?): DeSnapshot {
        val minutes = action.snoozeMinutes ?: return snapshot
        val boot = env.bootCount() ?: return snapshot
        elapsed ?: return snapshot
        val record = DeSnoozeClock(occurrenceId, (action.at + minutes.minutes).toEpochMilliseconds(), boot, elapsed + minutes.minutes.inWholeMilliseconds)
        return snapshot.copy(snoozeClocks = snapshot.snoozeClocks.filterNot { it.occurrenceId == occurrenceId } + record)
    }

    /** Countdowns of this boot expressed in the current wall time; other boots fall back to the UTC snoozeUntil. */
    private fun snoozeClock(snapshot: DeSnapshot, now: Instant): Map<String, MonotonicSnooze> {
        val boot = env.bootCount() ?: return emptyMap()
        val elapsed = env.elapsedRealtimeMs() ?: return emptyMap()
        // Wall and monotonic clocks drift by milliseconds between reads; only a real clock change (≥2 s) moves the trigger.
        return snapshot.snoozeClocks.filter { it.boot == boot }.mapNotNull {
            val until = Instant.fromEpochMilliseconds(it.untilMs)
            val due = now + (it.elapsedDueMs - elapsed).milliseconds
            if ((due - until).absoluteValue < MONOTONIC_TOLERANCE) null else it.occurrenceId to MonotonicSnooze(until, due)
        }.toMap()
    }

    // ------------------------------------------------------------------ Direct Boot (CE locked)

    private fun replay(entry: DeEntry, snapshot: DeSnapshot): MemberOccurrence =
        MemberReducer.reduceAll(entry.compact().seed(DE_USER), snapshot.journalFor(entry.occurrenceId).map { it.toMemberEvent() }).first

    /**
     * LOCKED_BOOT_COMPLETED and every event before first unlock: the DE copy is judged by the shared reconciler without
     * the rule. Recovery only schedules; [triggered] (an alarm trigger) may ring. Cancelled marks are never re-armed.
     */
    fun directBootReconcile(reason: String, triggered: String?) {
        val now = clock.now()
        val snapshot = de.load()
        snapshot.entries.filter { snapshot.isCancelled(it.occurrenceId) }.forEach { os.disarm(it.occurrenceId) }
        val live = snapshot.entries.filterNot { snapshot.isCancelled(it.occurrenceId) }
        val members = live.associate { it.occurrenceId to replay(it, snapshot) }
        val decisions = Reconciler.reconcilePinned(live.map { LedgerEntry(it.compact().occurrence, member = members.getValue(it.occurrenceId)) }, now,
            snoozeClock(snapshot, now))
        val events = mutableListOf<DeEvent>()
        val rings = mutableListOf<RingRequest>()
        decisions.forEach { d ->
            val entry = live.first { it.occurrenceId == d.occurrence.id }
            val member = members.getValue(entry.occurrenceId)
            val trigger = d.occurrence.id == triggered
            // snoozeAllowed is judged on the ringing state (after RingStarted), exactly as in the CE path.
            fun request(ringing: MemberOccurrence, cycle: String, startedAt: Instant, resumed: Boolean) = RingRequest(entry.occurrenceId, entry.alarmId, cycle,
                d.occurrence.plannedAt, startedAt, d.ringUntil!!, entry.mode, fittingSnooze(ringing, now, entry.snoozeMinutes),
                ringing.canSnooze(now, Participation.SNOOZE_STEPS.first()), false, false, null, resumed, entry.ringSound())
            when (d.action) {
                ReconcileAction.REGISTER -> armDirect(d.occurrence, d.at!!, TriggerKind.PLANNED)
                ReconcileAction.REGISTER_SNOOZE -> armDirect(d.occurrence, d.at!!, TriggerKind.SNOOZE)
                ReconcileAction.LATE_RING -> if (trigger) {
                    val started = MemberEvent.RingStarted(newId(), now)
                    events += DeEvent.of(entry.occurrenceId, started)
                    rings += request(MemberReducer.reduce(member, started).state, started.cycleId, now, resumed = false)
                } else armDirect(d.occurrence, now, TriggerKind.LATE)
                ReconcileAction.RESUME_RING -> {
                    val ring = member.currentRing!!
                    if (!ringing.isActive(entry.occurrenceId, ring.cycleId)) {
                        if (trigger) rings += request(member, ring.cycleId, ring.at, resumed = true) else armDirect(d.occurrence, now, TriggerKind.RESUME)
                    }
                }
                ReconcileAction.TIME_OUT -> {
                    events += DeEvent.of(entry.occurrenceId, MemberEvent.RingTimedOut(member.currentRing!!.cycleId, now))
                    os.disarm(entry.occurrenceId)
                    ringing.stop(entry.occurrenceId, StopReason.TIMEOUT)
                }
                ReconcileAction.MARK_MISSED -> {
                    events += DeEvent.of(entry.occurrenceId, MemberEvent.RecoveryMissed(now))
                    os.disarm(entry.occurrenceId)
                }
                ReconcileAction.FINALIZE, ReconcileAction.CANCEL, ReconcileAction.NONE -> {
                    os.disarm(entry.occurrenceId)
                    ringing.stop(entry.occurrenceId, StopReason.CLOSED)
                }
            }
        }
        // Write-ahead: the journal reaches DE before anything rings.
        if (events.isNotEmpty()) de.save(snapshot.copy(journal = snapshot.journal + events))
        if (triggered != null && decisions.none { it.occurrence.id == triggered && it.action in RINGING_ACTIONS }) {
            log.event("TRIGGER_STALE", "occurrenceId" to triggered, "storage" to "DE", "cancelled" to snapshot.isCancelled(triggered))
            if (decisions.none { it.occurrence.id == triggered }) os.disarm(triggered)
        }
        rings.forEach(::startRinging)
        log.event("RECONCILE", "reason" to reason, "storage" to "DE", "decisions" to decisions.size, "events" to events.size, "exact" to env.exactAlarmAllowed())
    }

    private fun armDirect(o: PlannedOccurrence, at: Instant, kind: TriggerKind) {
        val api = os.arm(OsTrigger(o.id, o.alarmId, at, kind))
        log.event(if (api == null) "ARM_FAILED" else "ARMED", "occurrenceId" to o.id, "kind" to kind.name, "api" to api?.name,
            "atMs" to at.toEpochMilliseconds(), "storage" to "DE")
    }

    private fun directBootAction(occurrenceId: String, type: ActionType, elapsed: Long?, snoozeMinutes: Int?): ActionResult {
        val now = clock.now()
        val snapshot = de.load()
        val entry = snapshot.entry(occurrenceId)?.takeUnless { snapshot.isCancelled(occurrenceId) }
            ?: return ActionResult.Rejected("UNKNOWN_OCCURRENCE")
        // Group scope needs the CE consent copy: before unlock every own action is SELF (group control deferred).
        val replayed = replay(entry, snapshot)
        val action = MemberEvent.LocalAction(newId(), type, ActionScope.SELF_DEVICES, now,
            if (type == ActionType.SNOOZE) snoozeMinutes ?: fittingSnooze(replayed, now, entry.snoozeMinutes) else null)
        val reduced = MemberReducer.reduce(replayed, action)
        if (reduced.outcome != Outcome.APPLIED) return rejected(occurrenceId, type, reduced)
        de.save(withSnoozeClock(snapshot, occurrenceId, action, elapsed).let { it.copy(journal = it.journal + DeEvent.of(occurrenceId, action)) })
        ringing.stop(occurrenceId, if (type == ActionType.DISMISS) StopReason.DISMISS else StopReason.SNOOZE)
        directBootReconcile("ACTION", triggered = null)
        val until = reduced.state.journal.last().snoozeUntil
        log.event("ACTION", "occurrenceId" to occurrenceId, "type" to type.name, "scope" to action.scope.name, "storage" to "DE",
            "snoozeUntilMs" to until?.toEpochMilliseconds())
        return ActionResult.Applied(type, until)
    }

    /**
     * PRD 7.3 실행 보고: [occurrenceId] as the server verifies a report of it — an occurrence of the signed-in account's alarms only
     * (a local alarm, the 1-minute test's too, is this device's alone) and only once the ledger is readable (before the first
     * unlock there is no session to report with). Null otherwise.
     */
    fun executionTarget(occurrenceId: String): ExecutionTarget? {
        val ledger = ledgerAccess() ?: return null
        val (s, row) = occurrenceOf(ledger, occurrenceId) ?: return null
        if (!isAccount(s)) return null
        val o = ledger.planned(row)
        return ExecutionTarget(s.userId, o.alarmId, o.scheduleVersion, o.plannedAt)
    }

    /** What the ringing screen shows beyond the ring request (A5): the alarm's name, group or not (and which), snoozes so far. */
    data class RingDetails(val alarmId: String, val title: String?, val group: Boolean, val snoozesUsed: Int, val groupId: String? = null)

    /** From the ledger after the first unlock; before it only the DE copy's snooze count (no name — PRD 4). */
    fun ringDetails(occurrenceId: String): RingDetails? {
        val ledger = ledgerAccess() ?: run {
            val snapshot = de.load()
            val entry = snapshot.entry(occurrenceId) ?: return null
            return RingDetails(entry.alarmId, null, false, replay(entry, snapshot).totalSnoozeCount)
        }
        val (s, row) = occurrenceOf(ledger, occurrenceId) ?: return null
        val o = ledger.planned(row)
        val definition = ledger.loadRecord(s.ns, o.alarmId)?.definition
        return RingDetails(o.alarmId, definition?.title, definition?.scope == AlarmScope.GROUP,
            initialMember(ledger, s, o).totalSnoozeCount, definition?.groupId)
    }

    private fun directBootDismissHere(occurrenceId: String): ActionResult {
        val now = clock.now()
        val snapshot = de.load()
        val entry = snapshot.entry(occurrenceId)?.takeUnless { snapshot.isCancelled(occurrenceId) }
            ?: return ActionResult.Rejected("UNKNOWN_OCCURRENCE")
        val event = MemberEvent.DismissedHere(now)
        val reduced = MemberReducer.reduce(replay(entry, snapshot), event)
        if (reduced.outcome != Outcome.APPLIED) return rejected(occurrenceId, ActionType.DISMISS, reduced)
        de.save(snapshot.copy(journal = snapshot.journal + DeEvent.of(occurrenceId, event)))
        ringing.stop(occurrenceId, StopReason.DISMISS)
        directBootReconcile("ACTION", triggered = null)
        log.event("DISMISSED_HERE", "occurrenceId" to occurrenceId, "storage" to "DE")
        return ActionResult.Applied(ActionType.DISMISS, null)
    }

    /** Appends one DE event only when the shared reducer would apply it to the DE replay. */
    private fun directBootEvent(occurrenceId: String, event: MemberEvent) {
        val snapshot = de.load()
        val entry = snapshot.entry(occurrenceId) ?: return
        if (MemberReducer.reduce(replay(entry, snapshot), event).outcome != Outcome.APPLIED) return
        de.save(snapshot.copy(journal = snapshot.journal + DeEvent.of(occurrenceId, event)))
    }

    // ------------------------------------------------------------------ status (debug probe, diagnostics)

    data class OccurrenceStatus(
        val occurrenceId: String, val alarmId: String, val plannedAt: Instant, val desired: String, val desiredAt: Instant?,
        val applied: String, val api: String?, val triggerAt: Instant?, val status: MemberStatus, val cycleId: String?, val totalSnoozes: Int,
    )

    data class Status(
        val unlocked: Boolean, val ns: String?, val alarms: List<String>, val open: List<OccurrenceStatus>, val pendingOutbox: Long,
        val deEntries: Int, val deJournal: Int, val deCancelled: Int, val exact: Boolean,
    )

    fun status(): Status {
        val snapshot = de.load()
        val ledger = ledgerAccess()
            ?: return Status(false, null, emptyList(), emptyList(), 0, snapshot.entries.size, snapshot.journal.size, snapshot.cancelled.size, env.exactAlarmAllowed())
        val all = sessions(ledger)
        val now = clock.now()
        val open = all.flatMap { s -> ledger.openOccurrences(s.ns).map { s to it } }.map { (s, row) ->
            val member = ledger.loadMember(s.ns, row.occurrence_id, s.userId)
            val reservation = ledger.reservation(s.ns, row.occurrence_id)
            OccurrenceStatus(row.occurrence_id, row.alarm_id, Instant.fromEpochMilliseconds(row.planned_at_ms), row.desired_state,
                row.desired_at_ms?.let(Instant::fromEpochMilliseconds), row.applied_state, reservation?.api,
                reservation?.trigger_at_ms?.let(Instant::fromEpochMilliseconds),
                member?.status(now) ?: if (now >= Instant.fromEpochMilliseconds(row.planned_at_ms) + 60.minutes) MemberStatus.EXPIRED else MemberStatus.SCHEDULED,
                member?.currentRing?.cycleId, member?.totalSnoozeCount ?: 0)
        }
        return Status(true, all.joinToString(",") { it.ns }, all.flatMap { ledger.alarmIds(it.ns) }, open, all.sumOf { ledger.outboxCount(it.ns, "PENDING") },
            snapshot.entries.size, snapshot.journal.size, snapshot.cancelled.size, env.exactAlarmAllowed())
    }

    companion object {
        /**
         * How long a group action's send is held for 나만 (PRD 4·6.4 개정 10). The ringing screen counts 5 seconds; the extra second
         * keeps a 나만 pressed at the last moment ahead of the sender, which takes the row only once it is due.
         */
        val GROUP_HOLD: kotlin.time.Duration = kotlin.time.Duration.parse("6s")

        /** An account's namespace: `account:<userId>` (the network side's `AccountLedger.ns` is the same). */
        const val ACCOUNT_NS = "account:"
        /** The revision `POST /imports` gives the alarm it makes (I3-5). */
        private const val IMPORTED_REVISION = 1L
        /** An account change's part that was taken or already held: what came with it (a binding) may follow. */
        private val TAKEN = setOf(Outcome.APPLIED, Outcome.DUPLICATE)
        fun accountNs(accountId: String) = "$ACCOUNT_NS$accountId"

        /** Placeholder user for DE replays; merges into CE always use the session user. */
        const val DE_USER = "direct-boot"
        private val RINGING_ACTIONS = setOf(ReconcileAction.LATE_RING, ReconcileAction.RESUME_RING)
        /** Unmerged DE journal retention: occurrence expiry + the offline own-action record window (M1: 30 days). */
        val JOURNAL_RETENTION = RingingContract.OCCURRENCE_EXPIRY + MemberActionGate.OFFLINE_RECORD_WINDOW
        /** Below this, wall vs monotonic differences are read jitter/NTP slew, not a clock change; the UTC trigger stays. */
        val MONOTONIC_TOLERANCE = 2.seconds

        private fun RingingMode.setting() = when (this) {
            RingingMode.VIBRATE_ONLY -> RingingModeSetting.VIBRATE_ONLY
            RingingMode.SOUND -> RingingModeSetting.SOUND
            RingingMode.SOUND_ONLY -> RingingModeSetting.SOUND_ONLY
        }
    }
}
