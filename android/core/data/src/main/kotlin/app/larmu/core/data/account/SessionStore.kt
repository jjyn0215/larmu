package app.larmu.core.data.account

import kotlinx.coroutines.flow.StateFlow

/**
 * This installation's account session (ADR 0043 decision 2): in credential-encrypted app storage only, never backed up
 * (allowBackup=false), never in device-protected storage and never logged. Writes are synchronous: a returned [save] is on disk.
 */
interface SessionStore {
    /** This installation's ID (`android-<uuid>`), made once; the server keys the device row by it with the account. */
    val installationId: String

    val session: StateFlow<Session?>

    /** Why the last session ended without this device asking (a `SessionRevokeReason`, or [ENDED_UNKNOWN]); null when seen. */
    val ended: StateFlow<String?>

    fun save(session: Session)

    /** The session goes; [endedReason] non-null when it ended elsewhere and the person is to be told why. */
    fun clear(endedReason: String? = null)

    fun acknowledgeEnded()

    companion object {
        const val ENDED_UNKNOWN = "UNKNOWN"
    }
}

/**
 * A signed-in session. [epoch] the server's decimal string, [expiresAt] its UTC instant, [provider] which ID token source signed
 * in ("google" or "dev") and [subject] its identity (the Firebase uid, or the dev subject), so a renewal asks the same account
 * only. [maskedEmail] the address as the account screen shows it, never the full one. [receiving]: this device rings the
 * account's alarms (it may be signed in without, at the plan's device limit).
 */
data class Session(
    val token: String,
    val userId: String,
    val deviceId: String,
    val epoch: String,
    val expiresAt: String,
    val provider: String,
    val subject: String,
    val displayName: String,
    val maskedEmail: String?,
    val receiving: Boolean,
) {
    override fun toString() = "Session(userId=$userId, deviceId=$deviceId, epoch=$epoch, provider=$provider, receiving=$receiving)"
}
