package app.larmu.engine

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.larmu.core.designsystem.theme.LarmuTheme
import app.larmu.feature.ringing.RingingScreen
import app.larmu.feature.ringing.RingingViewModel
import app.larmu.feature.ringing.rememberHiddenByLock
import dagger.hilt.android.AndroidEntryPoint
import app.larmu.core.designsystem.R as Contract

/**
 * The ringing screen's Activity (`app.larmu.engine.AlarmActivity`, the old app's name; PRD 6.3.5): its own task away from
 * Recents, over the lock screen, turning the screen on; opened by the ringing notification's full-screen intent, a tap on it,
 * or the app's own screen while something rings. It ends its task once nothing rings. Back does not close it: a ring is
 * answered (`ring.backBlocked`). The name shows only while the device is unlocked, kept current as it locks again and unlocks
 * ([rememberHiddenByLock]).
 */
@AndroidEntryPoint
class AlarmActivity : ComponentActivity() {
    private val model: RingingViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        setContent {
            LarmuTheme {
                val rings by model.rings.collectAsStateWithLifecycle()
                LaunchedEffect(rings.isEmpty()) { if (rings.isEmpty()) finishAndRemoveTask() }
                BackHandler { Toast.makeText(this, getString(Contract.string.ring_backBlocked), Toast.LENGTH_SHORT).show() }
                val locked by rememberHiddenByLock()
                RingingScreen(rings, locked = locked, onSnooze = model::snooze, onDismiss = model::dismiss)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        model.shown(true)
    }

    override fun onPause() {
        model.shown(false)
        super.onPause()
    }
}
