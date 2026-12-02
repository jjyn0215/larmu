package app.larmu.ui.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.larmu.ui.platform.EndedTestRing
import app.larmu.ui.platform.EnginePort
import app.larmu.ui.platform.ReadinessIssue
import app.larmu.ui.platform.ReadinessState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import app.larmu.ui.platform.TestRingStart

/**
 * App-wide state of the shell (activity scope, survives configuration changes): the readiness checks the header,
 * the 오늘 strip and the readiness sheet show, and a finished 1-minute test waiting for 들렸나요. It only passes the
 * engine's answers on ("UI가 판정하지 않음"). ViewModels hold app-lifetime objects only (engine port, later the ledger
 * and the API client); activity-bound ports (permissions, share, haptics, back, connectivity callbacks) are read from
 * LocalPlatformPorts by the screens, so a recreated activity is never retained.
 */
class ShellViewModel(private val engine: EnginePort) : ViewModel() {
    private val checks = MutableStateFlow<Map<ReadinessIssue, ReadinessState>>(emptyMap())
    private val issues = MutableStateFlow<Set<ReadinessIssue>>(emptySet())
    private val ended = MutableStateFlow<EndedTestRing?>(null)

    /** Every readiness check and its state (PRD 5.2), read again whenever the app comes to the front. */
    val readiness: StateFlow<Map<ReadinessIssue, ReadinessState>> = checks.asStateFlow()

    /** The checks that are not fine: what can keep an alarm from ringing on time. */
    val readinessIssues: StateFlow<Set<ReadinessIssue>> = issues.asStateFlow()

    /** A test ring that ended while the app was away and is not answered yet. */
    val endedTestRing: StateFlow<EndedTestRing?> = ended.asStateFlow()

    /**
     * Foreground (also after a system settings screen or the notification prompt: A1 review L3, no callbacks): the
     * system settings are read again, and the engine is asked whether a test ring has ended.
     */
    fun onForeground() {
        val now = engine.readiness()
        checks.value = now
        issues.value = now.filter { (check, state) -> state != ReadinessState.OK && !check.notice }.keys
        viewModelScope.launch { ended.value = engine.endedTestRing() }
    }

    /**
     * Schedules the 1-minute test ring: with sound (readiness), or the way this device rings [alarmId] (the save result's test);
     * answers once the engine did (or could not).
     */
    suspend fun startTestRing(alarmId: String? = null): TestRingStart =
        if (alarmId == null) engine.startTestRing(withSound = true) else engine.startTestRing(alarmId)

    /** The answer to 들렸나요 ([heard] null: it timed out and the notice was shown). */
    fun answerTestRing(heard: Boolean?) {
        val test = ended.value ?: return
        engine.answerTestRing(test.id, heard)
        ended.value = null
    }
}
