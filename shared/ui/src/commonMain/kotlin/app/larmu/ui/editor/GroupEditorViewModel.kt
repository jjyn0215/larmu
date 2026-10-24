package app.larmu.ui.editor

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.platform.ConsentState
import app.larmu.ui.platform.GroupAlarmEdit
import app.larmu.ui.platform.MySettings
import app.larmu.ui.platform.ParticipationPort
import app.larmu.ui.platform.ParticipationResult
import app.larmu.ui.platform.RingStyle
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.act_dismiss
import app.larmu.ui.resources.act_snooze
import app.larmu.ui.resources.app_toggleFailed
import app.larmu.ui.resources.consent_draftOff
import app.larmu.ui.resources.consent_revoked
import app.larmu.ui.text.UiText
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * A group alarm's editor (A4, design `edit` without the right to change the schedule): the confirmed schedule is shown, my
 * settings are edited. A consent switched off is revoked at once and stays revoked when the edit is thrown away (FR-025,
 * `consent.revokeRule`); one switched on waits for the two-step sheet ([allow]) and then for 저장. The draft and what it
 * started from live in the entry's [SavedStateHandle] (A1 M-a). Holds the app-lifetime participation port only.
 */
class GroupEditorViewModel(private val participation: ParticipationPort, private val alarmId: String, private val saved: SavedStateHandle) : ViewModel() {
    sealed interface Outcome {
        /** [left]: this save left the alarm; [revoked]: consents went with it; [onlyLeft]: scope/snooze changes were dropped. */
        data class Saved(val alarm: GroupAlarmEdit, val left: Boolean, val revoked: Boolean, val onlyLeft: Boolean = false) : Outcome
        /** Joining, scopes or the snooze length need the server, and there is none to write to: the draft stays. */
        data object NeedsConnection : Outcome
        data object Failed : Outcome
        /** Not a group alarm here any more: the editor closes. */
        data object Gone : Outcome
    }

    private val current = MutableStateFlow<GroupAlarmEdit?>(null)
    private val state = MutableStateFlow(saved.get<String>(DRAFT)?.let(::decodeSettings))
    private val start = MutableStateFlow(saved.get<String>(ORIGINAL)?.let(::decodeSettings))
    private val outcomes = MutableSharedFlow<Outcome>(extraBufferCapacity = 2)
    private val notes = MutableSharedFlow<UiText>(extraBufferCapacity = 4)
    private var busy = false

    /** Where the alarm and my consents stand now; null while it is read. */
    val alarm: StateFlow<GroupAlarmEdit?> = current.asStateFlow()
    val mine: StateFlow<MySettings?> = state.asStateFlow()
    val events: SharedFlow<Outcome> = outcomes.asSharedFlow()
    /** The editor's own snackbars: a revoke done, an allow waiting for 저장. */
    val messages: SharedFlow<UiText> = notes.asSharedFlow()

    init {
        viewModelScope.launch {
            val alarm = participation.groupAlarm(alarmId)
            if (alarm == null) { outcomes.emit(Outcome.Gone); return@launch }
            current.value = alarm
            if (state.value != null) return@launch // restored after process death
            start.value = alarm.mine
            saved[ORIGINAL] = encodeSettings(alarm.mine)
            set(alarm.mine)
        }
    }

    /** Changed from where it started (a revoke at the switch moves both): closing asks first. */
    val dirty: Boolean get() = state.value != null && state.value != start.value

    fun update(change: (MySettings) -> MySettings) {
        state.value?.let { set(change(it)) }
    }

    private fun set(m: MySettings) {
        state.value = m
        saved[DRAFT] = encodeSettings(m)
    }

    /** The two-step sheet said yes: on in the draft, applied by 저장 (`cs.allowed`). */
    fun allow(type: ActionType) {
        update { it.allow(type, true) }
        notes.tryEmit(LarmuText.cs_allowed(what = actText(type)))
    }

    /**
     * Off at the switch (design `consentChange`): a consent that is on or provisional is revoked now, not by 저장, so what the
     * draft started from moves with it; one turned on only in this draft just goes off (`consent.draftOff`).
     */
    fun turnOff(type: ActionType) {
        val alarm = current.value ?: return
        update { it.allow(type, false) }
        val live = alarm.consent[type] == ConsentState.ON || alarm.consent[type] == ConsentState.PROVISIONAL
        if (!live) {
            notes.tryEmit(UiText.of(Res.string.consent_draftOff))
            return
        }
        start.value?.allow(type, false)?.let { start.value = it; saved[ORIGINAL] = encodeSettings(it) }
        viewModelScope.launch {
            val after = runCatching { participation.revokeConsent(alarmId, setOf(type)) }.getOrNull()
            if (after != null) current.value = after
            notes.emit(UiText.of(if (after != null) Res.string.consent_revoked else Res.string.app_toggleFailed))
        }
    }

    fun save() {
        val d = state.value ?: return
        if (busy) return
        busy = true
        viewModelScope.launch {
            val joined = current.value?.mine?.optedIn == true
            outcomes.emit(
                when (val result = runCatching { participation.saveMySettings(alarmId, d) }.getOrDefault(ParticipationResult.Failed)) {
                    is ParticipationResult.Done -> Outcome.Saved(result.alarm, left = joined && !d.optedIn, revoked = result.revoked, onlyLeft = result.onlyLeft)
                    ParticipationResult.NeedsConnection -> Outcome.NeedsConnection
                    ParticipationResult.Failed -> Outcome.Failed
                },
            )
            busy = false
        }
    }

    private companion object {
        const val DRAFT = "larmu.groupEditor.draft"
        const val ORIGINAL = "larmu.groupEditor.original"
    }
}

/** `act.dismiss` · `act.snooze`. */
fun actText(type: ActionType): UiText = UiText.of(if (type == ActionType.DISMISS) Res.string.act_dismiss else Res.string.act_snooze)

private const val SEP = "|"

internal fun encodeSettings(m: MySettings): String =
    listOf(m.optedIn, m.dismissScope.name, m.snoozeScope.name, m.allowDismiss, m.allowSnooze, m.snoozeMinutes, m.style.name).joinToString(SEP)

internal fun decodeSettings(text: String): MySettings? = runCatching {
    val p = text.split(SEP)
    MySettings(p[0].toBooleanStrict(), ActionScope.valueOf(p[1]), ActionScope.valueOf(p[2]), p[3].toBooleanStrict(), p[4].toBooleanStrict(), p[5].toInt(), RingStyle.valueOf(p[6]))
}.getOrNull()
