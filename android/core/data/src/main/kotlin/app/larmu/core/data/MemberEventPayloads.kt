package app.larmu.core.data

import app.larmu.core.logic.ActionType
import app.larmu.core.logic.ring.GroupEffect
import app.larmu.core.logic.ring.OwnKind
import app.larmu.core.logic.ring.OwnState
import app.larmu.core.logic.ring.ReceiverConsent
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant

/**
 * The content of the account deliveries an occurrence's events keep (R3-2b, ADR 0045): [MemberEvent.ServerState],
 * [MemberEvent.Effect] and [MemberEvent.EffectRevoked], and an owner change ([MemberEvent.OwnerChanged]), as JSON — in the ledger's `payload` column and in the Direct Boot copy.
 * Moments are ISO-8601 text at full precision (a replay judges the same moments). A payload this app cannot read fails the read, as an unknown event type does.
 */
object MemberEventPayloads {
    const val SERVER_STATE = "SERVER_STATE"
    const val EFFECT = "EFFECT"
    const val EFFECT_REVOKED = "EFFECT_REVOKED"
    const val OWNER_CHANGED = "OWNER_CHANGED"

    private val json = Json { ignoreUnknownKeys = false; encodeDefaults = false }

    /** The payload of [event]; null for the events that carry none (this device's own marks and actions). */
    fun encode(event: MemberEvent): String? = when (event) {
        is MemberEvent.ServerState -> json.encodeToString(StatePayload.serializer(), StatePayload.of(event))
        is MemberEvent.Effect -> json.encodeToString(EffectPayload.serializer(), EffectPayload.of(event))
        is MemberEvent.EffectRevoked -> json.encodeToString(RevokedPayload.serializer(), RevokedPayload(event.eventId, event.effectId))
        is MemberEvent.OwnerChanged -> json.encodeToString(OwnerPayload.serializer(), OwnerPayload(event.person, event.membershipEpoch))
        else -> null
    }

    /** The event of [type] with [payload] at [at]; null when [type] is not one of these. */
    fun decode(type: String, payload: String?, at: Instant): MemberEvent? = when (type) {
        SERVER_STATE -> json.decodeFromString(StatePayload.serializer(), checkNotNull(payload)).event(at)
        EFFECT -> json.decodeFromString(EffectPayload.serializer(), checkNotNull(payload)).event(at)
        EFFECT_REVOKED -> json.decodeFromString(RevokedPayload.serializer(), checkNotNull(payload)).let { MemberEvent.EffectRevoked(it.eventId, it.effectId, at) }
        OWNER_CHANGED -> json.decodeFromString(OwnerPayload.serializer(), checkNotNull(payload)).let { MemberEvent.OwnerChanged(it.person, it.membershipEpoch, at) }
        else -> null
    }

    /** The stored type of [event]. */
    fun typeOf(event: MemberEvent): String? = when (event) {
        is MemberEvent.ServerState -> SERVER_STATE
        is MemberEvent.Effect -> EFFECT
        is MemberEvent.EffectRevoked -> EFFECT_REVOKED
        is MemberEvent.OwnerChanged -> OWNER_CHANGED
        else -> null
    }

    @Serializable
    private data class StatePayload(
        val eventId: String,
        val membershipEpoch: Long? = null,
        val kind: OwnKind,
        val snoozeUntil: String? = null,
        val ownSnoozeCount: Int,
        val remoteSnoozeCount: Int,
        val revision: Long,
        val actionAt: String? = null,
        val lastActionId: String? = null,
    ) {
        fun event(at: Instant) = MemberEvent.ServerState(
            eventId, membershipEpoch,
            OwnState(kind, snoozeUntil?.let(Instant::parse), ownSnoozeCount, remoteSnoozeCount, revision, actionAt?.let(Instant::parse), lastActionId),
            at,
        )

        companion object {
            fun of(e: MemberEvent.ServerState) = with(e.state) {
                StatePayload(e.eventId, e.membershipEpoch, kind, snoozeUntil?.toString(), ownSnoozeCount, remoteSnoozeCount, revision, actionAt?.toString(), lastActionId)
            }
        }
    }

    @Serializable
    private data class EffectPayload(
        val eventId: String,
        val effectId: String,
        val type: ActionType,
        val occurrenceId: String,
        val targetUserId: String,
        val membershipEpoch: Long? = null,
        val targetConsentEpoch: Long,
        val expiresAt: String,
        val originActionId: String? = null,
        val snoozeUntil: String? = null,
        val snoozeCount: Int? = null,
        val remoteSnoozeCount: Int? = null,
        val ringingCycleId: String? = null,
        val allow: Boolean,
        val consentEpoch: Long,
        val pendingRevoke: Boolean,
        val consentMembershipEpoch: Long? = null,
    ) {
        fun event(at: Instant) = MemberEvent.Effect(
            eventId,
            GroupEffect(
                effectId, type, occurrenceId, targetUserId, membershipEpoch, targetConsentEpoch, Instant.parse(expiresAt), originActionId,
                snoozeUntil?.let(Instant::parse), snoozeCount, remoteSnoozeCount, ringingCycleId,
            ),
            ReceiverConsent(allow, consentEpoch, pendingRevoke, consentMembershipEpoch),
            at,
        )

        companion object {
            fun of(e: MemberEvent.Effect) = with(e.effect) {
                EffectPayload(
                    e.eventId, effectId, type, occurrenceId, targetUserId, membershipEpoch, targetConsentEpoch, expiresAt.toString(), originActionId,
                    snoozeUntil?.toString(), snoozeCount, remoteSnoozeCount, ringingCycleId,
                    e.consent.allow, e.consent.epoch, e.consent.pendingRevoke, e.consent.membershipEpoch,
                )
            }
        }
    }

    @Serializable
    private data class RevokedPayload(val eventId: String, val effectId: String)

    @Serializable
    private data class OwnerPayload(val person: String? = null, val membershipEpoch: Long? = null)
}
