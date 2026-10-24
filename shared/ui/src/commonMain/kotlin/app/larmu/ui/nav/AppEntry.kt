package app.larmu.ui.nav

import androidx.compose.runtime.Immutable
import kotlin.random.Random

/**
 * A way into the app from outside (m4-m5-plan 5.5 O9): a notification, the ringing screen, later an invite link. The
 * platform reads its intent into this; [app.larmu.ui.app.LarmuApp] applies it once on top of the stack it restored
 * ([Navigator.enter]) and hands [id] back, so neither a recomposition nor a recreated activity applies it again. [route]
 * null: the link could not be read — 오늘 with a note, nothing else changes. A plain launch is not an entry.
 */
@Immutable
data class AppEntry(val id: String, val route: Route?) {
    companion object {
        /** What an outside entry may open: tab roots, settings, the editor and an invite link (A6). Results and others come from the app's own flows. */
        fun allowed(route: Route): Boolean = route.isTab || route == Route.Settings || route is Route.Edit || route is Route.Invite
    }
}

/**
 * Invite tokens held in memory only (as the web's): a link's token never goes into a route key, the saved state or a log.
 * [hold] gives the reference a [Route.Invite] carries; [forget] after joining or declining; [clear] on sign-out (I1).
 */
object InviteTokens {
    private val held = mutableMapOf<String, String>()
    private var next = 0
    /** Per process: a reference restored after process death never finds a link held since. */
    private val process = Random.nextLong().toULong().toString(36)

    /** Main thread only (the UI's). */
    fun hold(token: String): String = held.entries.firstOrNull { it.value == token }?.key ?: "i$process-${++next}".also { held[it] = token }

    fun token(ref: String): String? = held[ref]

    fun forget(ref: String) { held.remove(ref) }

    fun clear() = held.clear()
}
