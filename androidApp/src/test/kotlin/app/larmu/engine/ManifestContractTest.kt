package app.larmu.engine

import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** PRD 6.3.5/6.3.7/5.2 component contract, checked on the source manifest (release has no debug components). */
class ManifestContractTest {
    private val ns = "http://schemas.android.com/apk/res/android"
    private val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))

    private fun component(tag: String, name: String): Element {
        val list = doc.getElementsByTagName(tag)
        return (0 until list.length).map { list.item(it) as Element }.single { it.getAttributeNS(ns, "name") == name }
    }

    private fun Element.attr(name: String) = getAttributeNS(ns, name)

    @Test fun ringingActivityIsSeparateLockScreenTask() {
        val activity = component("activity", ".engine.AlarmActivity")
        assertEquals("false", activity.attr("exported"))
        assertEquals("true", activity.attr("directBootAware"))
        assertEquals("true", activity.attr("showWhenLocked"))
        assertEquals("true", activity.attr("turnScreenOn"))
        assertEquals("true", activity.attr("excludeFromRecents"))
        assertEquals("app.larmu.ringing", activity.attr("taskAffinity"))
        // targetSdk 36+ never calls onBackPressed/KEYCODE_BACK: Back is only consumed through the predictive back callback,
        // opted in app-wide so API33~35 take the same path. An activity-level "false" would bring the legacy path back.
        val application = doc.getElementsByTagName("application").item(0) as Element
        assertEquals("true", application.attr("enableOnBackInvokedCallback"))
        assertEquals("", activity.attr("enableOnBackInvokedCallback"))
    }

    @Test fun engineComponentsRunBeforeFirstUnlockAndStayPrivate() {
        listOf("receiver" to ".engine.AlarmReceiver", "receiver" to ".engine.AlarmActionReceiver", "receiver" to ".engine.RecoveryReceiver",
            "service" to ".engine.AlarmRingingService").forEach { (tag, name) ->
            val element = component(tag, name)
            assertEquals("true", element.attr("directBootAware"), name)
            assertEquals("false", element.attr("exported"), name)
        }
        assertEquals("systemExempted|mediaPlayback", component("service", ".engine.AlarmRingingService").attr("foregroundServiceType"))
    }

    @Test fun sharedUiStringsWorkBeforeFirstUnlock() {
        // Compose MP resources (shared UI strings) need their provider in Direct Boot (P5 review M5); merged over the library's.
        val provider = component("provider", "org.jetbrains.compose.resources.AndroidContextProvider")
        assertEquals("true", provider.attr("directBootAware"))
        assertEquals("merge", provider.getAttributeNS("http://schemas.android.com/tools", "node"))
    }

    @Test fun permissionsFollowThePlayDecision() {
        val permissions = doc.getElementsByTagName("uses-permission").let { list -> (0 until list.length).map { list.item(it) as Element } }
        val byName = permissions.associateBy { it.attr("name") }
        assertEquals("32", byName.getValue("android.permission.SCHEDULE_EXACT_ALARM").attr("maxSdkVersion"))
        assertTrue("android.permission.USE_EXACT_ALARM" in byName)
        assertTrue("android.permission.FOREGROUND_SERVICE_SYSTEM_EXEMPTED" in byName)
        // PRD 5.2: no direct battery-optimization exemption request, no overlay/contacts/location/mic.
        listOf("REQUEST_IGNORE_BATTERY_OPTIMIZATIONS", "SYSTEM_ALERT_WINDOW", "READ_CONTACTS", "ACCESS_FINE_LOCATION", "RECORD_AUDIO")
            .forEach { assertTrue("android.permission.$it" !in byName, it) }
    }

    @Test fun workManagerIsNotInitializedByTheStartupProvider() {
        val metas = doc.getElementsByTagName("meta-data").let { list -> (0 until list.length).map { list.item(it) as Element } }
        val work = metas.single { it.attr("name") == "androidx.work.WorkManagerInitializer" }
        assertEquals("remove", work.getAttributeNS("http://schemas.android.com/tools", "node"))
    }
}
