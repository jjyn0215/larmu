package app.larmu.ui.today

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.format.remainText
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.AlarmsPort
import app.larmu.ui.platform.ParticipationPort
import app.larmu.ui.platform.ParticipationResult
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.app_onNoRingHere
import app.larmu.ui.resources.app_toast_onFailed
import app.larmu.ui.resources.app_toggleFailed
import app.larmu.ui.resources.offline_write
import app.larmu.ui.resources.toast_joined
import app.larmu.ui.resources.toast_off
import app.larmu.ui.resources.toast_unjoined
import app.larmu.ui.resources.toast_unjoinedRevoked
import app.larmu.ui.text.UiText
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock

/**
 * 오늘 (A2): the engine's alarm list as it is, the personal on/off switch and a group alarm's participation switch (A4) with
 * their snackbars (design `toggleAlarm`: 켰어요 · {when} 울려요 / 껐어요, 참여했어요 / 참여를 껐어요, undo puts it back).
 * Leaving takes effect here at once (FR-008); joining is the server's. Holds the app-lifetime ports and clock only.
 */
class TodayViewModel(private val alarms: AlarmsPort, private val participation: ParticipationPort, private val clock: Clock) : ViewModel() {
    val items: StateFlow<List<AlarmItem>?> = alarms.alarms

    /** A message for the snackbar; [undo] switches the alarm back (null when the change failed). */
    data class Toast(val text: UiText, val undo: Undo?)
    /** [group]: [enabled] is participation. */
    data class Undo(val alarmId: String, val enabled: Boolean, val group: Boolean = false)

    private val toasts = MutableSharedFlow<Toast>(extraBufferCapacity = 4)
    val messages: SharedFlow<Toast> = toasts.asSharedFlow()

    fun setEnabled(alarmId: String, enabled: Boolean) {
        viewModelScope.launch {
            val after = alarms.setEnabled(alarmId, enabled)
            val undo = Undo(alarmId, !enabled)
            toasts.emit(
                when {
                    after == null -> Toast(UiText.of(Res.string.app_toggleFailed), null)
                    !enabled -> Toast(UiText.of(Res.string.toast_off), undo)
                    after.next == null -> Toast(UiText.of(Res.string.app_onNoRingHere), undo)
                    after.next.failed -> Toast(UiText.of(Res.string.app_toast_onFailed), undo) // A2 review M1: not “… 울려요”
                    else -> Toast(LarmuText.toast_onIn(`when` = remainText(after.next.at, clock.now())), undo)
                },
            )
        }
    }

    /** Leaving revokes this alarm's remote consents too (toast says so); undo re-joins, the consents stay off. */
    fun setParticipating(alarmId: String, on: Boolean) {
        viewModelScope.launch {
            val result = runCatching { participation.setParticipating(alarmId, on) }.getOrDefault(ParticipationResult.Failed)
            toasts.emit(
                when (result) {
                    is ParticipationResult.Done -> Toast(
                        UiText.of(if (on) Res.string.toast_joined else if (result.revoked) Res.string.toast_unjoinedRevoked else Res.string.toast_unjoined),
                        Undo(alarmId, !on, group = true),
                    )
                    ParticipationResult.NeedsConnection -> Toast(UiText.of(Res.string.offline_write), null)
                    ParticipationResult.Failed -> Toast(UiText.of(Res.string.app_toggleFailed), null)
                },
            )
        }
    }
}
