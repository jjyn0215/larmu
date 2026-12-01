package app.larmu.net

import app.larmu.ui.platform.maskEmail
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import app.larmu.net.SessionStore.Session
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.datetime.Instant
import java.util.UUID

/**
 * [SessionStore] on Android (I1): the session and this installation's ID in the app's credential-encrypted private preferences —
 * the token never reaches a log, a toString or a backup (`allowBackup=false`). One instance per process; writes are synchronous
 * so a crash right after sign-in keeps it.
 */
class AndroidSessionStore private constructor(context: Context) : SessionStore {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val state = MutableStateFlow(load())
    override val session: StateFlow<Session?> = state.asStateFlow()

    override val installationId: String = prefs.getString(INSTALLATION, null) ?: ("android-" + UUID.randomUUID()).also {
        prefs.edit().putString(INSTALLATION, it).commit()
    }

    override val deletedAccount: String? get() = prefs.getString(DELETED, null)

    @Synchronized override fun save(s: Session) {
        val edit = prefs.edit().putString(TOKEN, s.token).putString(USER, s.userId).putString(DEVICE, s.deviceId).putLong(EPOCH, s.epoch)
            .putLong(EXPIRES, s.expiresAt.toEpochMilliseconds()).putString(NAME, s.displayName).putString(SUBJECT, s.subject).putString(MASKED_EMAIL, s.maskedEmail)
        if (deletedAccount == s.userId) edit.remove(DELETED)
        edit.commit()
        state.value = s
    }

    @Synchronized override fun rename(displayName: String) {
        val s = state.value ?: return
        save(Session(s.token, s.userId, s.deviceId, s.epoch, s.expiresAt, displayName, s.subject, s.maskedEmail))
    }

    @Synchronized override fun setEmail(email: String?) {
        val s = state.value ?: return
        val masked = email?.let(::maskEmail)
        if (masked != s.maskedEmail) save(Session(s.token, s.userId, s.deviceId, s.epoch, s.expiresAt, s.displayName, s.subject, masked))
    }

    @Synchronized override fun clear(deleted: Boolean) {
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
        @Volatile private var instance: AndroidSessionStore? = null

        fun get(context: Context): AndroidSessionStore = instance ?: synchronized(this) { instance ?: AndroidSessionStore(context).also { instance = it } }

        /** Tests only: a new Application per Robolectric test. */
        @androidx.annotation.VisibleForTesting
        fun resetForTest() = synchronized(this) { instance = null }
    }
}
