package app.larmu.core.data.sync

import androidx.room.withTransaction
import app.larmu.core.data.db.AccountAlarmEntity
import app.larmu.core.data.db.AccountBindingEntity
import app.larmu.core.data.db.AccountDao
import app.larmu.core.data.db.AccountEffectEntity
import app.larmu.core.data.db.AccountGroupEntity
import app.larmu.core.data.db.AccountInboxEntity
import app.larmu.core.data.db.AccountOwnStateEntity
import app.larmu.core.data.db.AccountParticipationEntity
import app.larmu.core.data.db.AccountScheduleVersionEntity
import app.larmu.core.data.db.AccountSyncEntity
import app.larmu.core.data.db.LarmuDatabase
import app.larmu.core.data.db.PendingAckEntity
import app.larmu.core.data.net.GroupDto
import app.larmu.core.data.net.SyncSnapshotDto
import app.larmu.core.data.net.TombstoneDto
import app.larmu.core.logic.ApplyResult
import app.larmu.core.logic.protocol.AckReason
import app.larmu.core.logic.protocol.AckStatus
import app.larmu.core.logic.protocol.AlarmDeleteBody
import app.larmu.core.logic.protocol.AlarmUpsertBody
import app.larmu.core.logic.protocol.BindingDto
import app.larmu.core.logic.protocol.Body
import app.larmu.core.logic.protocol.ConsentChangedBody
import app.larmu.core.logic.protocol.DefinitionDto
import app.larmu.core.logic.protocol.EffectDto
import app.larmu.core.logic.protocol.Envelope
import app.larmu.core.logic.protocol.MemberStateChangedBody
import app.larmu.core.logic.protocol.OwnStateDto
import app.larmu.core.logic.protocol.ParticipationChangedBody
import app.larmu.core.logic.protocol.ParticipationDto
import app.larmu.core.logic.protocol.RemoteEffectRevokedBody
import app.larmu.core.logic.protocol.ScheduleDto
import app.larmu.core.logic.protocol.SessionRevokedBody
import app.larmu.core.logic.protocol.SharingChangedBody
import app.larmu.core.logic.protocol.SnoozeOccurrenceBody
import app.larmu.core.logic.protocol.StopOccurrenceBody
import app.larmu.core.logic.protocol.SyncFetchHintBody
import app.larmu.core.logic.ring.OwnKind
import app.larmu.core.logic.sync.Revisions
import dagger.Lazy
import kotlinx.serialization.json.Json
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/** Whose account ledger: the signed-in account and this device's row. */
data class LedgerKey(val userId: String, val deviceId: String)

/**
 * One event of a page as the ledger takes it: applied ([Apply]; acknowledged once the alarm core took it, ADR 0045) or only
 * acknowledged ([Ack]).
 */
sealed interface PageItem {
    data class Apply(val envelope: Envelope, val body: Body) : PageItem
    data class Ack(val eventId: String, val status: AckStatus, val reason: AckReason?, val eventSeq: Long) : PageItem
}

/** What the ledger holds, every table in key order (the contract tests compare two ledgers with it; R3-2b reads it). */
data class AccountView(
    val alarms: List<AccountAlarmEntity>,
    val versions: List<AccountScheduleVersionEntity>,
    val participations: List<AccountParticipationEntity>,
    val bindings: List<AccountBindingEntity>,
    val ownStates: List<AccountOwnStateEntity>,
    val effects: List<AccountEffectEntity>,
    val groups: List<AccountGroupEntity>,
)

