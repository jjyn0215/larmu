package app.larmu.desktop.auth

import app.larmu.desktop.linux.PrivateBus
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.types.Variant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** M10 L8: the Secret Service client against a minimal fake service on a private bus (U11: keyring first). */
class SecretServiceTest {
    /** One unlocked default collection holding items in memory. */
    private class FakeService(private val conn: DBusConnection, private val withDefault: Boolean = true) : SecretServiceApi, SecretCollectionApi {
        val items = mutableMapOf<String, Pair<Map<String, String>, ByteArray>>()
        private var next = 0
        override fun OpenSession(algorithm: String, input: Variant<*>) = Two<Variant<*>, DBusPath>(Variant(""), DBusPath("/org/freedesktop/secrets/session/s1"))
        override fun ReadAlias(name: String) = DBusPath(if (withDefault) COLLECTION else "/")
        override fun SearchItems(attributes: Map<String, String>) =
            Two<List<DBusPath>, List<DBusPath>>(items.filterValues { it.first == attributes }.keys.map(::DBusPath), emptyList())
        override fun Unlock(objects: List<DBusPath>) = Two<List<DBusPath>, DBusPath>(objects, DBusPath("/"))
        override fun CreateItem(properties: Map<String, Variant<*>>, secret: Secret, replace: Boolean): Two<DBusPath, DBusPath> {
            @Suppress("UNCHECKED_CAST")
            val attrs = properties["org.freedesktop.Secret.Item.Attributes"]!!.value as Map<String, String>
            val path = items.entries.firstOrNull { replace && it.value.first == attrs }?.key ?: "$COLLECTION/i${++next}"
            if (path !in items) conn.exportObject(path, Item(path))
            items[path] = attrs to secret.value
            return Two(DBusPath(path), DBusPath("/"))
        }
        override fun getObjectPath() = "/org/freedesktop/secrets"

        inner class Item(private val path: String) : SecretItemApi {
            override fun GetSecret(session: DBusPath) = Secret(session, ByteArray(0), items.getValue(path).second, "text/plain")
            override fun Delete(): DBusPath { items.remove(path); return DBusPath("/") }
            override fun getObjectPath() = path
        }

        companion object { const val COLLECTION = "/org/freedesktop/secrets/collection/login" }
    }

    @Test fun putGetReplaceDelete() {
        if (!PrivateBus.available) return
        PrivateBus().use { bus ->
            DBusConnectionBuilder.forAddress(bus.address).withShared(false).build().use { conn ->
                val fake = FakeService(conn)
                conn.requestBusName(SecretServiceStore.BUS)
                conn.exportObject("/org/freedesktop/secrets", fake)
                conn.exportObject(FakeService.COLLECTION, object : SecretCollectionApi by fake { override fun getObjectPath() = FakeService.COLLECTION })
                val store = assertNotNull(SecretServiceStore.connect(bus.address))
                store.use {
                    assertEquals(SecretStore.Kind.KEYRING, it.kind)
                    assertNull(it.get("session"))
                    assertEquals(true, it.put("session", "tok-1"))
                    assertEquals("tok-1", it.get("session"))
                    it.put("session", "tok-2")
                    assertEquals("tok-2", it.get("session"))
                    assertEquals(1, fake.items.size, "replaced, not added")
                    assertEquals(mapOf("application" to "app.larmu", "name" to "session"), fake.items.values.single().first)
                    it.delete("session")
                    assertNull(it.get("session"))
                }
            }
        }
    }

    /** Review 2-8: a service without a default collection is not used (its session collection forgets at logout): the file. */
    @Test fun noDefaultCollectionMeansTheFile() {
        if (!PrivateBus.available) return
        PrivateBus().use { bus ->
            DBusConnectionBuilder.forAddress(bus.address).withShared(false).build().use { conn ->
                conn.requestBusName(SecretServiceStore.BUS)
                conn.exportObject("/org/freedesktop/secrets", FakeService(conn, withDefault = false))
                assertNull(SecretServiceStore.connect(bus.address))
                val dir = java.nio.file.Files.createTempDirectory("larmu-secrets")
                try {
                    assertEquals(SecretStore.Kind.FILE, SecretStore.open(dir) { SecretServiceStore.connect(bus.address) }.kind)
                } finally { dir.toFile().deleteRecursively() }
            }
        }
    }

    @Test fun noServiceMeansNull() {
        if (!PrivateBus.available) return
        PrivateBus().use { bus -> assertNull(SecretServiceStore.connect(bus.address)) }
    }
}
