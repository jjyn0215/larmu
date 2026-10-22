package app.larmu.ui.platform

import android.content.Context
import android.content.Intent

/** Android share sheet. Android-only APIs live in androidMain (AGENTS.md shared/ui rule, checkUiBoundary). */
class AndroidSharePort(private val context: Context) : SharePort {
    override fun shareText(text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
