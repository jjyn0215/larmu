package app.larmu.engine

import android.app.KeyguardManager
import android.os.Bundle
import android.os.UserManager
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.larmu.R
import app.larmu.shared.domain.ActionType
import app.larmu.ui.AppEntries
import app.larmu.ui.nav.Route
import app.larmu.ui.platform.enableLarmuEdgeToEdge
import java.text.DateFormat
import java.util.Date

/**
 * Dedicated ringing screen (PRD 6.3.5, 4 울림 화면 원칙): own task affinity, excluded from recents, shown over the lock
 * screen and turning the screen on; finishes with finishAndRemoveTask when nothing rings. Back is consumed: only an
 * explicit dismiss/snooze (recorded first by the engine) stops a ring. From targetSdk 36 Back arrives only as a predictive
 * back callback (no onBackPressed/KEYCODE_BACK), which the always-enabled OnBackPressedCallback receives through androidx
 * (manifest opt-in makes API33~35 the same). Minimal M2 UI; the full design is M4.
 *
 * Into the app (O9): when the user ends the 1-minute test ring here and the device is unlocked, the app opens on 오늘,
 * where 들렸나요 is asked (design: dismissing the test ring returns to the app with the heard sheet). Other rings return to
 * whatever was there before.
 */
class AlarmActivity : ComponentActivity() {
    /** The alarm of the ring the user last acted on here. */
    private var actedOn: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableLarmuEdgeToEdge(lightSky = true) // transparent bars on API 29–34 too; content keeps safeDrawingPadding
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = Unit
        })
        AndroidEngineLog.event("ALARM_UI", mapOf("rings" to RingingRegistry.rings.value.size,
            "locked" to getSystemService(KeyguardManager::class.java).isKeyguardLocked))
        setContent {
            MaterialTheme {
                val rings by RingingRegistry.rings.collectAsState()
                LaunchedEffect(rings.isEmpty()) { if (rings.isEmpty()) leave() }
                RingingScreen(rings, getSystemService(KeyguardManager::class.java).isKeyguardLocked, ::act)
            }
        }
    }

    private fun leave() {
        val unlocked = getSystemService(UserManager::class.java).isUserUnlocked
        // TestRings lives in credential-encrypted storage: read only after the first unlock.
        val tests = if (unlocked) TestRings.ids(this) else emptySet()
        if (opensAppAfter(actedOn, tests, unlocked, getSystemService(KeyguardManager::class.java).isKeyguardLocked)) {
            startActivity(AppEntries.intent(this, Route.Today))
        }
        finishAndRemoveTask()
    }

    companion object {
        /** The user ended the 1-minute test here on an unlocked device: back to the app, which asks 들렸나요. */
        internal fun opensAppAfter(actedOn: String?, testRings: Set<String>, unlocked: Boolean, keyguardLocked: Boolean): Boolean =
            actedOn != null && unlocked && !keyguardLocked && actedOn in testRings
    }

    private fun act(occurrenceId: String, type: ActionType, onRejected: (String) -> Unit) {
        actedOn = RingingRegistry.rings.value.firstOrNull { it.request.occurrenceId == occurrenceId }?.request?.alarmId
        EngineHost.get(this).submit { core ->
            val result = core.localAction(occurrenceId, type)
            if (result is ActionResult.Rejected) runOnUiThread { onRejected(result.reason) }
        }
    }
}

@Composable
private fun RingingScreen(rings: List<RingingRegistry.ActiveRing>, locked: Boolean, act: (String, ActionType, (String) -> Unit) -> Unit) {
    var message by remember { mutableStateOf<String?>(null) }
    Surface(Modifier.fillMaxSize()) {
        // Edge-to-edge since targetSdk 35, no opt-out from 36: keep the controls clear of system bars and centered below a heads-up.
        // Scrolls when it does not fit (landscape, split screen; from 36 large screens ignore orientation/resize limits):
        // every ring's buttons stay reachable. verticalScroll keeps the min height, so short content stays centered.
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).safeDrawingPadding().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
            rings.forEach { ring ->
                val r = ring.request
                val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(r.plannedAt.toEpochMilliseconds()))
                Text(time, style = MaterialTheme.typography.displayLarge, modifier = Modifier.semantics { heading() })
                Text(if (locked || r.title == null) stringResource(R.string.alarm_generic) else r.title, style = MaterialTheme.typography.titleLarge)
                if ((r.startedAt - r.plannedAt).inWholeSeconds >= 60) Text(stringResource(R.string.late_ring))
                if (ring.limited) Text(stringResource(R.string.limited_mode))
                Button(onClick = { act(r.occurrenceId, ActionType.DISMISS) { message = it } }, Modifier.fillMaxWidth().heightIn(min = 72.dp)) {
                    Text(stringResource(R.string.dismiss) + " · " + stringResource(if (r.dismissScopeGroup) R.string.ring_scope_group else R.string.ring_scope_self))
                }
                OutlinedButton(onClick = { act(r.occurrenceId, ActionType.SNOOZE) { message = it } }, enabled = r.snoozeAllowed,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                    Text(stringResource(R.string.snooze_minutes, r.snoozeMinutes) + " · " +
                        stringResource(if (r.snoozeScopeGroup) R.string.ring_scope_group else R.string.ring_scope_self))
                }
            }
            message?.let { Text(stringResource(R.string.action_rejected, it)) }
        }
    }
}
