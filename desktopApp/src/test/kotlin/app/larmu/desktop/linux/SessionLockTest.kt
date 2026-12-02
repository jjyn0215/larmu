package app.larmu.desktop.linux

import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.exceptions.DBusExecutionException
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.types.Variant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Review 2-4: the lock check finds this user's graphical session — by `XDG_SESSION_ID`, else the display session (an app
 * started outside any session, as autostart's systemd user service), else the screen saver — on a private bus standing in for
 * the system bus, with a fake logind.
 */
class SessionLockTest {
    private class FakeManager(private val sessions: Map<String, String>) : Login1Manager {
        override fun GetSession(sessionId: String): DBusPath = DBusPath(sessions[sessionId] ?: throw DBusExecutionException("No session '$sessionId' known"))
        override fun getObjectPath() = "/org/freedesktop/login1"
    }

    private class FakeSession(private val path: String, @Volatile var locked: Boolean) : Properties {
        @Suppress("UNCHECKED_CAST")
        override fun <A : Any?> Get(interfaceName: String?, propertyName: String?): A = locked as A
        override fun <A : Any?> Set(interfaceName: String?, propertyName: String?, value: A) = Unit
        override fun GetAll(interfaceName: String?): Map<String, Variant<*>> = mapOf("LockedHint" to Variant(locked))
        override fun getObjectPath() = path
    }

    private fun withLogind(block: (address: String, session: FakeSession) -> Unit) {
        if (!PrivateBus.available) return
        PrivateBus().use { bus ->
            DBusConnectionBuilder.forAddress(bus.address).withShared(false).build().use { server ->
                server.requestBusName(SessionLock.LOGIN1)
                val path = "/org/freedesktop/login1/session/c2"
                server.exportObject("/org/freedesktop/login1", FakeManager(mapOf("c2" to path)))
                val session = FakeSession(path, locked = true)
                server.exportObject(path, session)
                block(bus.address, session)
            }
        }
    }

    @Test fun theSessionFromTheEnvironment() = withLogind { address, session ->
        SessionLock(address, sessionId = { "c2" }, displaySession = { null }, screenSaver = { null }).use { lock ->
            assertEquals(true, lock.locked())
            session.locked = false
            assertEquals(false, lock.locked(), "read again each time")
        }
    }

    @Test fun outsideAnySessionTheUsersDisplaySession() = withLogind { address, session ->
        session.locked = false
        SessionLock(address, sessionId = { null }, displaySession = { "c2" }, screenSaver = { true }).use { lock ->
            assertEquals(false, lock.locked(), "the display session's hint, not the screen saver")
        }
        // An unknown session ID from the environment falls through to the display session.
        SessionLock(address, sessionId = { "c9" }, displaySession = { "c2" }, screenSaver = { null }).use { lock ->
            assertEquals(false, lock.locked())
        }
    }

    @Test fun noSessionThenTheScreenSaverThenUnknown() = withLogind { address, _ ->
        SessionLock(address, sessionId = { null }, displaySession = { null }, screenSaver = { true }).use { lock ->
            assertEquals(true, lock.locked(), "no logind session found: the screen saver says it")
        }
        SessionLock(address, sessionId = { null }, displaySession = { null }, screenSaver = { null }).use { lock ->
            assertNull(lock.locked(), "unknown: the notification uses the generic name")
        }
    }

    @Test fun theDisplaySessionThroughLoginctl() {
        val asked = mutableListOf<String>()
        val id = SessionLock.displaySessionOfUser(Commands { cmd -> asked += cmd.joinToString(" "); "c2\n" })
        assertEquals("c2", id)
        val uid = java.nio.file.Files.getAttribute(java.nio.file.Path.of("/proc/self"), "unix:uid").toString()
        assertEquals(listOf("loginctl show-user $uid -p Display --value"), asked)
        assertNull(SessionLock.displaySessionOfUser(Commands { "\n" }), "no display session")
    }
}