/**
 * The account ledger (R3-2, ADR 0044): the server's state for the signed-in account on this device, replaced whole by a
 * snapshot and moved on by the events after its cursor. Each kind is guarded by its own revision (PRD 6.4, SPEC.md 5.1
 * [Revisions.guard]): the alarm's definition, the participation, this device's binding, each occurrence's own state (but its
 * remote snooze count, the largest the server gave: a lower bound of the server's, ADR 0044 decision 5); an effect's content
 * never changes, and a delete leaves a tombstone nothing brings back. A page's events, its ACKs and the cursor after it are
 * written in one transaction, so a page is taken whole or not at all.
 *
 * What the alarm core judges — an own state, a group effect, a revocation — goes with it into the inbox (R3-2b, ADR 0045), in
 * the order taken, for [AccountHandoff] to hand over. An event's ACK is then the alarm core's verdict when it carries such a
 * delivery for its occurrence (a command, MEMBER_STATE_CHANGED, REMOTE_EFFECT_REVOKED), else the ledger's: APPLIED, held
 * until the alarm core ran a pass with it ([AccountHandoff.release]), or STALE with why.
 *
 * The database comes through [Lazy] and is first opened by a call here, which only runs signed in (after the first unlock).
 */
@Singleton
class AccountLedger @Inject constructor(private val database: Lazy<LarmuDatabase>) {
    private val db get() = database.get()
    private val dao: AccountDao get() = db.account()

    /** The cursor to read on from for [key] (null: a snapshot first); another account or device row wipes the ledger. */
    suspend fun open(key: LedgerKey): Long? = db.withTransaction {
        val row = dao.sync()
        if (row != null && row.userId == key.userId && row.deviceId == key.deviceId) return@withTransaction row.cursor
        wipe(acks = true)
        dao.putSync(AccountSyncEntity(userId = key.userId, deviceId = key.deviceId, cursor = null, snapshotAt = null))
        null
    }

    /** The next read is a snapshot (410, a hint, a group not known yet). */
    suspend fun dropCursor(key: LedgerKey): Boolean = db.withTransaction {
        if (!owns(key)) return@withTransaction false
        dao.setCursor(null)
        true
    }

    /**
     * Replaces the ledger with [snapshot] and reads on from its cursor. Pending ACKs stay (their events are the same account's).
     * False when the ledger is no longer [key]'s (another sign-in meanwhile): nothing written.
     */
    suspend fun replace(key: LedgerKey, snapshot: SyncSnapshotDto): Boolean = db.withTransaction {
        if (!owns(key)) return@withTransaction false
        wipe(acks = false)
        val inbox = mutableListOf<AccountInboxEntity>()
        for (g in snapshot.groups) dao.putGroup(groupRow(g))
        for (t in snapshot.tombstones) dao.putAlarm(tombstoneRow(t))
        for (a in snapshot.alarms) {
            val id = a.definition.alarmId
            val deletedAt = a.definition.deletedAt
            if (deletedAt != null) {
                dao.putAlarm(tombstoneRow(id, a.definition.revision, deletedAt, deletedAt))
                continue
            }
            dao.putAlarm(alarmRow(a.definition))
            dao.putVersions(a.versions.map { versionRow(id, it) })
            a.participation?.let { if (it.userId == key.userId) dao.putParticipation(participationRow(it)) }
            a.binding?.let { if (it.deviceId == key.deviceId) dao.putBinding(bindingRow(it)) }
            for (s in a.ownStates) {
                if (blank(s)) continue
                dao.putOwnState(ownStateRow(id, s))
                inbox += Delivery.state(id, s).row("$SNAPSHOT_EVENT:state:${s.occurrenceId}:${s.revision}", a.membershipEpoch, snapshot.cursor)
            }
            for (e in a.effects) {
                dao.putEffect(effectRow(id, e, revoked = false))
                inbox += Delivery.effect(id, e).row("$SNAPSHOT_EVENT:effect:${e.effectId}", a.membershipEpoch, snapshot.cursor)
            }
        }
        if (inbox.isNotEmpty()) dao.putInbox(inbox)
        dao.putSync(AccountSyncEntity(userId = key.userId, deviceId = key.deviceId, cursor = snapshot.cursor, snapshotAt = snapshot.generatedAt.toEpochMilli()))
        true
    }

