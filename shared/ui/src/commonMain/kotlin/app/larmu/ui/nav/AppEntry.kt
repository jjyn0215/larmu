package app.larmu.ui.nav

import androidx.compose.runtime.Immutable

/**
 * A way into the app from outside (m4-m5-plan 5.5 O9): a notification, the ringing screen, later an invite link. The
 * platform reads its intent into this; [app.larmu.ui.app.LarmuApp] applies it once on top of the stack it restored
 * ([Navigator.enter]) and hands [id] back, so neither a recomposition nor a recreated activity applies it again. [route]
 * null: the link could not be read — 오늘 with a note, nothing else changes. A plain launch is not an entry.
 */
@Immutable
data class AppEntry(val id: String, val route: Route?) {
    companion object {
        /** What an outside entry may open: tab roots, settings and the editor. Results and others come from the app's own flows. */
        fun allowed(route: Route): Boolean = route.isTab || route == Route.Settings || route is Route.Edit
    }
}
