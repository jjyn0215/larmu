package app.larmu.ui.app

import androidx.lifecycle.ViewModel
import app.larmu.ui.platform.EnginePort
import app.larmu.ui.platform.ReadinessIssue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * App-wide state of the shell (activity scope, survives configuration changes): the readiness count the header shows
 * on every tab. It only passes the engine's answer on ("UI가 판정하지 않음"). ViewModels hold app-lifetime objects only
 * (engine port, later the ledger and the API client); activity-bound ports (permissions, share, haptics, back,
 * connectivity callbacks) are read from LocalPlatformPorts by the screens, so a recreated activity is never retained.
 */
class ShellViewModel(private val engine: EnginePort) : ViewModel() {
    private val readiness = MutableStateFlow<Set<ReadinessIssue>>(emptySet())

    /** What can keep an alarm from ringing on time (PRD 5.2), refreshed when the app comes to the front. */
    val readinessIssues: StateFlow<Set<ReadinessIssue>> = readiness.asStateFlow()

    /** Foreground: ask the engine again (a handful of system-setting reads, as the M2 screen did on resume). */
    fun onForeground() {
        readiness.value = engine.readinessIssues()
    }
}