    /**
     * Takes one page: applies its events in order, writes their ACKs and moves the cursor to [cursor] (null: a snapshot is
     * next). False when the ledger is no longer [key]'s: nothing written. [now] is the version pruning's clock.
     */
    suspend fun take(key: LedgerKey, items: List<PageItem>, cursor: Long?, now: Instant): Boolean = db.withTransaction {
        if (!owns(key)) return@withTransaction false
        val inbox = mutableListOf<AccountInboxEntity>()
        val acks = items.mapNotNull { item ->
            when (item) {
                is PageItem.Ack -> PendingAckEntity(item.eventId, item.status.name, null, item.reason?.name, item.eventSeq)
                is PageItem.Apply -> {
                    val env = item.envelope
                    val out = mutableListOf<Delivery>()
                    val result = apply(key, env, item.body, now, out)
                    val verdict = verdictOf(item.body, out)
                    out.mapTo(inbox) { it.row(env.eventId, env.membershipEpoch, env.eventSeq, ack = it === verdict, appliedRevision = env.aggregateRevision) }
                    if (verdict != null) null else ackOf(env, item.body, result)
                }
            }
        }
        if (inbox.isNotEmpty()) dao.putInbox(inbox)
        if (acks.isNotEmpty()) dao.putAcks(acks)
        dao.setCursor(cursor)
        true
    }

    /**
     * The delivery whose judgment is [body]'s ACK: a command's effect (else its state), a MEMBER_STATE_CHANGED's state, a
     * REMOTE_EFFECT_REVOKED's first revocation; null when the event has none (its main member is not an occurrence's, or the
     * ledger took nothing of it).
     */
    private fun verdictOf(body: Body, out: List<Delivery>): Delivery? = when (body) {
        is StopOccurrenceBody, is SnoozeOccurrenceBody -> out.firstOrNull { it.kind == Delivery.EFFECT } ?: out.firstOrNull { it.kind == Delivery.STATE }
        is MemberStateChangedBody, is RemoteEffectRevokedBody -> out.firstOrNull()
        else -> null
    }

    /**
     * The ledger's ACK of an event the alarm core gives no verdict on: taken (applied, or as held already) is APPLIED once the
     * alarm core ran a pass with it (held); refused (older than held, versions out of order) is STALE with why; a revoked
     * session, a hint and a type this app does not model are RECEIVED (R3-5 and the caller act on the first two).
     */
    private fun ackOf(env: Envelope, body: Body, result: ApplyResult): PendingAckEntity = when {
        body is SessionRevokedBody || body is SyncFetchHintBody || body is Body.Opaque ->
            PendingAckEntity(env.eventId, AckStatus.RECEIVED.name, null, null, env.eventSeq)
        result == ApplyResult.APPLIED || result == ApplyResult.DUPLICATE ->
            PendingAckEntity(env.eventId, AckStatus.APPLIED.name, env.aggregateRevision, null, env.eventSeq, held = true)
        else -> PendingAckEntity(env.eventId, AckStatus.STALE.name, null, result.name, env.eventSeq)
    }

    /** The membership epoch of each group the ledger knows (what a group message's envelope is checked against). */
    suspend fun membershipEpochs(): Map<String, Long> = dao.groups().associate { it.groupId to it.membershipEpoch }

    /** The ACKs waiting to be sent, oldest event first (every account's: the ledger holds one at a time). */
    suspend fun pendingAcks(limit: Int): List<PendingAckEntity> = dao.acks(limit)

    /** [key]'s ACKs waiting to be sent: none while the ledger is another account's (or device row's). */
    suspend fun pendingAcks(key: LedgerKey, limit: Int): List<PendingAckEntity> = db.withTransaction {
        if (owns(key)) dao.acks(limit) else emptyList()
    }

    /** Whether the alarm core has something to take: deliveries waiting, or ACKs held for its pass. */
    suspend fun awaitsCore(): Boolean = dao.inbox().isNotEmpty() || dao.allAcks().any { it.held }

