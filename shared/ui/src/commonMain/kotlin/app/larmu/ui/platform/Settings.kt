package app.larmu.ui.platform

import app.larmu.ui.contract.LarmuLanguages
import app.larmu.ui.theme.ThemeMode
import kotlinx.datetime.DayOfWeek

/**
 * What the user sets in 계정·설정 (A8, design `settings`). Null fields follow the system: [language] the system language
 * (or the app's per-app language set elsewhere), [h24] the system 12/24 setting, [weekStart] the region's first day,
 * [theme] the system theme (ANDROID-CONVENTIONS 16: a dark system theme starts as 항상 어둡게), [defaultZone] this
 * device's zone for new alarms. None of them changes when an alarm rings (`set.langNote`).
 */
data class AppPrefs(
    val language: String? = null,
    val h24: Boolean? = null,
    val weekStart: DayOfWeek? = null,
    val theme: ThemeMode? = null,
    val defaultZone: String? = null,
    val volumeKeys: VolumeKeyAction = VolumeKeyAction.NONE,
) {
    companion object {
        /**
         * The app's languages (ui-contract/i18n/languages.json, shipped ones — drafts only in a -Plarmu.i18n.drafts build);
         * anything else shows in English (`lang.note`). [language] holds one of these IDs, or null.
         */
        val LANGUAGES: List<String> get() = LarmuLanguages.ids
    }
}

/**
 * The volume keys while an alarm rings (user decision 2026-10-24): nothing by default — a press in a pocket must not stop an
 * alarm — or snooze, or dismiss, as the ringing screen's own buttons do. Read before the first unlock too (DE storage).
 */
enum class VolumeKeyAction { NONE, SNOOZE, DISMISS }
