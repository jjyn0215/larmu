package app.larmu.ui.platform

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * The browser for a page, the mail app for `mailto:` (ACTION_SENDTO: mail apps only); https and mailto only, as the desktop
 * ([LarmuLinks.openable], legal review L5). The app's own links (`/invite`, `/pair`)
 * are not opened here; the policies' paths are not the app's, so they go to the browser. Android-only APIs live in androidMain
 * (AGENTS.md shared/ui rule, checkUiBoundary).
 */
class AndroidLinkPort(private val context: Context) : LinkPort {
    override suspend fun open(url: String): Boolean {
        if (!LarmuLinks.openable(url)) return false
        val uri = Uri.parse(url)
        val intent = if (uri.scheme.equals("mailto", ignoreCase = true)) Intent(Intent.ACTION_SENDTO, uri)
        else Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
        return try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }
}
