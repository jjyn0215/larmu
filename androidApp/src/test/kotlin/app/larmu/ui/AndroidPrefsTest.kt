package app.larmu.ui

import android.app.Application
import android.content.ComponentName
import android.content.ContentProvider
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.LocaleList
import android.os.Looper
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import app.larmu.engine.AlarmActivity
import app.larmu.engine.AndroidEngineLog
import app.larmu.engine.EngineHost
import app.larmu.engine.RingRequest
import app.larmu.engine.RingingMode
import app.larmu.engine.RingingRegistry
import app.larmu.ui.platform.VolumeKeyAction
import app.larmu.ui.theme.ThemeMode
import kotlinx.datetime.Clock
import kotlinx.coroutines.launch
import kotlinx.datetime.DayOfWeek
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import java.util.Locale

/** A8 on Android: 계정·설정 values kept in device-protected storage, and the volume keys on the ringing screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidPrefsTest {
    private val context: Application = ApplicationProvider.getApplicationContext()

    @Before fun resources() {
        android.provider.Settings.Global.putFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        @Suppress("UNCHECKED_CAST")
        val provider = Class.forName("org.jetbrains.compose.resources.AndroidContextProvider") as Class<ContentProvider>
        Robolectric.setupContentProvider(provider, "${context.packageName}.resources.AndroidContextProvider")
    }

    @After fun reset() {
        RingingRegistry.remove("occ-1")
        EngineHost.resetForTest(); AndroidPrefs.resetForTest(); AndroidAlarmsPort.resetForTest(); AndroidAppSettings.resetForTest()
        android.provider.Settings.Global.putFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }

    @Test fun theChoicesSurviveAndLiveInDeviceProtectedStorage() {
        assertEquals(VolumeKeyAction.NONE, AndroidPrefs.read(context).volumeKeys, "nothing by default")
        AndroidPrefs.update(context) { it.copy(h24 = false, weekStart = DayOfWeek.MONDAY, theme = ThemeMode.ALWAYS_DARK, defaultZone = "Asia/Seoul", volumeKeys = VolumeKeyAction.DISMISS) }
        AndroidPrefs.resetForTest() // a new process
        val read = AndroidPrefs.read(context)
        assertEquals(listOf(false, DayOfWeek.MONDAY, ThemeMode.ALWAYS_DARK, "Asia/Seoul", VolumeKeyAction.DISMISS),
            listOf(read.h24, read.weekStart, read.theme, read.defaultZone, read.volumeKeys))
        val de = context.createDeviceProtectedStorageContext().getSharedPreferences("larmu.prefs", 0)
        assertEquals("DISMISS", de.getString("volumeKeys", null), "readable before the first unlock")
    }

    private fun ring() {
        val now = Clock.System.now()
        RingingRegistry.put(RingingRegistry.ActiveRing(RingRequest("occ-1", "alarm-1", "cycle-1", now, now, now + 10.minutes, RingingMode.SOUND, 5, true,
            false, false, null, false), limited = false))
    }

    private fun press(activity: AlarmActivity): Boolean {
        val down = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_DOWN)
        return activity.onKeyDown(KeyEvent.KEYCODE_VOLUME_DOWN, down)
    }

    private fun volumeLogs() = ShadowLog.getLogsForTag(AndroidEngineLog.TAG).map { it.msg }.filter { "ALARM_UI_VOLUME_KEY" in it }

    @Test fun theVolumeKeysDoNothingUnlessSetThenSnoozeOrDismissOnce() {
        ring()
        val controller = Robolectric.buildActivity(AlarmActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        val activity = controller.get()
        assertFalse(press(activity), "nothing set: the system's volume")
        assertTrue(volumeLogs().isEmpty())
        AndroidPrefs.update(context) { it.copy(volumeKeys = VolumeKeyAction.DISMISS) }
        assertTrue(press(activity), "taken by the ringing screen")
        val repeat = KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_DOWN, 1)
        assertTrue(activity.onKeyDown(KeyEvent.KEYCODE_VOLUME_DOWN, repeat), "a held key is still taken")
        assertEquals(1, volumeLogs().size, "one press, one action")
        assertTrue("DISMISS" in volumeLogs().single())
        controller.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()
    }

    /**
     * A8 review M2: quick presses before the first one is handled act once — not on the next ring right after — and the key's
     * release is taken too (no system volume panel) while the keys are set to act.
     */
    @Test fun quickPressesActOnceAndTheReleaseIsTakenToo() {
        ring()
        AndroidPrefs.update(context) { it.copy(volumeKeys = VolumeKeyAction.SNOOZE) }
        val controller = Robolectric.buildActivity(AlarmActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        val activity = controller.get()
        repeat(3) { assertTrue(press(activity)) }
        assertEquals(1, volumeLogs().size, "three quick presses, one snooze")
        assertTrue(activity.onKeyUp(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_VOLUME_DOWN)), "the release too")
        AndroidPrefs.update(context) { it.copy(volumeKeys = VolumeKeyAction.NONE) }
        assertFalse(activity.onKeyUp(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_VOLUME_DOWN)), "nothing set: the system's")
        controller.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** A8 review L3 (Android 13+): a language picked in the system's per-app settings is what 계정·설정 shows when the app comes back. */
    @Test fun theSystemsPerAppLanguageIsReadAgainWhenTheAppComesBack() {
        assertEquals(null, AndroidPrefs.read(context).language, "read once: following the system")
        context.getSystemService(android.app.LocaleManager::class.java).applicationLocales = android.os.LocaleList.forLanguageTags("en")
        val controller = Robolectric.buildActivity(app.larmu.MainActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("en", AndroidPrefs.read(context).language, "the system's choice, not the one read before")
        controller.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()
        context.getSystemService(android.app.LocaleManager::class.java).applicationLocales = android.os.LocaleList.getEmptyLocaleList()
    }

    /**
     * i18n S1 (docs/i18n-plan.md 2.3): the system's per-app language list is the shipped languages as the app applies them
     * (Chinese with a region, Compose resources have no script), and a per-app tag with a region reads as the app's ID.
     */
    @Test fun perAppLanguagesAreTheShippedOnesAsApplied() {
        val listed = mutableListOf<String>()
        context.resources.getXml(app.larmu.R.xml.locales_config).use { p ->
            while (p.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                if (p.eventType == org.xmlpull.v1.XmlPullParser.START_TAG && p.name == "locale") listed += p.getAttributeValue("http://schemas.android.com/apk/res/android", "name")
            }
        }
        val shipped = app.larmu.ui.contract.LarmuLanguages.all.filter { it.shipped }
        assertEquals(shipped.map { app.larmu.ui.text.LanguageTags.platformTag(it.id, "") }.sorted(), listed.sorted())
        val locales = context.getSystemService(android.app.LocaleManager::class.java)
        locales.applicationLocales = android.os.LocaleList.forLanguageTags("ko-KR")
        assertEquals("ko", AppLanguage.system(context), "the whole tag, resolved")
        AppLanguage.set(context, "en")
        assertEquals("en", locales.applicationLocales.toLanguageTags())
        locales.applicationLocales = android.os.LocaleList.getEmptyLocaleList()
        assertEquals(null, AppLanguage.system(context))
    }

    /**
     * What an activity applies (review 2026-12-02): a choice before 13 as its platform tag; following the system, Chinese
     * corrected to its script's directory region once zh ships (S1: zh is a draft, so nothing), everything else untouched.
     */
    @Test fun activitiesApplyTheChoiceOrACorrectedSystemChinese() {
        val tag = { s: String -> java.util.Locale.forLanguageTag(s) }
        assertEquals("ko", AppLanguage.tagFor("ko", tag("en-US"), sdk = 30))
        assertEquals(null, AppLanguage.tagFor("ko", tag("en-US"), sdk = 33), "13+: the system applies the per-app language")
        val shipsZh = "zh-Hans" in app.larmu.ui.contract.LarmuLanguages.ids
        assertEquals(if (shipsZh) "zh-Hant-HK" else null, AppLanguage.tagFor("zh-Hant", tag("en-US"), sdk = 30, systemRegion = "HK"), "a choice not offered follows the system")
        for (system in listOf("ko-KR", "en-US", "ja-JP", "zh-Hans-HK", "zh-Hant-US", "zh")) {
            val expected = if (!shipsZh) null else app.larmu.ui.text.LanguageTags.followSystem(system)
            assertEquals(expected, AppLanguage.tagFor(null, tag(system), sdk = 30), system)
            assertEquals(expected, AppLanguage.tagFor(null, tag(system), sdk = 35), system)
        }
        assertEquals(null, AppLanguage.tagFor(null, tag("ko-KR")), "ko as the system has it")
    }

    /**
     * i18n S1 × lang-flicker: set takes app language IDs only — a blank or unknown tag follows the system instead of giving the
     * platform an empty list (LocaleList.setDefault throws on one); following the system keeps the list, Chinese corrected.
     */
    @Test fun setNormalizesAndFollowingKeepsTheSystemList() {
        val defaults = LocaleList.getDefault()
        try {
            for (bad in listOf("", " ", "xx-YY", "zh")) {
                AppLanguage.set(context, bad) // 13+ (sdk 35 here): no per-app language
                assertTrue(context.getSystemService(android.app.LocaleManager::class.java).applicationLocales.isEmpty, "'$bad'")
            }
            val list = LocaleList.forLanguageTags("ko-KR,en-US")
            assertSame(list, AppLanguage.followed(list), "nothing to correct: the same list")
            val zh = LocaleList.forLanguageTags("zh-Hans-HK,zh-Hans-CN,en-US")
            val shipsZh = "zh-Hans" in app.larmu.ui.contract.LarmuLanguages.ids
            assertEquals(if (shipsZh) "zh-Hans-CN,en-US" else "zh-Hans-HK,zh-Hans-CN,en-US", AppLanguage.followed(zh).toLanguageTags(), "no duplicate after the correction")
            assertEquals(LocaleList.getEmptyLocaleList(), AppLanguage.followed(LocaleList.getEmptyLocaleList()))
            val config = Configuration().apply { setLocales(LocaleList.forLanguageTags("ko-KR")) }
            assertEquals(Locale.forLanguageTag("ko-KR"), AppLanguage.shown(config, "xx"), "an unknown stored tag shows the configuration's")
        } finally {
            LocaleList.setDefault(defaults)
        }
    }

    /**
     * lang-flicker (Android 13+): a language change is not a new MainActivity — the recreated one's window showed black
     * frames before it drew. It takes the change itself (locale with its layout direction and screen layout, as reported),
     * keeps running, and a per-app language picked in the system's settings meanwhile reaches 계정·설정.
     */
    @Test fun aLanguageChangeKeepsMainActivity() {
        val defaults = LocaleList.getDefault()
        try { languageChangeKeepsMainActivity() } finally { LocaleList.setDefault(defaults) }
    }

    private fun languageChangeKeepsMainActivity() {
        val controller = Robolectric.buildActivity(app.larmu.MainActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        val activity = controller.get()
        val both = ActivityInfo.CONFIG_LOCALE or ActivityInfo.CONFIG_LAYOUT_DIRECTION
        // What a per-app language change reports on a device (redroid 15, wm_relaunch_resume_activity: 0x2104).
        val reported = both or ActivityInfo.CONFIG_SCREEN_LAYOUT
        val handled = activity.packageManager.getActivityInfo(ComponentName(activity, app.larmu.MainActivity::class.java), 0).configChanges
        assertEquals(reported, handled and reported, "MainActivity handles a language change")
        val others = ActivityInfo.CONFIG_FONT_SCALE or ActivityInfo.CONFIG_DENSITY or ActivityInfo.CONFIG_UI_MODE or ActivityInfo.CONFIG_SCREEN_SIZE or
            ActivityInfo.CONFIG_SMALLEST_SCREEN_SIZE or ActivityInfo.CONFIG_ORIENTATION
        assertEquals(0, handled and others, "nothing else: font scale, density, dark mode and size changes still recreate it")
        val korean = LocaleList.forLanguageTags("ko")
        val before = activity.resources.configuration
        assertEquals(both, before.diff(Configuration(before).apply { setLocales(korean) }) and both, "a locale change flags both")
        context.getSystemService(android.app.LocaleManager::class.java).applicationLocales = korean
        controller.configurationChange(Configuration(activity.resources.configuration).apply { setLocales(korean) })
        shadowOf(Looper.getMainLooper()).idle()
        assertSame(activity, controller.get(), "the same activity, not a recreated one")
        assertFalse(activity.isFinishing)
        assertEquals("ko", activity.resources.configuration.locales[0].language)
        assertEquals("ko", Locale.getDefault().language, "the process default before the screens compose again")
        assertEquals("ko", AndroidPrefs.read(context).language, "the system's per-app language shows in 계정·설정")
        assertEquals("ko", AppLanguage.shown(activity.resources.configuration, AndroidPrefs.read(context).language).language)
        controller.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()
        context.getSystemService(android.app.LocaleManager::class.java).applicationLocales = android.os.LocaleList.getEmptyLocaleList()
    }

    /**
     * lang-flicker (before Android 13, no system per-app language): picking one sets the process default before the screens
     * see it (dates and names read it in the same pass), and the screens show the stored choice over the configuration the
     * activity was made with; nothing is recreated.
     */
    @Config(sdk = [30])
    @Test fun beforeAndroid13ALanguageChangeSetsTheDefaultFirst() {
        val default = Locale.getDefault()
        try {
            Locale.setDefault(Locale.KOREAN)
            val seen = mutableListOf<String>()
            val job = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined).launch {
                AndroidPrefs.flow(context).collect { seen += "${it.language}/${Locale.getDefault().language}" }
            }
            AndroidPrefs.update(context) { it.copy(language = "en") }
            job.cancel()
            assertEquals(listOf("null/ko", "en/en"), seen, "the default is English when the new value is seen")
            val made = Configuration().apply { setLocales(LocaleList.forLanguageTags("ko")) }
            assertEquals("en", AppLanguage.shown(made, AndroidPrefs.read(context).language).language, "the choice over the activity's configuration")
            assertEquals("ko", AppLanguage.shown(made, null).language, "none: the configuration's")
            AndroidPrefs.update(context) { it.copy(language = "ko") }
            assertEquals("ko", Locale.getDefault().language)
        } finally {
            LocaleList.setDefault(LocaleList(default))
        }
    }

    /**
     * lang-flicker review H1 (before Android 13): with a language chosen here, a new system language reaches MainActivity as a
     * configuration change it takes itself, and the framework puts the system's language back as the default first — the
     * choice is set again, so the strings and the dates stay in it; nothing is recreated. Without a choice it follows.
     */
    @Config(sdk = [30])
    @Test fun beforeAndroid13ANewSystemLanguageKeepsTheChoice() {
        val defaults = LocaleList.getDefault()
        try {
            AndroidPrefs.update(context) { it.copy(language = "en") }
            val controller = Robolectric.buildActivity(app.larmu.MainActivity::class.java).setup()
            shadowOf(Looper.getMainLooper()).idle()
            val activity = controller.get()
            val korean = LocaleList.forLanguageTags("ko-KR")
            LocaleList.setDefault(korean) // what the framework does with a new system language
            controller.configurationChange(Configuration(activity.resources.configuration).apply { setLocales(korean) })
            shadowOf(Looper.getMainLooper()).idle()
            assertSame(activity, controller.get(), "the same activity, not a recreated one")
            assertEquals("en", AndroidPrefs.read(context).language, "the choice is kept")
            assertEquals("en", LocaleList.getDefault()[0].language, "and is the default again")
            assertEquals("en", AppLanguage.shown(activity.resources.configuration, AndroidPrefs.read(context).language).language)

            AndroidPrefs.update(context) { it.copy(language = null) } // none: the system's
            LocaleList.setDefault(korean)
            controller.configurationChange(Configuration(activity.resources.configuration).apply { setLocales(LocaleList.forLanguageTags("en-US")) })
            shadowOf(Looper.getMainLooper()).idle()
            assertSame(activity, controller.get())
            assertEquals("en", LocaleList.getDefault()[0].language, "follows the configuration")
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        } finally {
            LocaleList.setDefault(defaults)
        }
    }

    /** lang-flicker review L4: an empty configuration locale list falls back to the default; directions follow the script. */
    @Test fun theShownLanguageHasAFallbackAndADirection() {
        val empty = Configuration().apply { setLocales(LocaleList.getEmptyLocaleList()) }
        assertEquals(Locale.getDefault(), AppLanguage.shown(empty, null))
        assertEquals(androidx.compose.ui.unit.LayoutDirection.Rtl, AppLanguage.direction(Locale.forLanguageTag("ar")))
        assertEquals(androidx.compose.ui.unit.LayoutDirection.Ltr, AppLanguage.direction(Locale.KOREAN))
    }
}