    /** Every ACK waiting, held ones too (tests read it). */
    internal suspend fun allAcks(): List<PendingAckEntity> = dao.allAcks()

    /** The deliveries waiting for the alarm core (tests read them). */
    internal suspend fun inbox(): List<AccountInboxEntity> = dao.inbox()

    /** Removes sent ACKs of [key]'s; false (nothing removed) when the ledger is no longer [key]'s. */
    suspend fun dropAcks(key: LedgerKey, eventIds: List<String>): Boolean = db.withTransaction {
        if (!owns(key)) return@withTransaction false
        if (eventIds.isNotEmpty()) dao.dropAcks(eventIds)
        true
    }

    suspend fun state(): AccountSyncEntity? = dao.sync()

    suspend fun view(): AccountView = db.withTransaction {
        AccountView(dao.alarms(), dao.allVersions(), dao.participations(), dao.bindings(), dao.ownStates(), dao.effects(), dao.groups())
    }

    /** Everything of the account goes (sign-out is R3-5's). */
    suspend fun clear() = db.withTransaction {
        wipe(acks = true)
        dao.clearSync()
    }

    // --------------------------------------------------------------------------------------------------- applying events

    /** One event's change, each member under its own guard; the outcome of its main member (tests read it). */
    internal suspend fun apply(
        key: LedgerKey,
        envelope: Envelope,
        body: Body,
        now: Instant,
        out: MutableList<Delivery> = mutableListOf(),
    ): ApplyResult = when (body) {
        is AlarmUpsertBody -> {
            val id = body.definition.alarmId
            val definition = upsertDefinition(body.definition, now)
            if (definition != ApplyResult.REJECTED && !gone(id)) {
                body.participation?.let { participation(key, it) }
                body.binding?.let { binding(key, it) }
                for (s in body.ownStates) ownState(id, s, out)
                for (e in body.effects) effect(id, e, out)
            }
            definition
        }
        is AlarmDeleteBody -> delete(body.alarmId, body.revision, body.deletedAt, body.effectiveAt)
        is MemberStateChangedBody -> if (gone(body.alarmId)) ApplyResult.STALE else ownState(body.alarmId, body.state, out)
        is StopOccurrenceBody -> occurrenceCommand(body.alarmId, body.state, body.effect, out)
        is SnoozeOccurrenceBody -> occurrenceCommand(body.alarmId, body.state, body.effect, out, snooze = body)
        is ConsentChangedBody -> if (gone(body.participation.alarmId)) ApplyResult.STALE else participation(key, body.participation)
        is ParticipationChangedBody -> {
            val id = body.participation.alarmId
            if (gone(id)) {
                ApplyResult.STALE
            } else {
                body.binding?.let { binding(key, it) }
                participation(key, body.participation)
            }
        }
        is RemoteEffectRevokedBody -> revoke(body.occurrenceId, body.effectIds, out)
        is SharingChangedBody -> sharing(body)
        // Taken as received: a revoked session is R3-5's, a hint is answered by the caller (a snapshot).
        is SessionRevokedBody, is SyncFetchHintBody, is Body.Opaque -> ApplyResult.DUPLICATE
    }

    private suspend fun gone(alarmId: String): Boolean = dao.alarm(alarmId)?.deletedAt != null

    private suspend fun occurrenceCommand(
        alarmId: String,
        state: OwnStateDto?,
        effect: EffectDto?,
        out: MutableList<Delivery>,
        snooze: SnoozeOccurrenceBody? = null,
    ): ApplyResult {
        if (gone(alarmId)) return ApplyResult.STALE
        val results = listOfNotNull(
            state?.let { ownState(alarmId, it, out) },
            effect?.let { effect(alarmId, it, out) },
            snooze?.let { remoteSnoozes(alarmId, it) },
        )
        return results.firstOrNull { it == ApplyResult.APPLIED } ?: results.firstOrNull() ?: ApplyResult.DUPLICATE
    }

