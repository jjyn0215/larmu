package app.larmu.net

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.provider.Settings
import java.security.MessageDigest

/**
 * How this phone names itself on the account's device lists and how a reinstall of this app is recognised (2026-12-02 devices
 * cleanup).
 *
 * Name: the phone's own name the person set or saw in its settings (`Settings.Global.DEVICE_NAME`, e.g. "Galaxy S24+" on a
 * Galaxy), else the model code (`Build.MODEL`, "SM-S926N"). Cleaned to the server's G3 rule, so a sign-in is never refused for it.
 *
 * Install key: a digest of this app's SSAID (`Settings.Secure.ANDROID_ID`, scoped to the signing key, the Android user and the
 * phone since Android 8) with the package name. It stays the same when this app is reinstalled or its data cleared, and
 * changes with a factory reset, another phone, another Android user or work profile, or another build (debug/release). The
 * SSAID itself never leaves the phone; the server keeps only its own keyed hash per account (V11).
 */
object DeviceIdentity {
    /** The name to show for this phone: its own name, else the model code. */
    fun name(context: Context): String? =
        pick(runCatching { Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME) }.getOrNull(), Build.MODEL)

    /** The model code as earlier versions sent it (their automatic name), for [DeviceNameSync]. */
    fun modelName(): String? = clean(Build.MODEL)

    fun pick(own: String?, model: String?): String? = clean(own) ?: clean(model)

    /**
     * The server's G3 rule (1..40 code points, no Cc/Cf/Zl/Zp or unpaired surrogates) applied instead of refused: runs of white
     * space (line breaks and separators too) one space, the other refused characters dropped, trimmed, cut at 40 code points.
     * Null when nothing is left.
     */
    fun clean(raw: String?): String? {
        if (raw == null) return null
        val out = StringBuilder()
        var space = false
        raw.codePoints().forEach { c ->
            when {
                // White space first: a line break or separator between words stays a space, not a join.
                Character.isWhitespace(c) || Character.isSpaceChar(c) -> space = out.isNotEmpty()
                Character.getType(c).toByte() in REFUSED -> Unit
                else -> {
                    if (space) out.append(' ')
                    space = false
                    out.appendCodePoint(c)
                }
            }
        }
        val s = out.toString()
        if (s.isEmpty()) return null
        return if (s.codePointCount(0, s.length) > MAX) s.substring(0, s.offsetByCodePoints(0, MAX)).trimEnd() else s
    }

    @SuppressLint("HardwareIds") // app-scoped SSAID, digested with the package; never sent or stored as it is.
    fun installKey(context: Context): String? =
        keyOf(context.packageName, runCatching { Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) }.getOrNull())

    /** SHA-256 hex of the package and the SSAID; null without a usable SSAID (none, blank, or the old shared emulator value). */
    fun keyOf(packageName: String, androidId: String?): String? {
        val id = androidId?.trim()?.takeIf { it.isNotEmpty() && it != BROKEN_ANDROID_ID } ?: return null
        val digest = MessageDigest.getInstance("SHA-256").digest("larmu-install-v1:$packageName:$id".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private const val MAX = 40
    /** The one ANDROID_ID many early devices shared (Android 2.2); never a key. */
    private const val BROKEN_ANDROID_ID = "9774d56d682e549c"
    private val REFUSED = setOf(Character.CONTROL, Character.FORMAT, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR, Character.SURROGATE)
}
