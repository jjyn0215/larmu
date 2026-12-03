package app.larmu.ui.platform

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred

/**
 * The browser for a page, the mail app for a mail (ACTION_SENDTO: mail apps only); only what [LarmuLinks.check] lets through,
 * as on the desktop (legal review L5), its scheme already in lower case as intent filters want it. The app's own links
 * (`/invite`, `/pair`) are not opened here; the policies' paths are not the app's, so they go to the browser. Done before it
 * returns, so the answer is there at once. Android-only APIs live in androidMain (AGENTS.md shared/ui rule, checkUiBoundary).
 */
class AndroidLinkPort(private val context: Context) : LinkPort {
    override fun open(link: CheckedLink): Deferred<Boolean> {
        val uri = Uri.parse(link.url)
        val intent = if (link.isMail) Intent(Intent.ACTION_SENDTO, uri) else Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
        val opened = try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
        return CompletableDeferred(opened)
    }
}
