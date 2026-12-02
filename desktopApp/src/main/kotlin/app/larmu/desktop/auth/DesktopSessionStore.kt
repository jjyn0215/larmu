package app.larmu.desktop.auth

import app.larmu.desktop.PrefsFile
import app.larmu.net.SessionStore
import app.larmu.net.SessionStore.Session
import app.larmu.ui.platform.maskEmail
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.datetime.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID

/**
 * [SessionStore] on the desktop (plan §5): the session (its token with it) and the Firebase refresh token in the [secrets] store;
 * this installation's ID and the deleted-account mark, which are not secret, in the app's settings file. Clearing the session
 * removes the refresh token too, so a signed-out PC keeps no way back into the account. The stored session is read by [load], off
 * the start path (review 2-8: a locked keyring asks for its password and may wait a minute); until then [loaded] is false.
 */
class DesktopSessionStore(private val secrets: SecretStore, private val prefs: PrefsFile) : SessionStore {
    @Serializable
    private class Stored(val token: String, val userId: String, val deviceId: String, val epoch: Long, val expiresAtMs: Long,
                         val displayName: String, val subject: String? = null, val maskedEmail: String? = null)

    private val state = MutableStateFlow<Session?>(null)
    override val session: StateFlow<Session?> = state.asStateFlow()

    /** Whether the stored session was read (or one was saved or cleared here since). */
    @Volatile var loaded: Boolean = false
        private set

    /** Reads the stored session once; one saved or cleared meanwhile stays as it is. */
    fun load(): Session? {
        if (loaded) return state.value
        val stored = read()
        synchronized(this) {
            if (!loaded) {
                loaded = true
                if (state.value == null) state.value = stored
            }
        }
        return state.value
    }

    override val installationId: String = prefs.get(INSTALLATION) ?: ("desktop-" + UUID.randomUUID()).also { id -> prefs.edit { it[INSTALLATION] = id } }

    override val deletedAccount: String? get() = prefs.get(DELETED)

    /** The Firebase refresh token for a renewal without the browser (null after sign-out or before the first sign-in). */
    fun refreshToken(): String? = secrets.get(REFRESH)

    fun keepRefreshToken(token: String) { secrets.put(REFRESH, token) }

    @Synchronized override fun save(s: Session) {
        val json = Json.encodeToString(Stored.serializer(), Stored(s.token, s.userId, s.deviceId, s.epoch, s.expiresAt.toEpochMilliseconds(), s.displayName, s.subject, s.maskedEmail))
        check(secrets.put(SESSION, json)) { "the session could not be stored" }
        if (deletedAccount == s.userId) prefs.edit { it[DELETED] = null }
        loaded = true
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
        val ended = state.value
        secrets.delete(SESSION)
        secrets.delete(REFRESH)
        if (deleted && ended != null) prefs.edit { it[DELETED] = ended.userId }
        loaded = true
        state.value = null
    }

    private fun read(): Session? = runCatching {
        val s = Json.decodeFromString(Stored.serializer(), secrets.get(SESSION) ?: return null)
        Session(s.token, s.userId, s.deviceId, s.epoch, Instant.fromEpochMilliseconds(s.expiresAtMs), s.displayName, s.subject, s.maskedEmail)
    }.getOrNull()

    private companion object {
        const val SESSION = "session"
        const val REFRESH = "firebaseRefresh"
        const val INSTALLATION = "installationId"
        const val DELETED = "deletedAccount"
    }
}