    /**
     * The recipient's remote snooze count after a snooze ([SnoozeOccurrenceBody.remoteSnoozeCount], the server's gate, which
     * only grows). The server's own state carries it (`openOwnStates`: the member's row with the gate's count), and a remote
     * snooze comes without one — so the held own state takes the count, and one not held is the row the server has then: the
     * one the action made at [SnoozeOccurrenceBody.memberStateRevision] 0 (NONE). Above 0 the ledger lacks the row's content
     * (this device's own action, whose answer R3-4 writes): nothing is made up, the count comes with the next own state.
     *
     * The count is a lower bound of the server's (ADR 0044 decision 5): a remote snooze is a command, which the server leaves
     * out of a page once it expired (120 s) while the cursor moves on, so a remote snooze read late leaves the count to the
     * next own state or snapshot. Never above the server's: every carrier holds the gate's count at some moment.
     */
    private suspend fun remoteSnoozes(alarmId: String, b: SnoozeOccurrenceBody): ApplyResult {
        val current = dao.ownState(b.occurrenceId)
        val row = when {
            current != null -> current.takeIf { raised(it, b.remoteSnoozeCount) }?.copy(remoteSnoozeCount = b.remoteSnoozeCount)
            b.memberStateRevision == 0L && b.remoteSnoozeCount > 0 -> AccountOwnStateEntity(
                occurrenceId = b.occurrenceId, alarmId = alarmId, kind = OwnKind.NONE.name, snoozeUntil = null, ownSnoozeCount = 0,
                remoteSnoozeCount = b.remoteSnoozeCount, revision = 0, actionAt = null, lastActionId = null,
            )
            else -> null
        } ?: return ApplyResult.DUPLICATE
        dao.putOwnState(row)
        return ApplyResult.APPLIED
    }

    /** Whether [count], one the server's gate had (it only grows), is more than [held] knows. */
    private fun raised(held: AccountOwnStateEntity, count: Int) = count > held.remoteSnoozeCount

    /** A definition and its current version: a newer revision applies; versions out of order refuse it whole. */
    private suspend fun upsertDefinition(d: DefinitionDto, now: Instant): ApplyResult {
        val current = dao.alarm(d.alarmId)
        if (current?.deletedAt != null) return ApplyResult.STALE
        d.deletedAt?.let { return delete(d.alarmId, d.revision, it, it) }
        val guard = Revisions.guard(current?.revision, d.revision)
        if (guard != ApplyResult.APPLIED) return guard
        val known = dao.versions(d.alarmId).filter { it.version != d.schedule.scheduleVersion }
        val merged = (known + versionRow(d.alarmId, d.schedule)).sortedBy { it.version }
        if (merged.zipWithNext().any { (a, b) -> a.effectiveAt >= b.effectiveAt }) return ApplyResult.REJECTED
        dao.putAlarm(alarmRow(d))
        dao.putVersions(listOf(versionRow(d.alarmId, d.schedule)))
        dao.keepVersions(d.alarmId, kept(merged, now.minus(OCCURRENCE_OPEN_FOR)))
        return ApplyResult.APPLIED
    }

    /** A tombstone (AlarmCopy.delete): one already there is a duplicate, an older revision than held is stale. */
    private suspend fun delete(alarmId: String, revision: Long, deletedAt: Instant, effectiveAt: Instant): ApplyResult {
        val current = dao.alarm(alarmId)
        if (current?.deletedAt != null) return ApplyResult.DUPLICATE
        if (current != null && revision <= current.revision) return ApplyResult.STALE
        dao.putAlarm(tombstoneRow(alarmId, revision, deletedAt, effectiveAt))
        dao.dropVersions(alarmId)
        dao.dropParticipation(alarmId)
        dao.dropBinding(alarmId)
        dao.dropOwnStates(alarmId)
        dao.dropEffects(alarmId)
        return ApplyResult.APPLIED
    }

