package app.larmu.core.data.account

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import app.larmu.core.logic.time.Zones
import java.time.ZoneId
import java.util.Locale

/** [DeviceFacts] from this phone's settings, read at each sign-in. */
class AndroidDeviceFacts(context: Context) : DeviceFactsSource {
    private val app = context.applicationContext

    override fun facts(): DeviceFacts {
        val locale = app.resources.configuration.locales.get(0) ?: Locale.getDefault()
        return DeviceFacts(
            appVersion = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull(),
            osVersion = "Android ${Build.VERSION.RELEASE}",
            name = DeviceIdentity.cleanName(Settings.Global.getString(app.contentResolver, Settings.Global.DEVICE_NAME))
                ?: DeviceIdentity.cleanName(Build.MODEL),
            installKey = DeviceIdentity.installKey(app.packageName, Settings.Secure.getString(app.contentResolver, Settings.Secure.ANDROID_ID)),
            uiLanguage = uiLanguage(locale),
            formatLocale = locale.toLanguageTag().takeIf { locale.language.isNotEmpty() && it != "und" } ?: "en",
            zoneId = ZoneId.systemDefault().id.takeIf(Zones::isIanaName) ?: "UTC",
            h24 = DateFormat.is24HourFormat(app),
        )
    }

    companion object {
        /** The app's shipped languages (ui-contract/i18n/languages.json `shipped`); the rest read English, as the app does. */
        private val SHIPPED = setOf("ko", "en", "ja")

        fun uiLanguage(locale: Locale): String = locale.language.takeIf { it in SHIPPED } ?: "en"
    }
}
