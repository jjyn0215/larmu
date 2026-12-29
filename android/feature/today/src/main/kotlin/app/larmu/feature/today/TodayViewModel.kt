package app.larmu.feature.today

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.larmu.core.alarm.LocalAlarms
import app.larmu.core.alarm.di.AlarmScope
import app.larmu.core.alarm.SaveNotice
import app.larmu.core.alarm.ready.Readiness
import app.larmu.core.alarm.ready.ReadinessMonitor
import app.larmu.core.data.AlarmRepository
import app.larmu.core.data.LocalAlarm
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import javax.inject.Inject

/**
 * The local alarms as 오늘 lists them; "now" moves every minute so the time left stays right. With them 울림 준비 as the system
 * answers it, read again each time 오늘 is back in front.
 */
@HiltViewModel
class TodayViewModel @Inject constructor(
    repository: AlarmRepository,
    private val localAlarms: LocalAlarms,
    private val clock: Clock,
    private val readinessMonitor: ReadinessMonitor,
    // The switch's write and reconcile finish even when the screen goes away meanwhile.
    @AlarmScope private val writes: CoroutineScope,
) : ViewModel() {
    private val minutes = flow {
        while (true) {
            val now = clock.instant()
            emit(now)
            delay(60_000L - now.toEpochMilli() % 60_000L)
        }
    }

    val uiState: StateFlow<TodayUiState> = combine(repository.observeAlarms(), minutes) { alarms, now ->
        TodayUiState.Loaded(now, alarms.map { it.row(now) }.sortedWith(compareBy({ it.time }, { it.id })))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TodayUiState.Loading)

    val notice: StateFlow<SaveNotice?> = localAlarms.notice

    fun setEnabled(alarmId: String, enabled: Boolean) {
        writes.launch { localAlarms.setEnabled(alarmId, enabled) }
    }

    fun consume(notice: SaveNotice) = localAlarms.consume(notice)

    val readiness: StateFlow<Readiness?> = readinessMonitor.readiness

    fun refreshReadiness() {
        readinessMonitor.refresh()
    }

    /**
     * Whether [notice]'s snackbar offers 울림 준비 확인: a refused save (`app.toast.onFailed`) and one registered without the
     * exact permission (`res.risk`) always; the editor's first save that finds something to check, once (design: the result
     * of the first save). Not a switch, nor a save that does not ring.
     */
    fun offersReadiness(notice: SaveNotice): Boolean = when (notice) {
        is SaveNotice.Failed -> true
        is SaveNotice.Deleted -> false
        is SaveNotice.Saved -> when {
            notice.nextAt == null -> false
            notice.limited -> true
            notice.switched -> false
            else -> readinessMonitor.offerOnSave(limited = false)
        }
    }
}

sealed interface TodayUiState {
    data object Loading : TodayUiState

    data class Loaded(val now: Instant, val alarms: List<AlarmRow>) : TodayUiState
}

/** One alarm in the list. [on]: it will ring (off, a spent one-time alarm and a deleted one are not). */
data class AlarmRow(
    val id: String,
    val title: String,
    val time: LocalTime,
    val days: Set<DayOfWeek>,
    val zone: ZoneId,
    val on: Boolean,
    val nextAt: Instant?,
)

internal fun LocalAlarm.row(now: Instant): AlarmRow {
    val armed = armed(now)
    return AlarmRow(id, title, current.localTime, current.weekdays, current.zone, armed, if (armed) nextOccurrence(now)?.plannedAt else null)
}
