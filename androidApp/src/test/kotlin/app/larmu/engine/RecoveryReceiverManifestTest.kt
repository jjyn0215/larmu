package app.larmu.engine

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.*

class RecoveryReceiverManifestTest {
    private val androidNs = "http://schemas.android.com/apk/res/android"

    @Test fun manifestFilterMatchesReconcileActions() {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val document = factory.newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val receivers = document.getElementsByTagName("receiver")
        val recovery = (0 until receivers.length).map { receivers.item(it) as org.w3c.dom.Element }
            .single { it.getAttributeNS(androidNs, "name") == ".engine.RecoveryReceiver" }
        assertEquals("false", recovery.getAttributeNS(androidNs, "exported"))
        val actions = recovery.getElementsByTagName("action").let { list ->
            (0 until list.length).map { (list.item(it) as org.w3c.dom.Element).getAttributeNS(androidNs, "name") }.toSet()
        }
        assertEquals(RecoveryReceiver.RECONCILE_ACTIONS, actions)
        assertTrue("android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED" in actions)
    }
}
