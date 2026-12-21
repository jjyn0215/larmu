package app.larmu.core.alarm

import app.larmu.core.data.AlarmDraft
import app.larmu.core.data.AlarmRepository
import app.larmu.core.data.EditOutcome
import app.larmu.core.data.LocalAlarm
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/** The result of a save as the screens tell it (`res.snack`, `res.snackOff`, `app.toast.onFailed`). */
sealed interface SaveNotice {
    val alarmId: String

    /**
     * Saved and registered: rings next at [nextAt] (null: off or spent). [limited]: registered without the exact permission.
     * [switched]: the on/off switch made it (`toast.onIn`, `toast.off`), else the editor (`res.snack`, `res.snackOff`).
     */
    data class Saved(override val alarmId: String, val nextAt: Instant?, val limited: Boolean, val switched: Boolean = false) : SaveNotice
    data class Failed(override val alarmId: String) : SaveNotice
    data class Deleted(override val alarmId: String) : SaveNotice
}

/**
 * The screens' way to change local alarms: store the change, then reconcile the OS reservations at once (FR-001, PRD 6.3.6).
 * A save the OS then refused is still saved; it is told as 예약 실패 and the next reconcile tries again. The latest notice
 * waits in [notice] for the screen that shows it ([consume]).
 */
@Singleton
class LocalAlarms @Inject constructor(
    private val repository: AlarmRepository,
    private val engine: AlarmEngine,
    private val clock: Clock,
) {
    private val notices = MutableStateFlow<SaveNotice?>(null)
    val notice: StateFlow<SaveNotice?> = notices.asStateFlow()

    fun consume(shown: SaveNotice) {
        notices.compareAndSet(shown, null)
    }

    suspend fun create(draft: AlarmDraft, zone: ZoneId = ZoneId.systemDefault()): SaveNotice {
        val alarm = repository.create(draft, zone, clock.instant())
        return after(alarm, "ALARM_CREATED", switched = false)
    }

    suspend fun update(id: String, baseRevision: Long, draft: AlarmDraft): EditOutcome =
        repository.update(id, baseRevision, draft, clock.instant()).also { if (it is EditOutcome.Saved) after(it.alarm, "ALARM_EDITED", switched = false) }

    suspend fun setEnabled(id: String, enabled: Boolean): EditOutcome =
        repository.setEnabled(id, enabled, clock.instant()).also { if (it is EditOutcome.Saved) after(it.alarm, "ALARM_SWITCHED", switched = true) }

    suspend fun delete(id: String, baseRevision: Long): EditOutcome =
        repository.delete(id, baseRevision, clock.instant()).also {
            if (it is EditOutcome.Saved) {
                engine.reconcileAll("ALARM_DELETED")
                notices.value = SaveNotice.Deleted(id)
            }
        }

    private suspend fun after(alarm: LocalAlarm, cause: String, switched: Boolean): SaveNotice {
        val report = engine.reconcileAll(cause)
        val now = clock.instant()
        val ids = alarm.plan().next(now, 2).map { it.id }.toSet()
        val notice = if (report.failed.any { it in ids }) {
            SaveNotice.Failed(alarm.id)
        } else {
            SaveNotice.Saved(alarm.id, alarm.takeIf { it.armed(now) }?.nextOccurrence(now)?.plannedAt, limited = report.inexact, switched = switched)
        }
        notices.value = notice
        return notice
    }
}
