package app.larmu.ui.today

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.format.remainText
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.AlarmsPort
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.app_onNoRingHere
import app.larmu.ui.resources.app_toast_onFailed
import app.larmu.ui.resources.app_toggleFailed
import app.larmu.ui.resources.toast_off
import app.larmu.ui.text.UiText
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock

/**
 * 오늘 (A2): the engine's alarm list as it is, and the personal on/off switch with its snackbar (design `toggleAlarm`:
 * 켰어요 · {when} 울려요 / 껐어요, undo puts it back). Holds the app-lifetime alarms port and clock only.
 */
class TodayViewModel(private val alarms: AlarmsPort, private val clock: Clock) : ViewModel() {
    val items: StateFlow<List<AlarmItem>?> = alarms.alarms

    /** A message for the snackbar; [undo] switches the alarm back (null when the change failed). */
    data class Toast(val text: UiText, val undo: Undo?)
    data class Undo(val alarmId: String, val enabled: Boolean)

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
}
