package app.larmu

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.remember
import app.larmu.engine.EngineHost
import app.larmu.engine.ReconcileScheduler
import app.larmu.ui.AndroidPlatformPorts
import app.larmu.ui.app.LarmuApp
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
 */
class MainActivity : ComponentActivity() {
    private var ports: AndroidPlatformPorts? = null
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ports?.androidPermissions?.onResume() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableLarmuEdgeToEdge()
        setContent {
            val glass = rememberAndroidGlassCapability()
            val connectivity = rememberAndroidConnectivity()
            val ports = remember(glass, connectivity) {
                AndroidPlatformPorts(this, glass, connectivity, askNotifications = { notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS) })
                    .also { this.ports = it }
            }
            // ANDROID-CONVENTIONS 16: a dark system theme starts as 항상 어둡게 (the setting itself is A8).
            val mode = if (isSystemInDarkTheme()) ThemeMode.ALWAYS_DARK else ThemeMode.FOLLOW_SKY
            LarmuApp(ports, mode, rememberSystemReduceMotion()) {
                SystemBarsFollowSky(this, LocalAppColors.current.isLight)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        EngineHost.get(this).submit { it.reconcileAll("FOREGROUND"); ReconcileScheduler.ensure(this) }
        ports?.androidPermissions?.onResume()
    }
}
