package app.larmu.core.data.sync

import androidx.room.withTransaction
import app.larmu.core.data.LedgerEntry
import app.larmu.core.data.LedgerStore
import app.larmu.core.data.MemberEvent
import app.larmu.core.data.Owner
import app.larmu.core.data.db.AccountDao
import app.larmu.core.data.db.AccountEffectEntity
import app.larmu.core.data.db.AccountInboxEntity
import app.larmu.core.data.db.AccountOwnStateEntity
import app.larmu.core.data.db.AccountParticipationEntity
import app.larmu.core.data.db.LarmuDatabase
import app.larmu.core.data.db.PendingAckEntity
import app.larmu.core.logic.ActionType
import app.larmu.core.logic.AlarmScope
import app.larmu.core.logic.ApplyResult
import app.larmu.core.logic.Outcome
import app.larmu.core.logic.plan.AlarmPlan
import app.larmu.core.logic.plan.Occurrence
import app.larmu.core.logic.protocol.AckStatus
import app.larmu.core.logic.protocol.EffectDto
import app.larmu.core.logic.protocol.OwnStateDto
import app.larmu.core.logic.ring.GroupEffect
import app.larmu.core.logic.ring.OccurrenceStatus
import app.larmu.core.logic.ring.OwnKind
import app.larmu.core.logic.ring.OwnState
import app.larmu.core.logic.ring.ReceiverConsent
import dagger.Lazy
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Hands what the account ledger took for the alarm core (its inbox) to the alarm core's occurrence ledger (R3-2b, ADR 0045).
 * The alarm core calls it under its own lock, with no trigger in hand, then runs a pass and [release]s the ACKs.
 *
 * [drain] takes every delivery waiting, in the order the account ledger took them, in one transaction with the occurrence
 * ledger (the same database): each is an event of its occurrence's member reducer at the moment it is taken — a confirmed own
 * state ([MemberEvent.ServerState]), a group effect judged with this device's consent then ([MemberEvent.Effect]), a
 * revocation ([MemberEvent.EffectRevoked]) — written when the reducer applied it (an effect it refused too: its counts still
 * count, SPEC.md 4.2). So the occurrence's state follows the deliveries and this device's own events in the order they came,
 * and a replay judges each the same. The event's ACK, when a delivery is its verdict, is the reducer's: APPLIED (or taken
 * already) with the event's revision, else STALE with why — held, like the ledger's, until [release].
 *
 * An occurrence the alarm core does not hold yet is found by its ID in its alarm's plan (a delivery names no moment) within
 * [FIND_BEFORE] before now and [FIND_AFTER] after it, and written with the person and their membership epoch; one not found
 * there (closed, or its alarm deleted or not known) is not taken (`UNKNOWN_OCCURRENCE`).
 *
 * Whose occurrence it is decides (R3-2b review): the ledger keys an occurrence by its ID alone, and an account alarm may share
 * a local alarm's ID (an import keeps it, R3-4). While a local alarm has the ID the occurrence is the local alarm's — the alarm
 * core rings that one — and nothing of the account's is taken into it ([OTHER_OWNER]). An entry of another person (another
 * account's, before this sign-in) or of this person at an older membership epoch (they left the group and came back) becomes
 * the delivery's first ([MemberEvent.OwnerChanged]): another person's state is not this one's, and this person's goes on at
 * the epoch the delivery is of, as the server's does.
 */
