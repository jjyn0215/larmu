package app.larmu.ui

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import app.larmu.ui.contract.LarmuLanguages
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * P5 review M5: Compose MP reads shared UI strings through the context its ContentProvider stores. Before the first
 * unlock only directBootAware providers run, so the merged manifest must mark it (androidApp manifest override), and
 * the strings it reads are APK assets, readable from the device-protected context too.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ComposeResourcesDirectBootTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun composeResourcesProviderRunsBeforeFirstUnlock() {
        val name = ComponentName(context, "org.jetbrains.compose.resources.AndroidContextProvider")
        val info = context.packageManager.getProviderInfo(name, PackageManager.MATCH_DIRECT_BOOT_AWARE or PackageManager.MATCH_DIRECT_BOOT_UNAWARE)
        assertTrue(info.directBootAware, "Compose MP resources provider is not directBootAware: shared strings fail before unlock")
        assertEquals("${context.packageName}.resources.AndroidContextProvider", info.authority)
        assertTrue(!info.exported)
    }

    @Test fun sharedStringsAreApkAssetsReadableBeforeUnlock() {
        val deviceProtected = context.createDeviceProtectedStorageContext()
        // Every offered language's directories (ui-contract/i18n/languages.json); a draft build may have drafts with no keys yet.
        val dirs = LarmuLanguages.offered.filter { it.shipped }.flatMap { it.resourceDirs }
        assertTrue("values" in dirs && "values-ko" in dirs, "$dirs")
        for (dir in dirs) {
            deviceProtected.assets.open("composeResources/app.larmu.ui.resources/$dir/strings.commonMain.cvr").use { assertTrue(it.read() >= 0, dir) }
        }
    }
}
