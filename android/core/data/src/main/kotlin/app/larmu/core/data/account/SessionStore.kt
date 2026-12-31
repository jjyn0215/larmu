package app.larmu.core.data.account

import kotlinx.coroutines.flow.StateFlow

/**
 * This installation's account session (ADR 0043 decision 2): in credential-encrypted app storage only, never in a backup or a
 * device-to-device transfer (the app's backup rules), never in device-protected storage and never logged. A session is bound
 * to the [installationId] it was saved under: one that arrives on another installation (restored or copied) is not read.
 * Writes are synchronous: a returned [save] is on disk.
 */
interface SessionStore {
    /**
     * This installation's ID (`android-<uuid>`), made once and kept where no backup or transfer reaches (`noBackupFilesDir`);
     * the server keys the device row by it with the account.
     */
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
 *
 * [generation] is new with every sign-in and kept by a renewal: a request made in one generation is never sent again with
 * another's token (ADR 0043 decision 8). [providerRefresh] the provider's refresh token a renewal uses (Google's Firebase
 * refresh token; null for dev). Neither token is in [toString].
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
    val generation: String,
    val providerRefresh: String? = null,
) {
    override fun toString() =
        "Session(userId=$userId, deviceId=$deviceId, epoch=$epoch, provider=$provider, receiving=$receiving, generation=$generation)"
}