@Singleton
class AccountHandoff @Inject constructor(
    private val database: Lazy<LarmuDatabase>,
    private val ledger: LedgerStore,
    private val alarms: AccountAlarms,
) {
    private val db get() = database.get()
    private val dao: AccountDao get() = db.account()

    /**
     * Takes every delivery waiting into the occurrence ledger (see the class); how many. The first after the update from
     * version 2 hands the alarm core what the account ledger holds first ([handOver]).
     */
    suspend fun drain(now: Instant): Int {
        handOver()
        return take(now)
    }

    private suspend fun take(now: Instant): Int = db.withTransaction {
        val rows = dao.inbox()
        if (rows.isEmpty()) return@withTransaction 0
        val sync = dao.sync()
        if (sync == null) {
            dao.dropInbox(rows.last().seq)
            return@withTransaction 0
        }
        val key = LedgerKey(sync.userId, sync.deviceId)
        val found = mutableMapOf<String, Found?>()
        val parts = mutableMapOf<String, AccountParticipationEntity?>()
        val local = mutableMapOf<String, Boolean>()
        val acks = mutableListOf<PendingAckEntity>()
        for (row in rows) {
            val outcome = if (local.getOrPut(row.alarmId) { db.alarms().get(row.alarmId) != null }) {
                Outcome.rejected(OTHER_OWNER)
            } else {
                val entry = ledger.entry(row.occurrenceId) ?: found.getOrPut(row.alarmId) { find(row.alarmId, key, now) }?.let { f ->
                    val o = f.occurrences[row.occurrenceId] ?: return@let null
                    ledger.ensure(o.id, o.alarmId, o.scheduleVersion, o.plannedAt, now, f.owner)
                    ledger.entry(o.id)
                }
                if (entry == null) {
                    Outcome.rejected(UNKNOWN_OCCURRENCE)
                } else {
                    val event = eventOf(row, key, parts.getOrPut(row.alarmId) { dao.participation(row.alarmId) }, now)
                    take(owned(entry, Owner(key.userId, row.membershipEpoch), now), event)
                }
            }
            if (row.ack) acks += verdict(row, outcome)
        }
        if (acks.isNotEmpty()) dao.putAcks(acks)
        dao.dropInbox(rows.last().seq)
        rows.size
    }

    /**
     * After the update from version 2 ([LarmuDatabase.HAND_OVER_ACCOUNT], R3-2b review, ADR 0045 decision 3): what version 2
     * synced is in the account ledger only. Every own state and effect it holds goes into the inbox as a snapshot's would
     * (`AccountLedger.replace`: the same deliveries, so the snapshot that follows adds nothing twice), an effect revoked since
     * after its revocation (it is revoked now: refused when it comes, its counts counted), then the mark goes. In a
     * transaction of its own, before the deliveries are taken: should taking them fail, they wait in the inbox ([dismisses]).
     */
    private suspend fun handOver() {
        val states = db.ledger()
        if (states.state(LarmuDatabase.HAND_OVER_ACCOUNT) == null) return
        db.withTransaction {
            val sync = dao.sync()
            if (sync != null) {
                val alarms = dao.alarms().associateBy { it.alarmId }
                val groups = dao.groups().associate { it.groupId to it.membershipEpoch }
                val parts = dao.participations().associateBy { it.alarmId }
                fun epochOf(alarmId: String): Long? {
                    val alarm = alarms[alarmId] ?: return parts[alarmId]?.membershipEpoch
                    if (alarm.scope != AlarmScope.GROUP.name) return null
                    return alarm.groupId?.let(groups::get) ?: parts[alarmId]?.membershipEpoch
                }
                val rows = mutableListOf<AccountInboxEntity>()
                val effects = dao.effects().filter { it.alarmId != null }.groupBy { it.alarmId!! }
                val owned = dao.ownStates().groupBy { it.alarmId }
                for (alarmId in (owned.keys + effects.keys).sorted()) {
                    val epoch = epochOf(alarmId)
                    for (row in owned[alarmId].orEmpty()) {
                        val s = stateOf(row) ?: continue
                        if (AccountLedger.blank(s)) continue
                        rows += AccountLedger.Delivery.state(alarmId, s).row("${AccountLedger.SNAPSHOT_EVENT}:state:${s.occurrenceId}:${s.revision}", epoch, HANDED_OVER_SEQ)
                    }
                    for (row in effects[alarmId].orEmpty()) {
                        val e = effectOf(row) ?: continue
                        if (row.revoked) {
                            rows += AccountLedger.Delivery.revoked(alarmId, e.occurrenceId, e.effectId)
                                .row("${AccountLedger.SNAPSHOT_EVENT}:revoked:${e.effectId}", epoch, HANDED_OVER_SEQ)
                        }
                        rows += AccountLedger.Delivery.effect(alarmId, e).row("${AccountLedger.SNAPSHOT_EVENT}:effect:${e.effectId}", epoch, HANDED_OVER_SEQ)
                    }
                }
                if (rows.isNotEmpty()) dao.putInbox(rows)
            }
            states.dropState(LarmuDatabase.HAND_OVER_ACCOUNT)
        }
    }

    /**
     * Whether the deliveries waiting for [entry]'s occurrence dismiss it, applied to it in order as [drain] would take them
     * but without writing anything (R3-2b review, ADR 0045 decision 4): for a trigger whose call could not take them. A
     * dismissal is the one end a delivery brings, and it is final once taken (a confirmed DISMISSED is never replaced; an
     * applied dismissal stays when revoked). False when none wait or they do not dismiss it; throws when they cannot be read.
     */
    suspend fun dismisses(entry: LedgerEntry, now: Instant): Boolean = db.withTransaction {
        val rows = dao.inbox(entry.occurrenceId)
        if (rows.isEmpty()) return@withTransaction false
        val sync = dao.sync() ?: return@withTransaction false
        // A local alarm's occurrence takes nothing of the account's (OTHER_OWNER).
        if (db.alarms().get(entry.alarmId) != null) return@withTransaction false
        val key = LedgerKey(sync.userId, sync.deviceId)
        val part = dao.participation(entry.alarmId)
        var read = entry
        for (row in rows) {
            val owner = Owner(key.userId, row.membershipEpoch)
            if (owner.supersedes(read.owner)) {
                read = read.copy(events = read.events + MemberEvent.OwnerChanged(owner.person, owner.membershipEpoch, now), cancelled = false, cancelReason = null, finalized = false)
            }
            val event = eventOf(row, key, part, now)
            if (judge(read, event).second) read = read.copy(events = read.events + event)
        }
        read.memberOrNew().status(now) == OccurrenceStatus.DISMISSED
    }

    /** The alarm core ran a pass with what the ledger holds: the held ACKs may go. How many. */
    suspend fun release(): Int = dao.releaseAcks()

    /** Whether deliveries wait (a drain is due). */
    suspend fun pending(): Boolean = dao.inbox().isNotEmpty()

    private class Found(val occurrences: Map<String, Occurrence>, val owner: Owner)

    private suspend fun find(alarmId: String, key: LedgerKey, now: Instant): Found? {
        val (plan, owner) = alarms.planned(alarmId, key) ?: return null
        return Found(window(plan, now).associateBy { it.id }, owner)
    }

    /**
     * [entry] as [owner]'s: an owner change first when [owner] supersedes the entry's ([Owner.supersedes]), the end marks the
     * other owner's state made going with it ([LedgerStore.changeOwner]).
     */
    private suspend fun owned(entry: LedgerEntry, owner: Owner, now: Instant): LedgerEntry {
        if (!owner.supersedes(entry.owner)) return entry
        ledger.changeOwner(entry.occurrenceId, owner, now)
        return checkNotNull(ledger.entry(entry.occurrenceId))
    }

    /** Applies [event] to [entry]'s member state and writes it when kept ([judge]). */
    private suspend fun take(entry: LedgerEntry, event: MemberEvent): Outcome {
        val (outcome, kept) = judge(entry, event)
        if (kept) ledger.append(entry.occurrenceId, event)
        return outcome
    }

    /**
     * [event] applied to [entry]'s member state, and whether it is kept: applied, or an effect refused the first time it comes
     * (its counts count; the same effect again — a snapshot gives a revoked one each time — adds nothing).
     */
    private fun judge(entry: LedgerEntry, event: MemberEvent): Pair<Outcome, Boolean> {
        val outcome = event.applyTo(entry.memberOrNew())
        val kept = when (outcome.result) {
            ApplyResult.APPLIED -> true
            ApplyResult.REJECTED -> event is MemberEvent.Effect &&
                entry.events.none { it is MemberEvent.Effect && it.effect.effectId == event.effect.effectId }
            else -> false
        }
        return outcome to kept
    }

    private fun eventOf(row: AccountInboxEntity, key: LedgerKey, part: AccountParticipationEntity?, now: Instant): MemberEvent = when (row.kind) {
        AccountLedger.Delivery.STATE -> {
            val s = AccountLedger.PAYLOADS.decodeFromString(OwnStateDto.serializer(), row.payload)
            MemberEvent.ServerState(
                row.eventId, row.membershipEpoch,
                OwnState(s.kind, s.snoozeUntil, s.ownSnoozeCount, s.remoteSnoozeCount, s.revision, s.actionAt, s.lastActionId),
                now,
            )
        }
        AccountLedger.Delivery.EFFECT -> {
            val e = AccountLedger.PAYLOADS.decodeFromString(EffectDto.serializer(), row.payload)
            val effect = GroupEffect(
                e.effectId, e.type, e.occurrenceId, key.userId, row.membershipEpoch, e.targetConsentEpoch, e.expiresAt, e.originActionId,
                e.snoozeUntil, e.snoozeCount, e.remoteSnoozeCount, e.ringingCycleId,
            )
            MemberEvent.Effect(row.eventId, effect, consentOf(part, e.type), now)
        }
        AccountLedger.Delivery.REVOKED -> MemberEvent.EffectRevoked(revocationId(row.eventId, row.payload), row.payload, now)
        else -> error("unknown delivery ${row.kind}")
    }

    private fun verdict(row: AccountInboxEntity, outcome: Outcome): PendingAckEntity = when (outcome.result) {
        ApplyResult.APPLIED, ApplyResult.DUPLICATE -> PendingAckEntity(row.eventId, AckStatus.APPLIED.name, row.appliedRevision, null, row.eventSeq, held = true)
        else -> PendingAckEntity(row.eventId, AckStatus.STALE.name, null, outcome.reason ?: outcome.result.name, row.eventSeq, held = true)
    }

    companion object {
        /** Why a delivery was not taken: its occurrence is not in its alarm's plan near now (closed, deleted, not known). */
        const val UNKNOWN_OCCURRENCE = "UNKNOWN_OCCURRENCE"

        /** Why a delivery was not taken: a local alarm has its alarm's ID, so the occurrence is that alarm's (R3-2b review). */
        const val OTHER_OWNER = "OTHER_OWNER"

        /**
         * The member reducer's event ID of a revocation: the event's and the effect's (one event may revoke several, and the
         * reducer takes an event ID once). Only the reducer's: the event's ACK names the server's event ID (R3-2b review).
         */
        internal fun revocationId(eventId: String, effectId: String) = "$eventId:$effectId"

        /** How far back an occurrence a delivery names is looked for: one older is closed (60 minutes) with room to spare. */
        val FIND_BEFORE: Duration = Duration.ofHours(2)

        /** How far ahead: the server's ring plan reaches 48 hours. */
        val FIND_AFTER: Duration = Duration.ofHours(49)

        /** The event sequence of what [handOver] writes: none (no event, no ACK; the cursor is gone with the update too). */
        private const val HANDED_OVER_SEQ = 0L

        /** An own state as the account ledger holds it, as the wire gave it; null when it cannot be read back. */
        internal fun stateOf(row: AccountOwnStateEntity): OwnStateDto? {
            val kind = OwnKind.entries.firstOrNull { it.name == row.kind } ?: return null
            return OwnStateDto(
                row.occurrenceId, kind, row.snoozeUntil?.let(Instant::ofEpochMilli), row.ownSnoozeCount, row.remoteSnoozeCount, row.revision,
                row.actionAt?.let(Instant::ofEpochMilli), row.lastActionId,
            )
        }

        /** An effect as the account ledger holds it, as the wire gave it; null when known only from its revocation. */
        internal fun effectOf(row: AccountEffectEntity): EffectDto? {
            val type = ActionType.entries.firstOrNull { it.name == row.type } ?: return null
            return EffectDto(
                row.effectId, row.originActionId ?: return null, row.occurrenceId, type, row.targetConsentEpoch ?: return null,
                Instant.ofEpochMilli(row.expiresAt ?: return null), row.snoozeUntil?.let(Instant::ofEpochMilli), row.snoozeCount,
                row.remoteSnoozeCount, row.ringingCycleId, row.actorUserId,
            )
        }

        internal fun window(plan: AlarmPlan, now: Instant): List<Occurrence> = plan.between(now.minus(FIND_BEFORE), now.plus(FIND_AFTER))

        /**
         * This device's consent to [type] from the participation as it is now (no participation: none). A revocation waiting
         * to be sent is the outbox's (R3-4): none yet.
         */
        internal fun consentOf(part: AccountParticipationEntity?, type: ActionType): ReceiverConsent = when {
            part == null -> ReceiverConsent(allow = false, epoch = 0, pendingRevoke = false, membershipEpoch = null)
            type == ActionType.DISMISS -> ReceiverConsent(part.allowRemoteDismiss, part.dismissConsentEpoch, pendingRevoke = false, part.membershipEpoch)
            else -> ReceiverConsent(part.allowRemoteSnooze, part.snoozeConsentEpoch, pendingRevoke = false, part.membershipEpoch)
        }
    }
}
