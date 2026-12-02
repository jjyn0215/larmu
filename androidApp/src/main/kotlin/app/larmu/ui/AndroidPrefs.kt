package app.larmu.ui

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import app.larmu.ui.platform.AppPrefs
import app.larmu.ui.platform.VolumeKeyAction
import app.larmu.ui.text.LanguageTags
import app.larmu.ui.theme.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.datetime.DayOfWeek
import java.util.Locale

/**
 * 계정·설정 values on Android (A8), in device-protected storage: the ringing screen reads the volume keys, the theme and the
 * language before the first unlock too (user decision 2026-10-24: volume keys in DE). Nothing here is secret. One state per
 * process; writes are synchronous so a ring right after a change already sees it.
 */
object AndroidPrefs {
    private const val FILE = "larmu.prefs"
    @Volatile private var state: MutableStateFlow<AppPrefs>? = null

    fun flow(context: Context): StateFlow<AppPrefs> = holder(context).asStateFlow()

    fun read(context: Context): AppPrefs = holder(context).value

    fun update(context: Context, change: (AppPrefs) -> AppPrefs) {
        val holder = holder(context)
        val next = synchronized(this) { change(holder.value).also { write(context, it); holder.value = it } }
        if (Build.VERSION.SDK_INT >= 33 && next.language != AppLanguage.system(context)) AppLanguage.set(context, next.language)
    }

    /**
     * Android 13+: the per-app language may have been changed in the system settings while the process lived (only the
     * activity is recreated) — read it again (A8 review L3). The system keeps it, so nothing is written.
     */
    fun syncLanguage(context: Context) {
        if (Build.VERSION.SDK_INT < 33) return
        val holder = holder(context)
        val system = AppLanguage.system(context)
        synchronized(this) { if (holder.value.language != system) holder.value = holder.value.copy(language = system) }
    }

    private fun holder(context: Context): MutableStateFlow<AppPrefs> = state ?: synchronized(this) {
        state ?: MutableStateFlow(load(context)).also { state = it }
    }

    private fun prefs(context: Context) = context.applicationContext.createDeviceProtectedStorageContext().getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun load(context: Context): AppPrefs {
        val p = prefs(context)
        return AppPrefs(
            // Android 13+: the system keeps the per-app language (it can be changed in the system settings too).
            language = if (Build.VERSION.SDK_INT >= 33) AppLanguage.system(context) else p.getString("language", null),
            h24 = if (p.contains("h24")) p.getBoolean("h24", true) else null,
            weekStart = p.getString("weekStart", null)?.let { runCatching { DayOfWeek.valueOf(it) }.getOrNull() },
            theme = p.getString("theme", null)?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() },
            defaultZone = p.getString("defaultZone", null),
            volumeKeys = p.getString("volumeKeys", null)?.let { runCatching { VolumeKeyAction.valueOf(it) }.getOrNull() } ?: VolumeKeyAction.NONE,
        )
    }

    private fun write(context: Context, a: AppPrefs) {
        prefs(context).edit().apply {
            putOrRemove("language", a.language)
            a.h24?.let { putBoolean("h24", it) } ?: remove("h24")
            putOrRemove("weekStart", a.weekStart?.name)
            putOrRemove("theme", a.theme?.name)
            putOrRemove("defaultZone", a.defaultZone)
            putString("volumeKeys", a.volumeKeys.name)
        }.commit()
    }

    private fun android.content.SharedPreferences.Editor.putOrRemove(key: String, value: String?) {
        if (value == null) remove(key) else putString(key, value)
    }

    /** Tests only: a new Application per Robolectric test. */
    @androidx.annotation.VisibleForTesting
    fun resetForTest() = synchronized(this) { state = null }
}

/**
 * Per-app language (ANDROID-CONVENTIONS 17). Android 13+: the system's per-app language (`LocaleManager`, also shown in the
 * system settings through `locales_config.xml`); it recreates the activities itself. Before 13: the choice is applied to
 * each activity's context ([wrap]) and the process default, and the activities are recreated. Null follows the system.
 */
object AppLanguage {
    /** Android 13+ only; before it the activity recreates itself when the stored choice changes (MainActivity). */
    fun set(context: Context, tag: String?) {
        if (Build.VERSION.SDK_INT < 33) return
        context.getSystemService(LocaleManager::class.java).applicationLocales = if (tag == null) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(applied(tag))
    }

    /** The per-app language as one of the app's IDs (the whole tag: zh-Hant-TW is zh-Hant, not zh), null when none applies. */
    fun system(context: Context): String? =
        if (Build.VERSION.SDK_INT >= 33) context.getSystemService(LocaleManager::class.java).applicationLocales.takeIf { !it.isEmpty }?.get(0)
            ?.let { LanguageTags.resolve(it.toLanguageTag()) } else null

    /**
     * The platform tag for an app language ID: Chinese with a region of its script (docs/i18n-plan.md 2.3, Compose resources
     * have no script qualifier), the system's region when it is one. Other languages as they are.
     */
    fun applied(id: String): String = LanguageTags.platformTag(id, Resources.getSystem().configuration.locales[0].country)

    /**
     * The tag an activity applies over [current] (its configuration's locale), or null to keep it. A choice before Android 13:
     * that language as [applied] (13+ the system applies the per-app language, already a platform tag). Following the system
     * (no choice), every version: Chinese whose region is the other script's or none becomes its script's region
     * ([LanguageTags.followSystem]: zh-Hans-HK → zh-Hans-CN), since Compose resources read the default locale's language and
     * region only. Anything else stays as the system has it.
     */
    fun tagFor(chosen: String?, current: Locale, sdk: Int = Build.VERSION.SDK_INT, systemRegion: String = current.country): String? = when {
        chosen != null -> if (sdk >= 33) null else LanguageTags.platformTag(chosen, systemRegion)
        else -> LanguageTags.followSystem(current.toLanguageTag())
    }

    /** The activity's resources and the process default (what Compose resources read) in [tagFor]'s language, if any. */
    fun wrap(base: Context): Context {
        val current = base.resources.configuration.locales[0]
        val tag = tagFor(AndroidPrefs.read(base).language, current, systemRegion = Resources.getSystem().configuration.locales[0].country) ?: return base
        val locale = Locale.forLanguageTag(tag)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration).apply { setLocale(locale) }
        return base.createConfigurationContext(config)
    }
}
