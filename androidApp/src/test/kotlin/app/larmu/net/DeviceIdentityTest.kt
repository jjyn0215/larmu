package app.larmu.net

import android.app.Application
import android.os.Build
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 2026-12-02 devices cleanup: this phone's name is the one its settings show (else the model code), within the server's G3 rule
 * so a sign-in is never refused for it; the install key is the same for this app on this phone and nothing else.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DeviceIdentityTest {
    private val context: Application = ApplicationProvider.getApplicationContext()

    @Test fun thePhonesOwnNameFirstThenTheModel() {
        Settings.Global.putString(context.contentResolver, Settings.Global.DEVICE_NAME, "Galaxy S24+")
        assertEquals("Galaxy S24+", DeviceIdentity.name(context))
        Settings.Global.putString(context.contentResolver, Settings.Global.DEVICE_NAME, " ​ ")
        assertEquals(DeviceIdentity.clean(Build.MODEL), DeviceIdentity.name(context), "nothing usable: the model code")
        assertEquals("SM-S926N", DeviceIdentity.pick(null, "SM-S926N"))
        assertEquals("지윤의 S24+", DeviceIdentity.pick("지윤의 S24+", "SM-S926N"))
        assertNull(DeviceIdentity.pick("\u0007", " "))
    }

    @Test fun namesAreCleanedToTheServersRule() {
        assertEquals("Galaxy S24+", DeviceIdentity.clean("  Galaxy​  S24+\n "), "zero-width dropped, spaces one, trimmed")
        assertEquals("abcdef", DeviceIdentity.clean("abc‮def"), "no bidi override")
        assertEquals("a b", DeviceIdentity.clean("a b"), "a line separator is white space")
        assertNull(DeviceIdentity.clean("\u0000\t"))
        val long = "😀".repeat(41)
        val cut = DeviceIdentity.clean(long)!!
        assertEquals(40, cut.codePointCount(0, cut.length), "40 code points, never half a surrogate pair")
        assertTrue(cut.codePoints().allMatch { Character.getType(it) != Character.SURROGATE.toInt() })
        assertEquals("x".repeat(39), DeviceIdentity.clean("x".repeat(39) + " y"), "cut, then no trailing space")
    }

    @Test fun theInstallKeyIsADigestOfThisAppOnThisPhone() {
        val key = DeviceIdentity.keyOf("app.larmu", "5d3c0a9b12ef4567")!!
        assertTrue(Regex("[0-9a-f]{64}").matches(key))
        assertTrue("5d3c0a9b12ef4567" !in key)
        assertEquals(key, DeviceIdentity.keyOf("app.larmu", " 5d3c0a9b12ef4567 "), "the same app on the same phone: the same key")
        assertNotEquals(key, DeviceIdentity.keyOf("app.larmu.debug", "5d3c0a9b12ef4567"), "a debug build is another installation")
        assertNotEquals(key, DeviceIdentity.keyOf("app.larmu", "5d3c0a9b12ef4568"))
        assertNull(DeviceIdentity.keyOf("app.larmu", null)); assertNull(DeviceIdentity.keyOf("app.larmu", " "))
        assertNull(DeviceIdentity.keyOf("app.larmu", "9774d56d682e549c"), "the old shared value is no key")
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ANDROID_ID, "0123456789abcdef")
        assertEquals(DeviceIdentity.keyOf(context.packageName, "0123456789abcdef"), assertNotNull(DeviceIdentity.installKey(context)))
    }
}
