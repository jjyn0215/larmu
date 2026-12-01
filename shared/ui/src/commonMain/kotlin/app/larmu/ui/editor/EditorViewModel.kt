package app.larmu.ui.editor

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.larmu.shared.domain.DraftContent
import app.larmu.ui.platform.AlarmEdit
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.AlarmsPort
import app.larmu.ui.platform.ConflictPort
import app.larmu.ui.platform.GroupSchedulePort
import app.larmu.ui.platform.ScheduleSave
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
 * A new alarm may instead be a group's ([group], A6): made by an Owner or Admin through [schedules] — on the server when
 * online, else kept as a draft that does not ring until it is created. [reedit] set: 다시 편집 from the alarm's 409 comparison —
 * it starts from my edit kept there and 저장 hands it back on its original base ([ConflictPort.reedit], DraftPolicy.reedit).
 * Holds the app-lifetime ports and clock only.
 */
class EditorViewModel(
    private val alarms: AlarmsPort,
    private val clock: Clock,
    private val alarmId: String?,
    private val deviceZone: String,
    private val saved: SavedStateHandle,
    private val schedules: GroupSchedulePort? = null,
    private val reedit: ConflictPort? = null,
) : ViewModel() {
    sealed interface Outcome {
        /** [before] is what an undo restores (null: it was new, undo deletes it). */
        data class Saved(val item: AlarmItem, val updated: Boolean, val before: AlarmEdit?) : Outcome
        data object Deleted : Outcome
        /** The alarm to edit is gone (deleted meanwhile): the editor closes. */
        data object Gone : Outcome
        /** The engine refused the save or the delete; the draft stays. */
        data object Failed : Outcome
        /** A new group alarm (A6): made on the server, or kept as a draft ([drafted]) until it can be. */
        data class GroupCreated(val alarmId: String, val groupId: String, val drafted: Boolean) : Outcome
        /** Not an Owner or Admin of that group (any more): the draft stays. */
        data object Forbidden : Outcome
    }

    private val state = MutableStateFlow(saved.get<String>(DRAFT)?.let(Draft::decode))
    private val start = MutableStateFlow(saved.get<String>(ORIGINAL)?.let(Draft::decode))
    private val groupState = MutableStateFlow(saved.get<String>(GROUP))
    private var before: AlarmEdit? = null
    private val outcomes = MutableSharedFlow<Outcome>(extraBufferCapacity = 2)
    private var busy = false

    /** Null while the saved alarm is read. */
    val draft: StateFlow<Draft?> = state.asStateFlow()
    /** What was saved (or the new-alarm defaults): the rule is planned against it ([Draft.rule]). */
    val original: StateFlow<Draft?> = start.asStateFlow()
    val events: SharedFlow<Outcome> = outcomes.asSharedFlow()
    val isNew: Boolean get() = alarmId == null
    /** The group a new alarm is made in; null: personal (always for a saved alarm — its kind does not change). */
    val group: StateFlow<String?> = groupState.asStateFlow()

    init {
        viewModelScope.launch {
            val edit = alarmId?.let { alarms.editable(it) }
            before = edit
            if (state.value != null) return@launch
            val mine = alarmId?.let { id -> reedit?.let { runCatching { it.conflict(id) }.getOrNull()?.mine } }
            val first = if (alarmId == null) Draft.newAt(deviceZone, clock.now()) else edit?.let { e -> Draft.of(mine?.let { e.copy(title = it.title, rule = it.rule) } ?: e) }
            if (first == null) { outcomes.emit(Outcome.Gone); return@launch }
            start.value = first
            saved[ORIGINAL] = first.encode()
            set(first)
        }
    }

    /** Changed from what was saved (or from the new-alarm defaults): closing asks first (design `draftDirty`). */
    val dirty: Boolean get() = state.value != null && (state.value != start.value || groupState.value != null)

    fun setGroup(groupId: String?) {
        if (alarmId != null) return
        groupState.value = groupId
        saved[GROUP] = groupId
    }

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
            val group = groupState.value
            if (group != null && alarmId == null && schedules != null) {
                val edit = d.edit(clock.now(), defaultTitle, start.value)
                outcomes.emit(
                    when (val r = runCatching { schedules.save(null, group, DraftContent(edit.title, edit.rule), 0) }.getOrDefault(ScheduleSave.Failed)) {
                        is ScheduleSave.Saved -> Outcome.GroupCreated(r.alarmId, group, drafted = false)
                        is ScheduleSave.Drafted -> Outcome.GroupCreated(r.alarmId, group, drafted = true)
                        ScheduleSave.Forbidden -> Outcome.Forbidden
                        ScheduleSave.SignedOut, ScheduleSave.Failed, is ScheduleSave.Conflict -> Outcome.Failed
                    },
                )
                busy = false
                return@launch
            }
            val edit = d.edit(clock.now(), defaultTitle, start.value)
            val item = runCatching { if (reedit != null && alarmId != null) reedit.reedit(edit) else alarms.savePersonal(edit) }.getOrNull()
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
        const val GROUP = "larmu.editor.group"
    }
}
