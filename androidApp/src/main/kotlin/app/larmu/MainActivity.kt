package app.larmu

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.larmu.engine.EngineHost
import app.larmu.engine.ReconcileScheduler
import app.larmu.engine.RingingEntry
import app.larmu.engine.RingingNotifications
import app.larmu.engine.RingingRegistry
import app.larmu.engine.TestRings
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock
import app.larmu.ui.AndroidPlatformPorts
import app.larmu.ui.AndroidPrefs
import app.larmu.ui.AppEntries
import app.larmu.ui.AppLanguage
import app.larmu.ui.app.LarmuApp
import app.larmu.ui.nav.AppEntry
import app.larmu.ui.platform.SystemBarsFollowSky
import app.larmu.ui.platform.enableLarmuEdgeToEdge
import app.larmu.ui.platform.rememberAndroidConnectivity
import app.larmu.ui.platform.rememberAndroidGlassCapability
import app.larmu.ui.platform.rememberSystemReduceMotion
import app.larmu.ui.text.ProvideAppLanguage
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.ThemeMode
import app.larmu.ui.theme.isLight
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine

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

    // 내 데이터 (A8): JSON saved where the user picks (SAF). One save at a time; gone with the process if it dies meanwhile.
    private var pendingSave: Pair<ByteArray, CancellableContinuation<Boolean>>? = null
    private val createJson = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val (bytes, cont) = pendingSave ?: return@registerForActivityResult
        pendingSave = null
        cont.resume(uri != null && runCatching { contentResolver.openOutputStream(uri)!!.use { it.write(bytes) } }.isSuccess)
    }

    private suspend fun saveFile(name: String, @Suppress("UNUSED_PARAMETER") mimeType: String, bytes: ByteArray): Boolean = suspendCancellableCoroutine { cont ->
        pendingSave?.second?.resume(false)
        pendingSave = bytes to cont
        createJson.launch(name)
    }

    // 휴대폰 소리 고르기 (sound-plan 6): the system sound picker; one at a time, cancelled (null) when the process died meanwhile.
    private var pendingPick: CancellableContinuation<Uri?>? = null
    private val soundPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val cont = pendingPick ?: return@registerForActivityResult
        pendingPick = null
        val picked = if (result.resultCode == RESULT_OK) result.data?.let {
            if (Build.VERSION.SDK_INT >= 33) it.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
            else @Suppress("DEPRECATION") it.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
        } else null
        cont.resume(picked)
    }

    private suspend fun pickSound(intent: Intent): Uri? = suspendCancellableCoroutine { cont ->
        pendingPick?.resume(null)
        pendingPick = cont
        runCatching { soundPicker.launch(intent) }.onFailure { pendingPick = null; cont.resume(null) }
    }

    /** Before Android 13, the per-app language (A8) is applied to this activity's context (ANDROID-CONVENTIONS 17). */
    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLanguage.wrap(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AndroidPrefs.syncLanguage(this) // a per-app language set in the system settings (Android 13+)
        if (savedInstanceState == null) entry = AppEntries.read(intent) else AppEntries.forgetLink(intent)
        // While something rings here this screen hands over to the ringing screen: each time it is in front, and for a ring
        // that starts meanwhile — the one way to stop a ring the system shows no notification for (RingingEntry, P0).
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                RingingRegistry.rings.map { rings -> RingingEntry.ringing(rings, Clock.System.now()).map { it.request.cycleId } }
                    .distinctUntilChanged()
                    .collect { cycles -> if (cycles.isNotEmpty()) RingingEntry.open(this@MainActivity, "MAIN", cycles.size) }
            }
        }
        enableLarmuEdgeToEdge()
        setContent {
            val glass = rememberAndroidGlassCapability()
            val connectivity = rememberAndroidConnectivity()
            val ports = remember(glass, connectivity) {
                AndroidPlatformPorts(this, glass, connectivity, askNotifications = { notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS) },
                    saveFile = ::saveFile, pickSound = ::pickSound)
            }
            // Back online: what the account has queued (offs first) goes now, those waiting out a backoff too (I1 review 4), then
            // the sync (I3-4), and the FCM address if the server lacks it (I2 review Low 4).
            LaunchedEffect(connectivity) {
                connectivity.online.collect { online -> if (online) app.larmu.net.AndroidNetwork.get(this@MainActivity).let { it.sync(); it.push.start() } }
            }
            // ANDROID-CONVENTIONS 16: a dark system theme starts as 항상 어둡게; 계정·설정's theme overrides it (A8, in LarmuApp).
            val mode = if (isSystemInDarkTheme()) ThemeMode.ALWAYS_DARK else ThemeMode.FOLLOW_SKY
            // A language change switches the strings here, in place (AppLanguage: recreating showed black frames); the
            // process default is already the new one (onConfigurationChanged, or AndroidPrefs before Android 13).
            val language = ports.settings.prefs.collectAsState().value.language
            val shown = AppLanguage.shown(LocalConfiguration.current, language)
            ProvideAppLanguage(shown.toLanguageTag(), AppLanguage.direction(shown)) {
                // A zone or clock change shows at once (DI-06), not at the next minute.
                val timeChanges = remember { app.larmu.ui.TimeChanges.flow(this) }
                LarmuApp(ports, mode, rememberSystemReduceMotion(), timeChanges = timeChanges, entry = entry, onEntry = { id -> if (entry?.id == id) entry = null }) {
                    SystemBarsFollowSky(this, LocalAppColors.current.isLight)
                }
            }
        }
    }

    /**
     * The manifest's `configChanges="locale|layoutDirection|screenLayout"` (what a per-app language change reports): a
     * language change reaches the composition (LocalConfiguration) instead of recreating this activity. One picked in the
     * system's per-app settings shows in 계정·설정 too.
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        AppLanguage.followConfiguration(this, newConfig) // before the composition reads the change
        super.onConfigurationChanged(newConfig)
        AndroidPrefs.syncLanguage(this)
        RingingNotifications.ensureChannels(this) // the channels' names in the language now shown
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        AppEntries.read(intent)?.let { entry = it }
    }

    override fun onResume() {
        super.onResume()
        EngineHost.get(this).submit { TestRings.deleteAnswered(this, it); it.reconcileAll("FOREGROUND"); ReconcileScheduler.ensure(this) }
        // Back in the app: what the account still has queued (offs first) goes now, those waiting out a backoff too, then the sync (I3-4).
        app.larmu.net.AndroidNetwork.get(this).let { it.sync(); it.push.start() } // and the FCM address, if the server lacks it
    }
}
