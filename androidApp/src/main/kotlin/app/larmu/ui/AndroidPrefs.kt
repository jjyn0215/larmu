package app.larmu.ui

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import android.text.TextUtils
import android.view.View
import androidx.compose.ui.unit.LayoutDirection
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
        val next = synchronized(this) {
            val before = holder.value
            change(before).also {
                write(context, it)
                // Before Android 13 the process default goes first: the screens read it as soon as they see the new value.
                if (Build.VERSION.SDK_INT < 33 && it.language != before.language) AppLanguage.set(context, it.language)
                holder.value = it
            }
        }
        if (Build.VERSION.SDK_INT >= 33 && next.language != AppLanguage.system(context)) AppLanguage.set(context, next.language)
    }

    /**
     * Android 13+: the per-app language may have been changed in the system settings while the process lived (MainActivity
     * gets a configuration change, other activities are recreated) — read it again (A8 review L3). The system keeps it, so
     * nothing is written.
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
 * system settings through `locales_config.xml`); the system changes the process's configuration and default locale, and
 * MainActivity takes the change itself (manifest `configChanges`) instead of being recreated. Before 13: the choice is
 * applied to each activity's context when it is made ([wrap]) and to the process default when it changes ([set]); the
 * running screens switch in the composition ([shown]). Null follows the system.
 *
 * Not recreating MainActivity is the point (lang-flicker, 2026-12-02): the recreated activity's window showed black for a
 * few frames before its first one drew (S24+ report; WayDroid 13: ~80 ms, J2 Pro 11: 0.5–0.8 s) — before the window
 * background, so no colour there could cover it.
 */
object AppLanguage {
    /**
     * Android 13+: the system's per-app language. Before it: the process default (the system's languages for null). [tag] is
     * normalized first (i18n S1): an app language ID ([LanguageTags.resolve]) applied as its platform tag ([applied]);
     * anything else — null, blank, a language this build does not offer — follows the system, so the platform never gets an
     * empty or malformed list (`LocaleList.setDefault` throws on one).
     */
    fun set(context: Context, tag: String?) {
        val id = tag?.let { LanguageTags.resolve(it) }
        if (Build.VERSION.SDK_INT >= 33) {
            context.getSystemService(LocaleManager::class.java).applicationLocales = if (id == null) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(applied(id))
        } else {
            LocaleList.setDefault(id?.let { LocaleList.forLanguageTags(applied(it)) } ?: followed(Resources.getSystem().configuration.locales))
        }
    }

    /** The per-app language as one of the app's IDs (the whole tag: zh-Hant-TW is zh-Hant, not zh), null when none applies. */
    fun system(context: Context): String? =
        if (Build.VERSION.SDK_INT >= 33) context.getSystemService(LocaleManager::class.java).applicationLocales.takeIf { !it.isEmpty }?.get(0)
            ?.let { LanguageTags.resolve(it.toLanguageTag()) } else null

    /**
     * The platform tag for an app language ID: Chinese with one of its script's directory regions (docs/i18n-plan.md 7,
     * Compose resources have no script qualifier), the system's region when it is one. Other languages as they are.
     */
    fun applied(id: String): String = LanguageTags.platformTag(id, Resources.getSystem().configuration.locales[0].country)

    /**
     * [locales] as the app applies them when it follows the system: the first one corrected so Compose resources find its
     * script's directory ([LanguageTags.followSystem]: zh-Hans-HK → zh-Hans-CN), the rest as they are.
     */
    fun followed(locales: LocaleList): LocaleList {
        if (locales.isEmpty) return locales
        val first = Locale.forLanguageTag(LanguageTags.followSystem(locales[0].toLanguageTag()) ?: return locales)
        // LocaleList refuses duplicates: the corrected one may already be further down the list.
        return LocaleList(first, *(1 until locales.size()).map { locales[it] }.filter { it != first }.toTypedArray())
    }

    /**
     * On a configuration change MainActivity takes itself, before its composition reads it: the process default for what
     * reads it when the screens compose again (Compose resources, dates, zone and country names). Android 13+: as
     * [configuration] has it (the system sets it too; this is whatever order it keeps), Chinese corrected ([followed]).
     * Before 13 the framework puts the system's languages back as the default on each change (a new system language
     * included): a choice made here is set again, so the screens and the dates stay in it (lang-flicker review H1).
     */
    fun followConfiguration(context: Context, configuration: Configuration) {
        if (Build.VERSION.SDK_INT < 33) AndroidPrefs.read(context).language?.takeIf { LanguageTags.resolve(it) != null }?.let { set(context, it); return }
        if (!configuration.locales.isEmpty) LocaleList.setDefault(followed(configuration.locales))
    }

    /**
     * The language the screens show, for the composition (`ProvideAppLanguage`): the locale the process default was set to.
     * Android 13+: [configuration]'s — the system puts the per-app language there and MainActivity's composition gets each
     * change. Before 13: the [stored] choice as applied (the activity's configuration keeps the one it was made with), else
     * [configuration]'s. Following the system, Chinese as corrected ([followed]).
     */
    fun shown(configuration: Configuration, stored: String?): Locale {
        val chosen = stored?.let { LanguageTags.resolve(it) }
        return when {
            Build.VERSION.SDK_INT < 33 && chosen != null -> Locale.forLanguageTag(applied(chosen))
            configuration.locales.isEmpty -> Locale.getDefault()
            else -> followed(configuration.locales)[0]
        }
    }

    /** [locale]'s text direction, for the composition (the window's may still be the one it was made with before 13). */
    fun direction(locale: Locale): LayoutDirection =
        if (TextUtils.getLayoutDirectionFromLocale(locale) == View.LAYOUT_DIRECTION_RTL) LayoutDirection.Rtl else LayoutDirection.Ltr

    /**
     * The tag an activity applies over [current] (its configuration's locale), or null to keep it. A choice before Android 13:
     * that language as its platform tag (13+ the system applies the per-app language, already a platform tag). Following the
     * system (no usable choice), every version: Chinese whose region is the other script's or none becomes its script's
     * region ([LanguageTags.followSystem]: zh-Hans-HK → zh-Hans-CN), since Compose resources read the default locale's
     * language and region only. Anything else stays as the system has it.
     */
    fun tagFor(chosen: String?, current: Locale, sdk: Int = Build.VERSION.SDK_INT, systemRegion: String = current.country): String? {
        val id = chosen?.let { LanguageTags.resolve(it) }
        return when {
            id != null -> if (sdk >= 33) null else LanguageTags.platformTag(id, systemRegion)
            else -> LanguageTags.followSystem(current.toLanguageTag())
        }
    }

    /**
     * The activity's resources and the process default (what Compose resources read) in [tagFor]'s language: the choice
     * before Android 13, a corrected system Chinese on every version. Otherwise the context as it is.
     */
    fun wrap(base: Context): Context {
        val chosen = AndroidPrefs.read(base).language
        val current = base.resources.configuration.locales
        if (current.isEmpty) return base
        val tag = tagFor(chosen, current[0], systemRegion = Resources.getSystem().configuration.locales[0].country) ?: return base
        val locales = if (chosen?.let { LanguageTags.resolve(it) } != null) LocaleList.forLanguageTags(tag) else followed(current)
        LocaleList.setDefault(locales)
        val config = Configuration(base.resources.configuration).apply { setLocales(locales) }
        return base.createConfigurationContext(config)
    }
}