    private suspend fun participation(key: LedgerKey, p: ParticipationDto): ApplyResult {
        if (p.userId != key.userId) return ApplyResult.STALE
        val guard = Revisions.guard(dao.participation(p.alarmId)?.revision, p.revision)
        if (guard == ApplyResult.APPLIED) dao.putParticipation(participationRow(p))
        return guard
    }

    private suspend fun binding(key: LedgerKey, b: BindingDto): ApplyResult {
        if (b.deviceId != key.deviceId) return ApplyResult.STALE
        val guard = Revisions.guard(dao.binding(b.alarmId)?.revision, b.revision)
        if (guard == ApplyResult.APPLIED) dao.putBinding(bindingRow(b))
        return guard
    }

    /**
     * An own state: its revision guards all but the remote snooze count, which is the largest any carrier gave ([raised]): a
     * newer state never lowers it, and a duplicate or stale one may still raise it. A newer revision goes to the alarm core as
     * it came (its member reducer guards the revision too; a count raised alone does not: ADR 0045).
     */
    private suspend fun ownState(alarmId: String, s: OwnStateDto, out: MutableList<Delivery>): ApplyResult {
        if (blank(s)) return ApplyResult.DUPLICATE
        val current = dao.ownState(s.occurrenceId)
        val guard = Revisions.guard(current?.revision, s.revision)
        if (guard == ApplyResult.APPLIED) {
            dao.putOwnState(ownStateRow(alarmId, s).let { it.copy(remoteSnoozeCount = maxOf(it.remoteSnoozeCount, current?.remoteSnoozeCount ?: 0)) })
            out += Delivery.state(alarmId, s)
            return guard
        }
        if (current == null || !raised(current, s.remoteSnoozeCount)) return guard
        dao.putOwnState(current.copy(remoteSnoozeCount = s.remoteSnoozeCount))
        return ApplyResult.APPLIED
    }

    /**
     * An effect is kept as it first came; one known only from its revocation gets its content and stays revoked. Its first
     * coming goes to the alarm core, which judges it then (its member reducer refuses a revoked one).
     */
    private suspend fun effect(alarmId: String, e: EffectDto, out: MutableList<Delivery>): ApplyResult {
        val current = dao.effect(e.effectId)
        if (current != null && current.type != null) return ApplyResult.DUPLICATE
        val revoked = current?.revoked == true
        dao.putEffect(effectRow(alarmId, e, revoked = revoked))
        // Revoked before it came, by an event that could not name its alarm: the alarm core learns of that first.
        if (revoked) out += Delivery.revoked(alarmId, e.occurrenceId, e.effectId)
        out += Delivery.effect(alarmId, e)
        return ApplyResult.APPLIED
    }

    /** Each effect not revoked yet becomes revoked, here and in the alarm core (of the alarm the ledger knows it by, if any). */
    private suspend fun revoke(occurrenceId: String, effectIds: List<String>, out: MutableList<Delivery>): ApplyResult {
        var changed = false
        for (id in effectIds) {
            val current = dao.effect(id)
            if (current?.revoked == true) continue
            dao.putEffect(current?.copy(revoked = true) ?: revokedOnly(id, occurrenceId))
            current?.alarmId?.let { out += Delivery.revoked(it, occurrenceId, id) }
            changed = true
        }
        return if (changed) ApplyResult.APPLIED else ApplyResult.DUPLICATE
    }

    private suspend fun sharing(b: SharingChangedBody): ApplyResult {
        val current = dao.group(b.groupId) ?: return ApplyResult.STALE
        val guard = Revisions.guard(current.shareRevision, b.shareRevision)
        if (guard == ApplyResult.APPLIED) dao.putGroup(current.copy(shareResponse = b.shareResponse, shareRevision = b.shareRevision))
        return guard
    }

    private suspend fun owns(key: LedgerKey): Boolean = dao.sync()?.let { it.userId == key.userId && it.deviceId == key.deviceId } == true

