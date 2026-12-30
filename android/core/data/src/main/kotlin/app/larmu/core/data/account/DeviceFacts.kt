package app.larmu.core.data.account

/**
 * What a sign-in tells the server about this device and its person's settings. [uiLanguage] one of ui-contract's language
 * IDs, [formatLocale] a BCP 47 tag, [zoneId] an IANA zone, [h24] the clock format.
 */
data class DeviceFacts(
    val appVersion: String?,
    val osVersion: String,
    val name: String?,
    val installKey: String?,
    val uiLanguage: String,
    val formatLocale: String,
    val zoneId: String,
    val h24: Boolean,
)

fun interface DeviceFactsSource {
    fun facts(): DeviceFacts
}
