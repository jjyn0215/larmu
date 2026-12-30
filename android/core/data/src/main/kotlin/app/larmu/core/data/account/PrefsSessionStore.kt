package app.larmu.core.data.account

import android.content.Context
import android.content.SharedPreferences
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * [SessionStore] in credential-encrypted SharedPreferences, committed synchronously. Opened on first use: nothing that runs
 * before the first unlock (the alarm core's Direct Boot paths) reads it.
 */
class PrefsSessionStore(context: Context) : SessionStore {
    private val app = context.applicationContext
    private val prefs: SharedPreferences by lazy { app.getSharedPreferences(FILE, Context.MODE_PRIVATE) }
    private val lock = Any()

    override val installationId: String by lazy {
        synchronized(lock) {
            prefs.getString(INSTALLATION, null) ?: ("android-" + UUID.randomUUID()).also { id ->
                check(prefs.edit().putString(INSTALLATION, id).commit()) { "installation ID not stored" }
            }
        }
    }

    private val sessionFlow by lazy { MutableStateFlow(read()) }
    private val endedFlow by lazy { MutableStateFlow(prefs.getString(ENDED, null)) }

    override val session: StateFlow<Session?> get() = sessionFlow
    override val ended: StateFlow<String?> get() = endedFlow

    override fun save(session: Session) = synchronized(lock) {
        val ok = prefs.edit()
            .putString(TOKEN, session.token)
            .putString(USER, session.userId)
            .putString(DEVICE, session.deviceId)
            .putString(EPOCH, session.epoch)
            .putString(EXPIRES, session.expiresAt)
            .putString(PROVIDER, session.provider)
            .putString(SUBJECT, session.subject)
            .putString(NAME, session.displayName)
            .putString(EMAIL, session.maskedEmail)
            .putBoolean(RECEIVING, session.receiving)
            .remove(ENDED)
            .commit()
        check(ok) { "session not stored" }
        sessionFlow.value = session
        endedFlow.value = null
    }

    override fun clear(endedReason: String?) = synchronized(lock) {
        val edit = prefs.edit()
        SESSION_KEYS.forEach(edit::remove)
        if (endedReason != null) edit.putString(ENDED, endedReason) else edit.remove(ENDED)
        check(edit.commit()) { "session not cleared" }
        sessionFlow.value = null
        endedFlow.value = endedReason
    }

    override fun acknowledgeEnded() = synchronized(lock) {
        prefs.edit().remove(ENDED).commit()
        endedFlow.value = null
    }

    private fun read(): Session? {
        val token = prefs.getString(TOKEN, null) ?: return null
        return Session(
            token = token,
            userId = prefs.getString(USER, null) ?: return null,
            deviceId = prefs.getString(DEVICE, null) ?: return null,
            epoch = prefs.getString(EPOCH, null) ?: return null,
            expiresAt = prefs.getString(EXPIRES, null) ?: return null,
            provider = prefs.getString(PROVIDER, null) ?: return null,
            subject = prefs.getString(SUBJECT, null) ?: return null,
            displayName = prefs.getString(NAME, null).orEmpty(),
            maskedEmail = prefs.getString(EMAIL, null),
            receiving = prefs.getBoolean(RECEIVING, false),
        )
    }

    private companion object {
        const val FILE = "larmu-account"
        const val INSTALLATION = "installationId"
        const val TOKEN = "sessionToken"
        const val USER = "userId"
        const val DEVICE = "deviceId"
        const val EPOCH = "sessionEpoch"
        const val EXPIRES = "expiresAt"
        const val PROVIDER = "provider"
        const val SUBJECT = "subject"
        const val NAME = "displayName"
        const val EMAIL = "maskedEmail"
        const val RECEIVING = "receiving"
        const val ENDED = "endedReason"
        val SESSION_KEYS = listOf(TOKEN, USER, DEVICE, EPOCH, EXPIRES, PROVIDER, SUBJECT, NAME, EMAIL, RECEIVING)
    }
}
