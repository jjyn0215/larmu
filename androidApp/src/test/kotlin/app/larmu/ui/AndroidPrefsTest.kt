package app.larmu.ui

import android.app.Application
import android.content.ContentProvider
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
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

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
        assertEquals("zh-Hant-HK", AppLanguage.tagFor("zh-Hant", tag("en-US"), sdk = 30, systemRegion = "HK"))
        for (system in listOf("ko-KR", "en-US", "ja-JP", "zh-Hans-HK", "zh-Hant-US", "zh")) {
            val shipsZh = "zh-Hans" in app.larmu.ui.contract.LarmuLanguages.ids
            val expected = if (!shipsZh) null else app.larmu.ui.text.LanguageTags.followSystem(system)
            assertEquals(expected, AppLanguage.tagFor(null, tag(system), sdk = 30), system)
            assertEquals(expected, AppLanguage.tagFor(null, tag(system), sdk = 35), system)
        }
        assertEquals(null, AppLanguage.tagFor(null, tag("ko-KR")), "ko as the system has it")
    }
}
