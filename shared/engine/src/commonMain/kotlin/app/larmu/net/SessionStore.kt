package app.larmu.net

import kotlinx.coroutines.flow.StateFlow
import kotlinx.datetime.Instant

/**
 * The native session (I1, `POST /devices` → [app.larmu.shared.protocol.SessionGrant]) and this installation's ID, kept where the
 * platform keeps secrets (Android: the app's credential-encrypted private preferences; desktop: the Secret Service or a 600
 * file, M10 L8). The token never reaches a log, a toString or a backup. Writes are synchronous so a crash right after sign-in
 * keeps it.
 */
interface SessionStore {
    /**
     * [displayName]: the account's one name (D3), as the server last said it. [subject]: the sign-in identity it was made with
     * (Firebase `localId`), null for a session stored before it was kept — a silent renewal must be for the same one (P9).
     * [maskedEmail]: the account's address as the card shows it; the address itself is never kept ([setEmail]).
     */
    class Session(val token: String, val userId: String, val deviceId: String, val epoch: Long, val expiresAt: Instant, val displayName: String,
                  val subject: String? = null, val maskedEmail: String? = null) {
        override fun toString() = "Session(userId=$userId, deviceId=$deviceId, epoch=$epoch, token=<redacted>)"
    }

    val session: StateFlow<Session?>

    /** Stable for this installation (the server's device row key); made once, kept across sign-outs. */
    val installationId: String

    /**
     * The account whose session here last ended because it was deleted (S1-d5), until it signs in here again: the start's align
     * ends its namespace without keeping anything queued if the engine still has it (I3-3 review L2).
     */
    val deletedAccount: String?

    fun save(s: Session)

    fun rename(displayName: String)

    /** The account's address as the server has it: only its masked form is kept. */
    fun setEmail(email: String?)

    /** The session goes; [deleted]: because its account was deleted ([deletedAccount]). */
    fun clear(deleted: Boolean = false)
}
