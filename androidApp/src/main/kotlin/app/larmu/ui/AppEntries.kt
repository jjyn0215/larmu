package app.larmu.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import app.larmu.MainActivity
import app.larmu.ui.nav.AppEntry
import app.larmu.ui.nav.Route
import java.util.UUID

/**
 * Intents into [MainActivity] as an [AppEntry] (m4-m5-plan O9): `larmu://app/<route key>` on an explicit intent. A plain
 * launch (no data) is not an entry; any other data is one that could not be read (오늘 with a note).
 */
object AppEntries {
    private const val SCHEME = "larmu"
    private const val HOST = "app"

    /**
     * From another task (the ringing screen, a notification): the app's task comes to the front and the running
     * activity gets it through onNewIntent (singleTop, nothing above it) instead of a second one.
     */
    fun intent(context: Context, route: Route): Intent = Intent(context, MainActivity::class.java)
        .setAction(Intent.ACTION_VIEW)
        .setData(Uri.parse("$SCHEME://$HOST/${route.key}"))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    fun read(intent: Intent?): AppEntry? {
        val data = intent?.data ?: return null
        val route = if (data.scheme == SCHEME && data.host == HOST) Route.parse(data.path.orEmpty().removePrefix("/")) else null
        return AppEntry(UUID.randomUUID().toString(), route)
    }
}
