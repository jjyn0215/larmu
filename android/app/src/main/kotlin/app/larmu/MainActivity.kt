package app.larmu

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.larmu.core.alarm.AlarmEngine
import app.larmu.core.alarm.EngineLog
import app.larmu.core.alarm.PeriodicReconciles
import app.larmu.core.alarm.di.AlarmScope
import app.larmu.core.alarm.ring.ActiveRings
import app.larmu.core.alarm.ring.RingScreen
import app.larmu.core.data.account.AccountRepository
import app.larmu.core.data.sync.AccountSync
import app.larmu.core.data.sync.SyncResult
import app.larmu.core.designsystem.theme.LarmuTheme
import app.larmu.navigation.LarmuNavHost
import dagger.Lazy
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The launcher Activity; its name is the old app's (`app.larmu.MainActivity`), which home screen shortcuts point to. While
 * something rings it hands over to the ringing screen whenever it is in front (PRD 6.3.5 앱 활성 시 내부 전환): opening the app
 * is always a way to answer a ring, whatever the notification settings let through. An Activity in front may start another;
 * nothing starts the ringing screen from the background.
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var engine: Lazy<AlarmEngine>
    @Inject @AlarmScope lateinit var scope: CoroutineScope
    @Inject lateinit var rings: ActiveRings
    @Inject lateinit var log: EngineLog
    @Inject lateinit var periodic: PeriodicReconciles
    @Inject lateinit var accounts: Lazy<AccountRepository>
    @Inject lateinit var accountSync: Lazy<AccountSync>

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            LarmuTheme {
                LarmuNavHost()
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                rings.rings.collect { now ->
                    if (now.isNotEmpty()) {
                        log.event("RING_SCREEN_ENTRY", "from" to "APP", "rings" to now.size)
                        startActivity(RingScreen.intent(this@MainActivity))
                    }
                }
            }
        }
        // Account sync (R3-2): each time the app comes to the front signed in, and at once when a sign-in starts a new session
        // or a renewal a new session epoch meanwhile (a run drops what the session before it was answered: ADR 0044). The run
        // belongs to the process, not the screen: leaving the app does not cut it short.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                accounts.get().session.map { it?.let { s -> s.generation to s.epoch } }.distinctUntilChanged().collect { session ->
                    if (session != null) scope.launch { syncAccount() }
                }
            }
        }
    }

    private suspend fun syncAccount() {
        when (val r = accountSync.get().sync()) {
            is SyncResult.Done -> log.event("ACCOUNT_SYNC", "snapshots" to r.snapshots, "events" to r.events, "acked" to r.acked, "acksLeft" to r.acksLeft)
            is SyncResult.Failed -> log.event("ACCOUNT_SYNC_FAILED", "status" to r.failure.status, "code" to r.failure.code)
            SyncResult.NotSignedIn -> Unit
        }
    }

    override fun onStart() {
        super.onStart()
        // PRD 6.3.9 self-heal: every time the app comes to the front (the Activity runs only after the first unlock).
        scope.launch { engine.get().reconcileAll("APP_START") }
        periodic.ensure()
    }
}
