package app.larmu.feature.readiness

import androidx.lifecycle.ViewModel
import app.larmu.core.alarm.ready.Readiness
import app.larmu.core.alarm.ready.ReadinessMonitor
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

/** 울림 준비: the checks as the system answers them now, read again each time the screen is back in front. */
@HiltViewModel
class ReadinessViewModel @Inject constructor(private val monitor: ReadinessMonitor) : ViewModel() {
    val readiness: StateFlow<Readiness?> = monitor.readiness

    fun refresh() {
        monitor.refresh()
    }

    /** Android's notification prompt is about to show (once denied, the fix is the settings screen). */
    fun askingNotifications() = monitor.askingNotifications()
}
