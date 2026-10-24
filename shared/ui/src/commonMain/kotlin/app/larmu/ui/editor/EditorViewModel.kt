package app.larmu.ui.editor

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.larmu.ui.platform.AlarmEdit
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.AlarmsPort
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock

/**
 * The alarm editor's state (A3, design `startDraft`/`saveDraft`): the draft and the saved one it started from, both kept
 * in the entry's [SavedStateHandle] (A1 M-a) so an unsaved edit survives process death. A personal alarm saves on this
 * device only (FR-015, no network and no online guard); the shell decides between the result screen and the snackbar.
 * Holds the app-lifetime alarms port and clock only.
 */
class EditorViewModel(
    private val alarms: AlarmsPort,
    private val clock: Clock,
    private val alarmId: String?,
    private val deviceZone: String,
    private val saved: SavedStateHandle,
) : ViewModel() {
    sealed interface Outcome {
        /** [before] is what an undo restores (null: it was new, undo deletes it). */
        data class Saved(val item: AlarmItem, val updated: Boolean, val before: AlarmEdit?) : Outcome
        data object Deleted : Outcome
        /** The alarm to edit is gone (deleted meanwhile): the editor closes. */
        data object Gone : Outcome
        /** The engine refused the save or the delete; the draft stays. */
        data object Failed : Outcome
    }

    private val state = MutableStateFlow(saved.get<String>(DRAFT)?.let(Draft::decode))
    private val start = MutableStateFlow(saved.get<String>(ORIGINAL)?.let(Draft::decode))
    private var before: AlarmEdit? = null
    private val outcomes = MutableSharedFlow<Outcome>(extraBufferCapacity = 2)
    private var busy = false

    /** Null while the saved alarm is read. */
    val draft: StateFlow<Draft?> = state.asStateFlow()
    /** What was saved (or the new-alarm defaults): the rule is planned against it ([Draft.rule]). */
    val original: StateFlow<Draft?> = start.asStateFlow()
    val events: SharedFlow<Outcome> = outcomes.asSharedFlow()
    val isNew: Boolean get() = alarmId == null

    init {
        viewModelScope.launch {
            val edit = alarmId?.let { alarms.editable(it) }
            before = edit
            if (state.value != null) return@launch
            val first = if (alarmId == null) Draft.new(deviceZone) else edit?.let(Draft::of)
            if (first == null) { outcomes.emit(Outcome.Gone); return@launch }
            start.value = first
            saved[ORIGINAL] = first.encode()
            set(first)
        }
    }

    /** Changed from what was saved (or from the new-alarm defaults): closing asks first (design `draftDirty`). */
    val dirty: Boolean get() = state.value != null && state.value != start.value

    fun update(change: (Draft) -> Draft) {
        state.value?.let { set(change(it)) }
    }

    private fun set(d: Draft) {
        state.value = d
        saved[DRAFT] = d.encode()
    }

    /** [defaultTitle] names an alarm saved without a name (design `alarm.default`). */
    fun save(defaultTitle: String) {
        val d = state.value ?: return
        if (busy) return
        busy = true
        viewModelScope.launch {
            val item = runCatching { alarms.savePersonal(d.edit(clock.now(), defaultTitle, start.value)) }.getOrNull()
            outcomes.emit(if (item == null) Outcome.Failed else Outcome.Saved(item, updated = alarmId != null, before = before))
            busy = false
        }
    }

    fun delete() {
        val id = alarmId ?: return
        viewModelScope.launch { outcomes.emit(if (alarms.delete(id)) Outcome.Deleted else Outcome.Failed) }
    }

    private companion object {
        const val DRAFT = "larmu.editor.draft"
        const val ORIGINAL = "larmu.editor.original"
    }
}