    private suspend fun wipe(acks: Boolean) {
        dao.clearAlarms()
        dao.clearVersions()
        dao.clearParticipations()
        dao.clearBindings()
        dao.clearOwnStates()
        dao.clearEffects()
        dao.clearGroups()
        if (acks) {
            dao.clearAcks()
            // Another account's or device row's deliveries never reach the alarm core.
            dao.clearInbox()
        }
    }

    /** What the alarm core is to take of an event ([AccountInboxEntity]): its occurrence, kind and content. */
    internal class Delivery(val alarmId: String, val occurrenceId: String, val kind: String, val payload: String) {
        /**
         * Its inbox row for the event [eventId]. A revocation's event ID is the event's and the effect's: one event may revoke
         * several, and the member reducer takes an event ID once.
         */
        fun row(eventId: String, membershipEpoch: Long?, eventSeq: Long, ack: Boolean = false, appliedRevision: Long? = null) =
            AccountInboxEntity(
                occurrenceId = occurrenceId, alarmId = alarmId, kind = kind, eventId = if (kind == REVOKED) "$eventId:$payload" else eventId,
                membershipEpoch = membershipEpoch,
                payload = payload, ack = ack, appliedRevision = appliedRevision, eventSeq = eventSeq,
            )

        companion object {
            const val STATE = "STATE"
            const val EFFECT = "EFFECT"
            const val REVOKED = "REVOKED"

            fun state(alarmId: String, s: OwnStateDto) = Delivery(alarmId, s.occurrenceId, STATE, PAYLOADS.encodeToString(OwnStateDto.serializer(), s))
            fun effect(alarmId: String, e: EffectDto) = Delivery(alarmId, e.occurrenceId, EFFECT, PAYLOADS.encodeToString(EffectDto.serializer(), e))
            fun revoked(alarmId: String, occurrenceId: String, effectId: String) = Delivery(alarmId, occurrenceId, REVOKED, effectId)
        }
    }

