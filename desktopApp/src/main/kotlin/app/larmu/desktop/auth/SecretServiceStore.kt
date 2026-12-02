package app.larmu.desktop.auth

import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.Struct
import org.freedesktop.dbus.Tuple
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.annotations.Position
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.DBusSigHandler
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.Variant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Two out-arguments of a Secret Service call. */
class Two<A, B>(@field:Position(0) @JvmField val a: A, @field:Position(1) @JvmField val b: B) : Tuple()

/** The Secret Service's `(oayays)` secret: the session it is for, parameters (none for "plain"), the value and its type. */
class Secret(
    @field:Position(0) @JvmField val session: DBusPath,
    @field:Position(1) @JvmField val parameters: ByteArray,
    @field:Position(2) @JvmField val value: ByteArray,
    @field:Position(3) @JvmField val contentType: String,
) : Struct()

@Suppress("FunctionName")
@JvmSuppressWildcards
@DBusInterfaceName("org.freedesktop.Secret.Service")
interface SecretServiceApi : DBusInterface {
    fun OpenSession(algorithm: String, input: Variant<*>): Two<Variant<*>, DBusPath>
    fun ReadAlias(name: String): DBusPath
    fun SearchItems(attributes: Map<String, String>): Two<List<DBusPath>, List<DBusPath>>
    fun Unlock(objects: List<DBusPath>): Two<List<DBusPath>, DBusPath>
}

@Suppress("FunctionName")
@JvmSuppressWildcards
@DBusInterfaceName("org.freedesktop.Secret.Collection")
interface SecretCollectionApi : DBusInterface {
    fun CreateItem(properties: Map<String, Variant<*>>, secret: Secret, replace: Boolean): Two<DBusPath, DBusPath>
}

@Suppress("FunctionName")
@DBusInterfaceName("org.freedesktop.Secret.Item")
interface SecretItemApi : DBusInterface {
    fun GetSecret(session: DBusPath): Secret
    fun Delete(): DBusPath
}

@Suppress("FunctionName")
@DBusInterfaceName("org.freedesktop.Secret.Prompt")
interface SecretPromptApi : DBusInterface {
    fun Prompt(windowId: String)
    class Completed(path: String, val dismissed: Boolean, val result: Variant<*>) : DBusSignal(path, dismissed, result)
}

/**
 * The freedesktop Secret Service (GNOME Keyring, KWallet's bridge) on the session bus: items in the default collection with the
 * attributes `application=app.larmu` and `name=<name>`. The "plain" session algorithm (the value crosses the local session bus
 * only, as libsecret does without its optional encryption). A locked collection asks the keyring's own unlock prompt once.
 * [connect] returns null when no Secret Service answers or it has no default (lasting) collection — never the session collection,
 * which forgets at logout (review 2-8); the caller then keeps secrets in a 600 file.
 */
class SecretServiceStore private constructor(private val connection: DBusConnection) : SecretStore, AutoCloseable {
    override val kind = SecretStore.Kind.KEYRING
    private val service = connection.getRemoteObject(BUS, PATH, SecretServiceApi::class.java)
    private val session: DBusPath = service.OpenSession("plain", Variant("")).b

    private fun attributes(name: String) = mapOf("application" to APP, "name" to name)

    private fun unlocked(paths: List<DBusPath>): Boolean {
        if (paths.isEmpty()) return true
        val (_, prompt) = service.Unlock(paths).let { it.a to it.b }
        if (prompt.path == "/") return true
        return prompt(prompt)
    }

    /** Runs the keyring's prompt and waits for it (60 s); false when it was dismissed. */
    private fun prompt(path: DBusPath): Boolean {
        val done = CompletableFuture<Boolean>()
        val handler = DBusSigHandler<SecretPromptApi.Completed> { s -> if (s.path == path.path) done.complete(!s.dismissed) }
        connection.addSigHandler(SecretPromptApi.Completed::class.java, handler)
        return try {
            connection.getRemoteObject(BUS, path.path, SecretPromptApi::class.java).Prompt("")
            done.get(60, TimeUnit.SECONDS)
        } catch (e: Exception) {
            false
        } finally {
            runCatching { connection.removeSigHandler(SecretPromptApi.Completed::class.java, handler) }
        }
    }

    private fun item(name: String): DBusPath? {
        val found = service.SearchItems(attributes(name))
        found.a.firstOrNull()?.let { return it }
        val locked = found.b.firstOrNull() ?: return null
        return if (unlocked(listOf(locked))) locked else null
    }

    @Synchronized override fun get(name: String): String? = runCatching {
        val path = item(name) ?: return null
        String(connection.getRemoteObject(BUS, path.path, SecretItemApi::class.java).GetSecret(session).value, Charsets.UTF_8)
    }.getOrNull()

    @Synchronized override fun put(name: String, value: String): Boolean = runCatching {
        val collection = service.ReadAlias("default")
        if (collection.path == "/") return false
        if (!unlocked(listOf(collection))) return false
        val properties = mapOf<String, Variant<*>>(
            "org.freedesktop.Secret.Item.Label" to Variant("Larmu ($name)"),
            "org.freedesktop.Secret.Item.Attributes" to Variant(attributes(name), "a{ss}"),
        )
        val secret = Secret(session, ByteArray(0), value.toByteArray(Charsets.UTF_8), "text/plain; charset=utf8")
        val created = connection.getRemoteObject(BUS, collection.path, SecretCollectionApi::class.java).CreateItem(properties, secret, true)
        created.b.path == "/" || prompt(created.b)
    }.getOrDefault(false)

    @Synchronized override fun delete(name: String) {
        runCatching {
            val path = item(name) ?: return
            val prompt = connection.getRemoteObject(BUS, path.path, SecretItemApi::class.java).Delete()
            if (prompt.path != "/") prompt(prompt)
        }
    }

    /** A default collection (the login keyring) to keep the secrets in across logins. */
    private fun hasDefault(): Boolean = runCatching { service.ReadAlias("default").path != "/" }.getOrDefault(false)

    override fun close() { runCatching { connection.close() } }

    companion object {
        const val BUS = "org.freedesktop.secrets"
        const val PATH = "/org/freedesktop/secrets"
        const val APP = "app.larmu"

        /** The session bus's Secret Service, or null (none running, no bus). [address] replaces the session bus (tests). */
        fun connect(address: String? = null): SecretServiceStore? = runCatching {
            val c = (if (address != null) DBusConnectionBuilder.forAddress(address) else DBusConnectionBuilder.forSessionBus()).withShared(false).build()
            runCatching { SecretServiceStore(c).takeIf { it.hasDefault() } ?: error("no default collection") }.getOrElse { c.close(); throw it }
        }.getOrNull()
    }
}
