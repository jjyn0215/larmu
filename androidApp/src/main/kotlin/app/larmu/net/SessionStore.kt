package app.larmu.net

import app.larmu.ui.platform.maskEmail
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.datetime.Instant
import java.util.UUID

/**
 * The native session (I1, `POST /devices` → [app.larmu.shared.protocol.SessionGrant]) and this installation's ID, in the app's
 * credential-encrypted private preferences: the token is a secret — it never reaches a log, a toString or a backup
 * (`allowBackup=false`). One instance per process; writes are synchronous so a crash right after sign-in keeps it.
 */
class SessionStore private constructor(context: Context) {
    /**
     * [displayName]: the account's one name (D3), as the server last said it. [subject]: the sign-in identity it was made with
     * (Firebase `localId`), null for a session stored before it was kept — a silent renewal must be for the same one (P9).
     * [maskedEmail]: the account's address as the card shows it; the address itself is never kept ([setEmail]).
     */
    class Session(val token: String, val userId: String, val deviceId: String, val epoch: Long, val expiresAt: Instant, val displayName: String,
                  val subject: String? = null, val maskedEmail: String? = null) {
        override fun toString() = "Session(userId=$userId, deviceId=$deviceId, epoch=$epoch, token=<redacted>)"
    }

    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val state = MutableStateFlow(load())
    val session: StateFlow<Session?> = state.asStateFlow()

    /** Stable for this installation (the server's device row key); made once, kept across sign-outs. */
    val installationId: String = prefs.getString(INSTALLATION, null) ?: ("android-" + UUID.randomUUID()).also {
        prefs.edit().putString(INSTALLATION, it).commit()
    }

    /**
     * The account whose session here last ended because it was deleted (S1-d5), until it signs in here again: the start's align
     * ends its namespace without keeping anything queued if the engine still has it (I3-3 review L2).
     */
    val deletedAccount: String? get() = prefs.getString(DELETED, null)

    @Synchronized fun save(s: Session) {
        val edit = prefs.edit().putString(TOKEN, s.token).putString(USER, s.userId).putString(DEVICE, s.deviceId).putLong(EPOCH, s.epoch)
            .putLong(EXPIRES, s.expiresAt.toEpochMilliseconds()).putString(NAME, s.displayName).putString(SUBJECT, s.subject).putString(MASKED_EMAIL, s.maskedEmail)
        if (deletedAccount == s.userId) edit.remove(DELETED)
        edit.commit()
        state.value = s
    }

    @Synchronized fun rename(displayName: String) {
        val s = state.value ?: return
        save(Session(s.token, s.userId, s.deviceId, s.epoch, s.expiresAt, displayName, s.subject, s.maskedEmail))
    }

    /** The account's address as the server has it: only its masked form is kept. */
    @Synchronized fun setEmail(email: String?) {
        val s = state.value ?: return
        val masked = email?.let(::maskEmail)
        if (masked != s.maskedEmail) save(Session(s.token, s.userId, s.deviceId, s.epoch, s.expiresAt, s.displayName, s.subject, masked))
    }

    /** The session goes; [deleted]: because its account was deleted ([deletedAccount]). */
    @Synchronized fun clear(deleted: Boolean = false) {
        val edit = prefs.edit().remove(TOKEN).remove(USER).remove(DEVICE).remove(EPOCH).remove(EXPIRES).remove(NAME).remove(SUBJECT).remove(MASKED_EMAIL)
        state.value?.takeIf { deleted }?.let { edit.putString(DELETED, it.userId) }
        edit.commit()
        state.value = null
    }

    private fun load(): Session? {
        val token = prefs.getString(TOKEN, null) ?: return null
        return Session(token, prefs.getString(USER, null) ?: return null, prefs.getString(DEVICE, null) ?: return null, prefs.getLong(EPOCH, 0),
            Instant.fromEpochMilliseconds(prefs.getLong(EXPIRES, 0)), prefs.getString(NAME, null).orEmpty(), prefs.getString(SUBJECT, null), prefs.getString(MASKED_EMAIL, null))
    }

    companion object {
        private const val FILE = "larmu.session"
        private const val INSTALLATION = "installationId"
        private const val TOKEN = "token"
        private const val USER = "userId"
        private const val DEVICE = "deviceId"
        private const val EPOCH = "epoch"
        private const val EXPIRES = "expiresAt"
        private const val NAME = "displayName"
        private const val MASKED_EMAIL = "maskedEmail"
        private const val SUBJECT = "subject"
        private const val DELETED = "deletedAccount"
        @Volatile private var instance: SessionStore? = null

        fun get(context: Context): SessionStore = instance ?: synchronized(this) { instance ?: SessionStore(context).also { instance = it } }

        /** Tests only: a new Application per Robolectric test. */
        @androidx.annotation.VisibleForTesting
        fun resetForTest() = synchronized(this) { instance = null }
    }
}
