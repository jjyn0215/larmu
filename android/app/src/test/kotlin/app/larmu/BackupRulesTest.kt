package app.larmu

import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.util.Properties
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser

/**
 * Nothing of this app leaves the phone in a backup or a device-to-device transfer (ADR 0043 decision 2): the merged manifest
 * names the rules, and the rules leave out every domain in both of Android 12's sections and in the older format.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class BackupRulesTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun theMergedManifestTurnsBackupOffAndNamesTheRules() {
        assertEquals("allowBackup", 0, context.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
        // The merged manifest AGP hands Robolectric (every library's manifest in it): none overrides the rules.
        val config = Properties().apply {
            (ClassLoader.getSystemResourceAsStream(CONFIG) ?: javaClass.classLoader!!.getResourceAsStream(CONFIG))!!.use(::load)
        }
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val merged = factory.newDocumentBuilder().parse(File(config.getProperty("android_merged_manifest")))
        val application = merged.getElementsByTagName("application").item(0) as org.w3c.dom.Element
        fun attribute(name: String) = application.getAttributeNS(ANDROID, name)
        assertEquals("false", attribute("allowBackup"))
        assertEquals("@xml/data_extraction_rules", attribute("dataExtractionRules"))
        assertEquals("@xml/backup_rules", attribute("fullBackupContent"))
    }

    @Test
    fun androidTwelvesRulesLeaveEverythingOutOfBothCloudBackupAndDeviceTransfer() {
        val sections = excludes(R.xml.data_extraction_rules)
        assertEquals(setOf("cloud-backup", "device-transfer"), sections.keys)
        sections.forEach { (section, excluded) -> assertEquals(section, DOMAINS, excluded) }
    }

    @Test
    fun theOlderRulesLeaveEverythingOutToo() {
        assertEquals(mapOf("full-backup-content" to DOMAINS), excludes(R.xml.backup_rules))
    }

    /** Each section's excluded domains (each with the whole domain, path "."); an include anywhere fails. */
    private fun excludes(rules: Int): Map<String, Set<String>> {
        val parser = context.resources.getXml(rules)
        val out = mutableMapOf<String, MutableSet<String>>()
        var section: String? = null
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType != XmlPullParser.START_TAG) continue
            when (parser.name) {
                "data-extraction-rules" -> Unit
                "cloud-backup", "device-transfer", "full-backup-content" -> section = parser.name.also { out[it] = mutableSetOf() }
                "exclude" -> {
                    assertEquals(".", parser.getAttributeValue(null, "path"))
                    out.getValue(section!!) += parser.getAttributeValue(null, "domain")
                }
                else -> assertFalse("unexpected <${parser.name}>", true)
            }
        }
        return out
    }

    private companion object {
        const val ANDROID = "http://schemas.android.com/apk/res/android"
        const val CONFIG = "com/android/tools/test_config.properties"
        val DOMAINS = setOf(
            "root", "file", "database", "sharedpref", "external",
            "device_root", "device_file", "device_database", "device_sharedpref",
        )
    }
}
