package app.larmu.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import app.larmu.MainActivity
import app.larmu.ui.nav.AppEntry
import app.larmu.shared.protocol.PairingLink
import app.larmu.ui.nav.InviteTokens
import app.larmu.ui.nav.PairingTokens
import app.larmu.ui.nav.Route
import app.larmu.ui.platform.InviteRules
import java.util.UUID

/**
 * Intents into [MainActivity] as an [AppEntry] (m4-m5-plan O9): `larmu://app/<route key>` on an explicit intent, an invite
 * link (A6) and a PC sign-in link (M10, `https://larmu.app/pair#<token>`: PC에서 로그인 with the token held like an invite's). A plain launch (no data) is not an entry; any other data is one that could not be read (오늘 with a note).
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

    /**
     * An invite link (App Links, `https://larmu.app/invite#<token>`, A6) opens 초대 with the token held in memory
     * ([InviteTokens]) and taken out of [intent]: what the activity keeps of it (its intent) no longer holds the token.
     */
    fun read(intent: Intent?): AppEntry? {
        val data = intent?.data ?: return null
        val route = when {
            data.scheme == SCHEME && data.host == HOST -> Route.parse(data.path.orEmpty().removePrefix("/"))
            isInviteLink(data) -> {
                forgetLink(intent)
                InviteRules.token(data.toString())?.let { Route.Invite(InviteTokens.hold(it)) }
            }
            isPairingLink(data) -> {
                forgetLink(intent)
                PairingLink.tokenOf(data.toString())?.let { Route.PcSignIn(PairingTokens.hold(it)) }
            }
            else -> null
        }
        return AppEntry(UUID.randomUUID().toString(), route)
    }

    /**
     * Takes an invite link's token out of [intent] without opening it: a restored activity is handed its launch intent again
     * (A6 review M3), and that one was applied before (O9) — its token has nothing more to do here.
     */
    fun forgetLink(intent: Intent?) {
        if (intent?.data?.let { isInviteLink(it) || isPairingLink(it) } == true) intent.data = null
    }

    private fun isInviteLink(data: Uri) = data.scheme == "https" && data.host == INVITE_HOST && data.path != PairingLink.PATH

    /** M10: a PC's QR read by the system camera (`https://larmu.app/pair#<token>`), the same App Link host as invites. */
    private fun isPairingLink(data: Uri) = data.scheme == "https" && data.host == PairingLink.HOST && data.path == PairingLink.PATH

    private val INVITE_HOST = InviteRules.ORIGIN.removePrefix("https://")
}
