package app.larmu.core.data.account

import android.content.Context
import android.content.SharedPreferences
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * [SessionStore] in credential-encrypted SharedPreferences, committed synchronously, with the installation ID in a file under
 * `noBackupFilesDir`, which no backup or device-to-device transfer carries (ADR 0043 decision 2). The app's backup rules leave
 * the preferences out too; should a copy arrive anyway, it holds the installation ID it was saved under and is wiped unread on
 * any other. Opened on first use: nothing that runs before the first unlock (the alarm core's Direct Boot paths) reads it.
 */
class PrefsSessionStore(context: Context) : SessionStore {
    private val app = context.applicationContext
    private val prefs: SharedPreferences by lazy { app.getSharedPreferences(FILE, Context.MODE_PRIVATE) }
    private val lock = Any()

    // Lock order: [lock] (writes) → [flows] → [installationId]; neither lazy takes [lock].
    override val installationId: String by lazy { readInstallation() ?: makeInstallation() }

    /** The session and the ended reason, read once (a foreign copy wiped first). */
    private val flows by lazy {
        val session = read()
        MutableStateFlow(session) to MutableStateFlow(prefs.getString(ENDED, null))
    }
    private val sessionFlow get() = flows.first
    private val endedFlow get() = flows.second

    override val session: StateFlow<Session?> get() = sessionFlow
    override val ended: StateFlow<String?> get() = endedFlow

    override fun save(session: Session) = synchronized(lock) {
        flows
        val ok = prefs.edit()
            .putString(BOUND, installationId)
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
            .putString(GENERATION, session.generation)
            .putString(REFRESH, session.providerRefresh)
            .remove(ENDED)
            .commit()
        check(ok) { "session not stored" }
        sessionFlow.value = session
        endedFlow.value = null
    }

    override fun clear(endedReason: String?) = synchronized(lock) {
        flows
        val edit = prefs.edit().putString(BOUND, installationId)
        SESSION_KEYS.forEach(edit::remove)
        if (endedReason != null) edit.putString(ENDED, endedReason) else edit.remove(ENDED)
        check(edit.commit()) { "session not cleared" }
        sessionFlow.value = null
        endedFlow.value = endedReason
    }

    override fun acknowledgeEnded() = synchronized(lock) {
        flows
        prefs.edit().remove(ENDED).commit()
        endedFlow.value = null
    }

    private fun read(): Session? {
        if (prefs.all.isNotEmpty() && prefs.getString(BOUND, null) != installationId) {
            // Saved under another installation (a restored or copied file): not this device's session, nor its ended reason.
            val edit = prefs.edit()
            (SESSION_KEYS + BOUND + ENDED).forEach(edit::remove)
            check(edit.commit()) { "foreign session not cleared" }
            return null
        }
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
            generation = prefs.getString(GENERATION, null) ?: return null,
            providerRefresh = prefs.getString(REFRESH, null),
        )
    }

    private fun installationFile() = File(app.noBackupFilesDir, INSTALLATION_FILE)

    private fun readInstallation(): String? =
        runCatching { installationFile().takeIf { it.isFile }?.readText()?.trim() }.getOrNull()?.takeIf { INSTALLATION_ID.matches(it) }

    /** A new ID, written to a temporary file, synced, renamed and read back: a returned ID is the one on disk. */
    private fun makeInstallation(): String {
        val id = "android-" + UUID.randomUUID()
        val file = installationFile()
        val temporary = File(file.parentFile, "$INSTALLATION_FILE.tmp")
        FileOutputStream(temporary).use { out ->
            out.write(id.toByteArray(Charsets.US_ASCII))
            out.fd.sync()
        }
        check(temporary.renameTo(file) && readInstallation() == id) { "installation ID not stored" }
        return id
    }

    private companion object {
        const val FILE = "larmu-account"
        const val INSTALLATION_FILE = "larmu-installation-id"
        val INSTALLATION_ID = Regex("^android-[0-9a-f-]{36}$")
        const val BOUND = "installationId"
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
        const val GENERATION = "generation"
        const val REFRESH = "providerRefresh"
        const val ENDED = "endedReason"
        val SESSION_KEYS = listOf(TOKEN, USER, DEVICE, EPOCH, EXPIRES, PROVIDER, SUBJECT, NAME, EMAIL, RECEIVING, GENERATION, REFRESH)
    }
}
