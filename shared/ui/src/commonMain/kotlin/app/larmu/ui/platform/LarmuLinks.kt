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
     * What a [LinkPort] opens: a web page over https with a host, or a mail address. Nothing else (http:, file:, intent:,
     * custom schemes), on every platform alike (legal review L5).
     */
    fun openable(url: String): Boolean = HTTPS.matches(url) || MAILTO.matches(url)

    private val HTTPS = Regex("""(?i)https://[a-z0-9.-]+(:[0-9]{1,5})?([/?#]\S*)?""")
    private val MAILTO = Regex("""(?i)mailto:[^\s/?@]+@[^\s/?@]+(\?\S*)?""")

    private fun base(language: String): String = if (LanguageTags.resolve(language) == "ko") "" else "/en"
}
