package app.larmu.core.data.account

import java.security.MessageDigest

/** Pure helpers for what this device tells the server about itself (POST /devices, POST /account/enroll). */
object DeviceIdentity {
    /** SSAID values that are no identity: blank, or the Android 2.2 emulator constant. */
    private const val BROKEN_SSAID = "9774d56d682e549c"

    /**
     * The install key (server V11): the same value for this app on this device and user profile across reinstalls, so a
     * reinstall takes over its earlier device row instead of filling the account's device list. SHA-256 hex of
     * `larmu-install-v1:<package>:<SSAID>` — the old app's derivation, so the update keeps the row. Null without a usable SSAID.
     */
    fun installKey(packageName: String, ssaid: String?): String? {
        val id = ssaid?.trim()?.takeIf { it.isNotEmpty() && !it.equals(BROKEN_SSAID, ignoreCase = true) } ?: return null
        val digest = MessageDigest.getInstance("SHA-256").digest("larmu-install-v1:$packageName:$id".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(java.util.Locale.ROOT, it.toInt() and 0xff) }
    }

    /**
     * A name the server keeps (its device-name rule): no control, format or line/paragraph separator characters, whitespace runs
     * as one space, trimmed, at most [max] code points. Null when nothing is left.
     */
    fun cleanName(raw: String?, max: Int = 40): String? {
        if (raw == null) return null
        val out = StringBuilder()
        var space = false
        var i = 0
        while (i < raw.length) {
            val cp = raw.codePointAt(i)
            i += Character.charCount(cp)
            when {
                Character.isWhitespace(cp) || Character.isSpaceChar(cp) -> space = out.isNotEmpty()
                dropped(cp) -> Unit
                else -> {
                    if (space) out.append(' ')
                    space = false
                    out.appendCodePoint(cp)
                }
            }
        }
        val text = out.toString()
        if (text.isEmpty()) return null
        return if (text.codePointCount(0, text.length) <= max) text else text.substring(0, text.offsetByCodePoints(0, max)).trimEnd()
    }

    private fun dropped(cp: Int): Boolean = when (Character.getType(cp).toByte()) {
        Character.CONTROL, Character.FORMAT, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR, Character.SURROGATE,
        Character.UNASSIGNED, Character.PRIVATE_USE -> true
        else -> false
    }

    /** The address as the account screen shows it: the first character of its local part, then `***@` and the domain. */
    fun maskEmail(email: String?): String? {
        val at = email?.lastIndexOf('@') ?: return null
        if (at <= 0 || at == email.length - 1) return null
        val first = email.substring(0, email.offsetByCodePoints(0, 1))
        return "$first***@${email.substring(at + 1)}"
    }
}
