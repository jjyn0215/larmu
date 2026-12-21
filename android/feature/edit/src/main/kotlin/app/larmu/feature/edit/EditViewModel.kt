package app.larmu.feature.edit

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import app.larmu.core.alarm.LocalAlarms
import app.larmu.core.alarm.di.AlarmScope
import app.larmu.core.data.AlarmDraft
import app.larmu.core.data.AlarmRepository
import app.larmu.core.data.AlarmSettings
import app.larmu.core.data.EditOutcome
import app.larmu.core.data.LedgerEntry
import app.larmu.core.data.LocalAlarm
import app.larmu.core.data.OneTimeDates
import app.larmu.core.data.RingMode
import app.larmu.core.logic.AlarmRules
import app.larmu.core.logic.plan.AlarmPlan
import app.larmu.core.logic.plan.ScheduleVersion
import app.larmu.core.logic.sound.AlarmSounds
import app.larmu.core.logic.time.WallClock
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import javax.inject.Inject

/** What the editor edits; a new alarm's time is [startingAt]. */
data class EditForm(
    val title: String = "",
    val time: LocalTime,
    val days: Set<DayOfWeek> = emptySet(),
    val snoozeMinutes: Int = AlarmRules.DEFAULT_SNOOZE_MINUTES,
    val soundId: String = AlarmSounds.DEFAULT,
    val ringMode: RingMode = RingMode.SOUND,
) {
    companion object {
        /**
         * A new alarm starts at the current minute of the device (2026-12-02 user decision, instead of the design's 07:00).
         * Saved as it is, it rings at the next such minute: tomorrow's, as this one has begun.
         */
        fun startingAt(now: Instant, zone: ZoneId) = EditForm(time = WallClock.local(now, zone).toLocalTime().withSecond(0).withNano(0))

        fun of(alarm: LocalAlarm) = EditForm(
            title = alarm.title,
            time = alarm.current.localTime,
            days = alarm.current.weekdays,
            snoozeMinutes = alarm.settings.snoozeMinutes,
            soundId = alarm.settings.soundId,
            ringMode = alarm.settings.ringMode,
        )
    }
}

sealed interface EditUiState {
    data object Loading : EditUiState

    /**
     * [alarmId] null: a new alarm. [off]: the alarm is off (or a spent one-time alarm) and stays off when saved (FR-001).
     * [zone]: the alarm's fixed zone (a new one takes the device's). [failed]: the last save did not go through.
     */
    data class Editing(
        val form: EditForm,
        val alarmId: String?,
        val revision: Long,
        val zone: ZoneId,
        val off: Boolean,
        val busy: Boolean = false,
        val failed: Boolean = false,
    ) : EditUiState

    /** Saved, deleted or gone: the screen closes. */
    data object Done : EditUiState
}

@HiltViewModel
class EditViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: AlarmRepository,
    private val localAlarms: LocalAlarms,
    private val clock: Clock,
    // Writes run here, not in viewModelScope: leaving the screen must not cancel a save between the database and the reconcile.
    @AlarmScope private val writes: CoroutineScope,
) : ViewModel() {
    private val alarmId: String? = savedStateHandle.toRoute<EditRoute>().alarmId
    private val state = MutableStateFlow<EditUiState>(EditUiState.Loading)
    val uiState: StateFlow<EditUiState> = state.asStateFlow()

    init {
        viewModelScope.launch { load(failed = false) }
    }

    private suspend fun load(failed: Boolean) {
        val id = alarmId
        if (id == null) {
            val zone = ZoneId.systemDefault()
            state.value = EditUiState.Editing(EditForm.startingAt(clock.instant(), zone), null, revision = 0, zone = zone, off = false, failed = failed)
            return
        }
        val alarm = repository.alarm(id)
        state.value = if (alarm == null || alarm.deletedAt != null) {
            EditUiState.Done
        } else {
            EditUiState.Editing(EditForm.of(alarm), id, alarm.revision, alarm.current.zone, off = !alarm.armed(clock.instant()), failed = failed)
        }
    }

    /** A change of the form; one that changes nothing (the time picker reporting its first value) keeps the failure shown. */
    fun edit(change: (EditForm) -> EditForm) {
        state.update {
            if (it !is EditUiState.Editing) return@update it
            val form = change(it.form)
            if (form == it.form) it else it.copy(form = form, failed = false)
        }
    }

    /** The next ring the form would make, seen now; null when the alarm is off. */
    fun nextRing(editing: EditUiState.Editing, now: Instant = clock.instant()): Instant? =
        if (editing.off) null else preview(editing.form.time, editing.form.days, editing.zone, now)

    /** [defaultTitle]: the name a blank one becomes (`alarm.default` in the person's language, as the old app saved it). */
    fun save(defaultTitle: String) {
        val editing = state.value as? EditUiState.Editing ?: return
        if (editing.busy) return
        state.value = editing.copy(busy = true)
        val form = editing.form
        val draft = AlarmDraft(
            title = form.title.trim().ifEmpty { defaultTitle },
            localTime = form.time.withSecond(0).withNano(0),
            weekdays = form.days,
            settings = AlarmSettings(form.snoozeMinutes, form.soundId, form.ringMode),
        )
        writes.launch {
            val id = editing.alarmId
            if (id == null) {
                localAlarms.create(draft, editing.zone)
                state.value = EditUiState.Done
                return@launch
            }
            when (localAlarms.update(id, editing.revision, draft)) {
                is EditOutcome.Saved, EditOutcome.Gone, EditOutcome.NotFound -> state.value = EditUiState.Done
                // Changed elsewhere meanwhile (another screen, a later sync): the latest is shown again to save over.
                is EditOutcome.Conflict -> load(failed = true)
            }
        }
    }

    fun delete() {
        val editing = state.value as? EditUiState.Editing ?: return
        val id = editing.alarmId ?: return
        if (editing.busy) return
        state.value = editing.copy(busy = true)
        writes.launch {
            when (localAlarms.delete(id, editing.revision)) {
                is EditOutcome.Conflict -> load(failed = true)
                else -> state.value = EditUiState.Done
            }
        }
    }

    companion object {
        /** The plan the form makes from [now] on (a one-time alarm on the next date of its time), its first occurrence. */
        fun preview(time: LocalTime, days: Set<DayOfWeek>, zone: ZoneId, now: Instant): Instant? {
            val start = if (days.isEmpty()) OneTimeDates.next(time, zone, now) else WallClock.local(now, zone).toLocalDate()
            val version = ScheduleVersion(1, now, time, days, zone, start)
            return AlarmPlan(LedgerEntry.LOCAL_PERSON, listOf(version)).next(now, 1).firstOrNull()?.plannedAt
        }
    }
}
