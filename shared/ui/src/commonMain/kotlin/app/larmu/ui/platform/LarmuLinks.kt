package app.larmu.ui.platform

import app.larmu.ui.text.LanguageTags

/**
 * The public pages and the contact address the app opens ([LinkPort]): the terms and the privacy policy (docs/legal, published
 * on the site) and the operator's mail. The policies exist in Korean and English only: Korean pages for ko, the English ones
 * for every other language (the web's `policyBase`, web/src/i18n/languages.ts).
 */
object LarmuLinks {
    const val SITE = "https://larmu.app"

    /** web/src/operator.json `email`, which the site and the policies publish (a desktop test keeps the two equal). */
    const val CONTACT_EMAIL = "jjyn0215@gmail.com"

    const val CONTACT = "mailto:$CONTACT_EMAIL"

    /** The privacy policy for [language] (a BCP 47 tag, the language shown). */
    fun privacy(language: String): String = SITE + base(language) + "/privacy/"

    /** The terms of service for [language]. */
    fun terms(language: String): String = SITE + base(language) + "/terms/"

    /**
     * [url] as a [LinkPort] opens it: a web page over https with a host, or a mail address, with its scheme in lower case
     * (`HTTPS:`, `MAILTO:` are the same links). Null for anything else (http:, file:, intent:, custom schemes), on every
     * platform alike (legal review L5). Only what `java.net.URI` also accepts (the desktop parses it, Android's `Uri.parse`
     * takes anything): ASCII, `%` followed by two hex digits, host labels without a leading or trailing `-`, one `#`; no
     * spaces, `<>"{}|\^`, brackets or other characters a URI must escape. No case-insensitive regex: Android's is Unicode-aware
     * and would take `ſ` for `s`.
     */
    fun check(url: String): CheckedLink? {
        val scheme = url.substringBefore(':', missingDelimiterValue = "")
        if (scheme.isEmpty() || !scheme.all { it in 'a'..'z' || it in 'A'..'Z' }) return null
        val normalized = scheme.lowercase() + url.substring(scheme.length)
        return if (HTTPS.matches(normalized) || MAILTO.matches(normalized)) CheckedLink(normalized) else null
    }

    /** RFC 3986 pchar: unreserved, sub-delims, `:`, `@`, or a percent escape. */
    private const val PCHAR = """(?:[A-Za-z0-9._~!$&'()*+,;=:@-]|%[0-9A-Fa-f]{2})"""
    /** [PCHAR] without `@`, for a mail address's two halves. */
    private const val MCHAR = """(?:[A-Za-z0-9._~!$&'()*+,;=:-]|%[0-9A-Fa-f]{2})"""
    private const val LABEL = """[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?"""
    private const val QUERY = """(?:\?(?:$PCHAR|[/?])*)?"""
    private const val FRAGMENT = """(?:#(?:$PCHAR|[/?])*)?"""

    private val HTTPS = Regex("""https://$LABEL(?:\.$LABEL)*(?::[0-9]{1,5})?(?:/(?:$PCHAR|/)*)?$QUERY$FRAGMENT""")
    private val MAILTO = Regex("""mailto:$MCHAR+@$MCHAR+$QUERY""")

    private fun base(language: String): String = if (LanguageTags.resolve(language) == "ko") "" else "/en"
}

/**
 * An address a [LinkPort] opens, made only by [LarmuLinks.check]: `https:` or `mailto:`, the scheme already in lower case, so
 * the platforms branch on [isMail] and never on the scheme as typed (review of legal-followup, L: `MAILTO:` passed the check
 * but missed Android's `mailto` intent filters, which compare the scheme as it is, and took the desktop's browser branch).
 */
class CheckedLink internal constructor(val url: String) {
    /** A new mail (the mail app), else a page (the browser). */
    val isMail: Boolean get() = url.startsWith("mailto:")

    override fun equals(other: Any?) = other is CheckedLink && other.url == url
    override fun hashCode() = url.hashCode()
    override fun toString() = url
}
