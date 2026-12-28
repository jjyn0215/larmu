package app.larmu.feature.ringing

import androidx.lifecycle.ViewModel
import app.larmu.core.alarm.di.AlarmScope
import app.larmu.core.alarm.ring.ActiveRings
import app.larmu.core.alarm.ring.Ring
import app.larmu.core.alarm.ring.RingAction
import app.larmu.core.alarm.ring.RingController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The ringing screen's state: the rings under way here, oldest first (one shows at a time, the next one under 이어서, PRD 4).
 * An answer runs in the process scope: it is recorded even when the screen closes at once.
 */
@HiltViewModel
class RingingViewModel @Inject constructor(
    private val active: ActiveRings,
    private val controller: RingController,
    @AlarmScope private val scope: CoroutineScope,
) : ViewModel() {
    val rings: StateFlow<List<Ring>> = active.rings

    fun snooze(ring: Ring) {
        scope.launch { controller.act(ring.occurrenceId, ring.cycleId, RingAction.SNOOZE) }
    }

    fun dismiss(ring: Ring) {
        scope.launch { controller.act(ring.occurrenceId, ring.cycleId, RingAction.DISMISS) }
    }

    /** Whether the screen is in front (the ringing notification makes no heads-up over it; ADR 0016). */
    fun shown(value: Boolean) = active.setScreenShown(value)
}
