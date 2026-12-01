package app.larmu.desktop.auth

import app.larmu.desktop.DesktopPaths
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.Properties

/**
 * Where the desktop keeps its secrets (plan §5 저장, U11): the server session token and the Firebase refresh token. The Secret
 * Service (GNOME Keyring, KWallet) when the session has one, else a file only this user can read ([FileSecretStore]). Never
 * logged.
 */
interface SecretStore {
    enum class Kind { KEYRING, FILE }
    val kind: Kind
    fun get(name: String): String?
    fun put(name: String, value: String): Boolean
    fun delete(name: String)

    companion object {
        /** The Secret Service when it answers, else `credentials` (600) in [config] (700). */
        fun open(config: Path, secretService: () -> SecretStore? = { SecretServiceStore.connect() }): SecretStore =
            secretService() ?: FileSecretStore(config.resolve("credentials"))
    }
}

/** `$XDG_CONFIG_HOME/larmu/credentials`: owner-only file in an owner-only directory, rewritten atomically. */
class FileSecretStore(private val file: Path) : SecretStore {
    override val kind = SecretStore.Kind.FILE

    @Synchronized private fun load() = Properties().apply { if (Files.isRegularFile(file)) Files.newBufferedReader(file).use { load(it) } }

    @Synchronized override fun get(name: String): String? = load().getProperty(name)

    @Synchronized override fun put(name: String, value: String): Boolean = runCatching { write(load().apply { setProperty(name, value) }) }.isSuccess

    @Synchronized override fun delete(name: String) { runCatching { write(load().apply { remove(name) }) } }

    private fun write(props: Properties) {
        DesktopPaths.privateDir(file.parent)
        val tmp = file.resolveSibling(file.fileName.toString() + ".tmp")
        Files.deleteIfExists(tmp)
        Files.createFile(tmp, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
        Files.newBufferedWriter(tmp).use { props.store(it, null) }
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
}
