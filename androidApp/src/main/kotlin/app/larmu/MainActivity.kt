package app.larmu

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.larmu.engine.EngineHost
import app.larmu.engine.ReconcileScheduler
import app.larmu.ui.AndroidPlatformPorts
import app.larmu.ui.AppEntries
import app.larmu.ui.app.LarmuApp
import app.larmu.ui.nav.AppEntry
import app.larmu.ui.platform.SystemBarsFollowSky
import app.larmu.ui.platform.enableLarmuEdgeToEdge
import app.larmu.ui.platform.rememberAndroidConnectivity
import app.larmu.ui.platform.rememberAndroidGlassCapability
import app.larmu.ui.platform.rememberSystemReduceMotion
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.ThemeMode
import app.larmu.ui.theme.isLight

/**
 * The app's screens (M4, shared `:shared:ui` LarmuApp) on Android: edge-to-edge under a sky that sets the bar icons,
 * platform ports around the engine. Foreground = a reconcile point (PRD 6.3.6). Back at the 오늘 root is the
 * system's (back to home); everything else is the shared navigation's predictive back.
 *
 * Ways in from outside (O9): singleTop, so a notification or the ringing screen reaches the running activity through
 * [onNewIntent] instead of stacking a second one; its intent becomes an [AppEntry] the shell applies once over the
 * restored stack. A recreated activity (configuration change, or restored after process death) does not read its intent
 * again: that one was applied before, and a new one arrives through [onNewIntent].
 */
class MainActivity : ComponentActivity() {
    private var entry by mutableStateOf<AppEntry?>(null)

    // The answer needs no handling: the activity resumes after the prompt and the shell reads readiness again (A1 review L3).
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) entry = AppEntries.read(intent) else AppEntries.forgetLink(intent)
        enableLarmuEdgeToEdge()
        setContent {
            val glass = rememberAndroidGlassCapability()
            val connectivity = rememberAndroidConnectivity()
            val ports = remember(glass, connectivity) {
                AndroidPlatformPorts(this, glass, connectivity, askNotifications = { notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS) })
            }
            // ANDROID-CONVENTIONS 16: a dark system theme starts as 항상 어둡게 (the setting itself is A8).
            val mode = if (isSystemInDarkTheme()) ThemeMode.ALWAYS_DARK else ThemeMode.FOLLOW_SKY
            LarmuApp(ports, mode, rememberSystemReduceMotion(), entry = entry, onEntry = { id -> if (entry?.id == id) entry = null }) {
                SystemBarsFollowSky(this, LocalAppColors.current.isLight)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        AppEntries.read(intent)?.let { entry = it }
    }

    override fun onResume() {
        super.onResume()
        EngineHost.get(this).submit { it.reconcileAll("FOREGROUND"); ReconcileScheduler.ensure(this) }
    }
}