    companion object {
        /** The event ID prefix of a snapshot's deliveries (it has no events): each is an own state at a revision, or an effect. */
        const val SNAPSHOT_EVENT = "snapshot"

        /** The inbox's payloads: the wire's own DTOs. */
        internal val PAYLOADS = Json { encodeDefaults = false }

        /**
         * How long an occurrence stays open (server `domain.OccurrenceOpenFor`): a version whose window ended before now minus
         * this owns no open occurrence and goes, as the snapshot leaves it out (`keptVersions`).
         */
        val OCCURRENCE_OPEN_FOR: Duration = Duration.ofMinutes(60)

        /**
         * The versions a snapshot keeps (AlarmVersions.prune on the stored rows): one whose window — up to the next version's
         * moment — ends after [retainAfter], and always the last.
         */
        internal fun kept(sorted: List<AccountScheduleVersionEntity>, retainAfter: Instant): List<Long> =
            sorted.filterIndexed { k, _ -> k == sorted.lastIndex || sorted[k + 1].effectiveAt > retainAfter.toEpochMilli() }.map { it.version }

        /**
         * The own state nothing has happened to: NONE at revision 0 with no counts. The server keeps such a row for every member
         * an action on the occurrence locked (the actor's fan-out candidates, `lockMember`) and a snapshot carries it, though no
         * event ever does: the ledger keeps none, as if there were no row (the same state).
         */
        internal fun blank(s: OwnStateDto) = s.kind == OwnKind.NONE && s.revision == 0L && s.ownSnoozeCount == 0 && s.remoteSnoozeCount == 0 &&
            s.snoozeUntil == null && s.actionAt == null && s.lastActionId == null

        internal fun alarmRow(d: DefinitionDto) = AccountAlarmEntity(
            alarmId = d.alarmId, revision = d.revision, scope = d.scope.name, ownerUserId = d.ownerUserId, groupId = d.groupId,
            title = d.title, updatedAt = d.updatedAt?.toEpochMilli(), ringableFrom = d.ringableFrom?.toEpochMilli(), deletedAt = null, deleteEffectiveAt = null,
        )

        internal fun tombstoneRow(alarmId: String, revision: Long, deletedAt: Instant, effectiveAt: Instant) = AccountAlarmEntity(
            alarmId = alarmId, revision = revision, scope = null, ownerUserId = null, groupId = null, title = null, updatedAt = null,
            ringableFrom = null, deletedAt = deletedAt.toEpochMilli(), deleteEffectiveAt = effectiveAt.toEpochMilli(),
        )

        internal fun tombstoneRow(t: TombstoneDto) = tombstoneRow(t.alarmId, t.revision, t.deletedAt, t.effectiveAt)

        internal fun versionRow(alarmId: String, v: ScheduleDto) = AccountScheduleVersionEntity(
            alarmId = alarmId, version = v.scheduleVersion, effectiveAt = v.effectiveAt.toEpochMilli(),
            localMinute = v.localTime.hour * 60 + v.localTime.minute, weekdays = v.weekdays, zoneId = v.zoneId,
            startDate = v.startDate.toString(), endDate = v.endDate?.toString(), enabled = v.enabled,
        )

        internal fun participationRow(p: ParticipationDto) = AccountParticipationEntity(
            alarmId = p.alarmId, revision = p.revision, optedIn = p.optedIn, membershipEpoch = p.membershipEpoch,
            snoozeMinutes = p.snoozeMinutes, dismissScope = p.dismissScope.name, snoozeScope = p.snoozeScope.name,
            allowRemoteDismiss = p.allowRemoteDismiss, allowRemoteSnooze = p.allowRemoteSnooze,
            dismissConsentEpoch = p.dismissConsentEpoch, snoozeConsentEpoch = p.snoozeConsentEpoch,
            optedInAt = p.optedInAt?.toEpochMilli(), sound = p.sound,
        )

        internal fun bindingRow(b: BindingDto) = AccountBindingEntity(alarmId = b.alarmId, deviceId = b.deviceId, enabled = b.enabled, revision = b.revision)

        internal fun ownStateRow(alarmId: String, s: OwnStateDto) = AccountOwnStateEntity(
            occurrenceId = s.occurrenceId, alarmId = alarmId, kind = s.kind.name, snoozeUntil = s.snoozeUntil?.toEpochMilli(),
            ownSnoozeCount = s.ownSnoozeCount, remoteSnoozeCount = s.remoteSnoozeCount, revision = s.revision,
            actionAt = s.actionAt?.toEpochMilli(), lastActionId = s.lastActionId,
        )

        internal fun effectRow(alarmId: String, e: EffectDto, revoked: Boolean) = AccountEffectEntity(
            effectId = e.effectId, occurrenceId = e.occurrenceId, alarmId = alarmId, originActionId = e.originActionId, type = e.type.name,
            targetConsentEpoch = e.targetConsentEpoch, expiresAt = e.expiresAt.toEpochMilli(), snoozeUntil = e.snoozeUntil?.toEpochMilli(),
            snoozeCount = e.snoozeCount, remoteSnoozeCount = e.remoteSnoozeCount, ringingCycleId = e.ringingCycleId,
            actorUserId = e.actorUserId, revoked = revoked,
        )

        internal fun revokedOnly(effectId: String, occurrenceId: String) = AccountEffectEntity(
            effectId = effectId, occurrenceId = occurrenceId, alarmId = null, originActionId = null, type = null, targetConsentEpoch = null,
            expiresAt = null, snoozeUntil = null, snoozeCount = null, remoteSnoozeCount = null, ringingCycleId = null, actorUserId = null,
            revoked = true,
        )

        internal fun groupRow(g: GroupDto) = AccountGroupEntity(
            groupId = g.groupId, name = g.name, revision = g.revision, role = g.role, archived = g.archived,
            membershipEpoch = g.membershipEpoch, shareResponse = g.shareResponse, shareRevision = g.shareRevision, color = g.color,
        )
    }
}
