package app.larmu.ui.today

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.format.remainText
import app.larmu.ui.platform.AlarmEdit
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.AlarmsPort
import app.larmu.ui.platform.ConnectivityPort
import app.larmu.ui.platform.GroupDelete
import app.larmu.ui.platform.GroupSchedulePort
import app.larmu.ui.platform.GroupSummary
import app.larmu.ui.platform.GroupsPort
import app.larmu.ui.platform.ParticipationPort
import app.larmu.ui.platform.ParticipationResult
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.app_editor_groupForbidden
import app.larmu.ui.resources.app_onNoRingHere
import app.larmu.ui.resources.app_toast_onFailed
import app.larmu.ui.resources.app_toggleFailed
import app.larmu.ui.resources.app_undoFailed
import app.larmu.ui.resources.da_toast
import app.larmu.ui.resources.offline_groupDelete
import app.larmu.ui.resources.offline_write
import app.larmu.ui.resources.toast_joined
import app.larmu.ui.resources.toast_off
import app.larmu.ui.resources.toast_unjoined
import app.larmu.ui.resources.toast_unjoinedRevoked
import app.larmu.ui.text.UiText
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock

/**
 * 오늘 (A2): the engine's alarm list as it is, the personal on/off switch and a group alarm's participation switch (A4) with
 * their snackbars (design `toggleAlarm`: 켰어요 · {when} 울려요 / 껐어요, 참여했어요 / 참여를 껐어요, undo puts it back).
 * Leaving takes effect here at once (FR-008); joining is the server's. Holds the app-lifetime ports and clock only.
 *
 * Deleting from the list (2026-12-02): a long press selects ([selection]), a swipe deletes one, by the rules of [deletePlan].
 * Personal alarms go at once through the same engine path as the editor's 알람 삭제 (reservations cancelled, the account's
 * deletion queued in the outbox) and the snackbar's 실행 취소 makes them again from what they were — the way a new alarm is
 * made, so it is scheduled and, signed in, moved to the account (the deleted one keeps its tombstone: nothing comes back under
 * its ID). Group alarms ask first ([asking]) and are deleted on the server, for good. Cards being deleted leave the list at once
 * ([items]); one whose deletion failed comes back.
 */
class TodayViewModel(
    private val alarms: AlarmsPort,
    private val participation: ParticipationPort,
    private val clock: Clock,
    private val groups: GroupsPort? = null,
    private val schedules: GroupSchedulePort? = null,
    private val connectivity: ConnectivityPort? = null,
    private val saved: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {
    /** Alarms being deleted or deleted from here: out of the list before the engine's next list says so. */
    private val hidden = MutableStateFlow<Set<String>>(emptySet())
    /** My groups and my role in each (the server's, read after sign-in — null until then): what I may delete follows them. */
    val roles: StateFlow<List<GroupSummary>?> = groups?.groups ?: MutableStateFlow(emptyList())

    val items: StateFlow<List<AlarmItem>?> = combine(alarms.alarms, hidden) { list, h -> list?.filterNot { it.id in h } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, alarms.alarms.value)

    /** A message for the snackbar; [undo] puts the change back (null when the change failed). */
    data class Toast(val text: UiText, val undo: Undo?)

    sealed interface Undo {
        /** [group]: [enabled] is participation. */
        data class Switch(val alarmId: String, val enabled: Boolean, val group: Boolean = false) : Undo
        /** Personal alarms deleted from the list: made again as they were. */
        data class Restore(val alarms: List<AlarmEdit>) : Undo
    }

    /** A deletion waiting for 삭제 in its dialog: one alarm by its name, else how many; [selected]: asked from a selection. */
    data class DeleteAsk(val ids: List<String>, val name: String?, val count: Int, val selected: Boolean = false)

    private val toasts = MutableSharedFlow<Toast>(extraBufferCapacity = 4)
    val messages: SharedFlow<Toast> = toasts.asSharedFlow()

    private val ask = MutableStateFlow<DeleteAsk?>(null)
    val asking: StateFlow<DeleteAsk?> = ask.asStateFlow()

    private val filterState = MutableStateFlow(saved.get<String>(FILTER)?.let { f -> AlarmFilter.entries.firstOrNull { it.name == f } } ?: AlarmFilter.ALL)
    val filter: StateFlow<AlarmFilter> = filterState.asStateFlow()

    /** Null: not selecting. Saved with the entry (a recreated screen keeps it). */
    private val selected = MutableStateFlow(saved.get<String>(SELECTION)?.let { s -> s.split(SEP).filter { it.isNotEmpty() }.toSet() })
    val selection: StateFlow<Set<String>?> = selected.asStateFlow()

    /** The cards that may be selected: shown under the filter, and mine to delete ([deleteKind]). */
    val selectable: StateFlow<Set<String>> = combine(items, filterState, roles) { list, f, g -> selectable(list, f, g) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, selectable(items.value, filterState.value, roles.value))

    init {
        // A card that went, was filtered out or that I may no longer delete leaves the selection — once the list and my roles are
        // read: a selection kept over a recreated screen waits for both (a group alarm in it is not dropped for roles not read yet).
        viewModelScope.launch {
            selectable.collect { can -> if (items.value != null && roles.value != null) select { s -> s.filter { it in can }.toSet() } }
        }
    }

    private fun selectable(list: List<AlarmItem>?, f: AlarmFilter, g: List<GroupSummary>?): Set<String> =
        listed(list.orEmpty(), f).filter { deleteKind(it, g) != DeleteKind.NONE }.map { it.id }.toSet()

    /** The cards 전체 선택 takes: those shown under the filter that I may delete. */
    val selectableNow: Set<String> get() = selectable(items.value, filterState.value, roles.value)

    fun setFilter(f: AlarmFilter) {
        filterState.value = f
        saved[FILTER] = f.name
    }

    /** A long press (or TalkBack's 선택): selecting starts with [alarmId] — one I may delete. */
    fun startSelection(alarmId: String) {
        if (alarmId !in selectableNow) return
        setSelection(setOf(alarmId))
    }

    fun toggle(alarmId: String) {
        val s = selected.value ?: return
        if (alarmId in s) setSelection(s - alarmId) else if (alarmId in selectableNow) setSelection(s + alarmId)
    }

    /** 전체 선택, or 전체 해제 when all are selected already (selecting goes on). */
    fun toggleAll() {
        val s = selected.value ?: return
        val all = selectableNow
        setSelection(if (all.isNotEmpty() && s.containsAll(all)) emptySet() else all)
    }

    fun endSelection() = setSelection(null)

    private fun select(change: (Set<String>) -> Set<String>) {
        val s = selected.value ?: return
        val next = change(s)
        if (next != s) setSelection(next)
    }

    private fun setSelection(s: Set<String>?) {
        selected.value = s
        saved[SELECTION] = s?.joinToString(SEP)
    }

    /** 삭제 in the selection bar. */
    fun deleteSelected() {
        selected.value?.takeIf { it.isNotEmpty() }?.let { delete(it, fromSelection = true) }
    }

    /**
     * Deletes [ids] (a selection, a swipe, TalkBack's 삭제) by [deletePlan]: personal ones at once with 실행 취소; any group alarm
     * asks first — offline it says why and nothing is deleted.
     */
    fun delete(ids: Collection<String>, fromSelection: Boolean = false) {
        val list = items.value.orEmpty()
        val plan = deletePlan(ids, list, roles.value)
        if (plan.isEmpty) return
        if (plan.asks) {
            if (connectivity?.online?.value == false) { toasts.tryEmit(Toast(UiText.of(Res.string.offline_groupDelete), null)); return }
            val ordered = plan.group + plan.personal
            val name = if (ordered.size == 1) list.firstOrNull { it.id == ordered[0] }?.title else null
            ask.value = DeleteAsk(ordered, name, ordered.size, fromSelection)
            return
        }
        hidden.update { it + plan.personal }
        endSelection()
        viewModelScope.launch {
            val gone = deletePersonal(plan.personal)
            toasts.emit(
                when {
                    gone.isEmpty() -> Toast(UiText.of(Res.string.app_toggleFailed), null)
                    else -> Toast(deletedText(gone.size), Undo.Restore(gone))
                },
            )
        }
    }

    fun cancelDelete() { ask.value = null }

    /**
     * 삭제 in the dialog: the group alarms on the server first, then the personal ones here; nothing of it is undone. A group alarm
     * the server did not delete (no connection, no longer an Owner or Admin, signed out) stops it there: the personal ones are not
     * deleted either — never gone with no undo for a deletion that half failed — and what is left comes back, still selected
     * when it was a selection.
     */
    fun confirmDelete() {
        val a = ask.value ?: return
        ask.value = null
        val plan = deletePlan(a.ids, items.value.orEmpty(), roles.value)
        if (plan.isEmpty) return
        hidden.update { it + plan.group + plan.personal }
        endSelection()
        viewModelScope.launch {
            var done = 0
            for (id in plan.group) {
                val r = runCatching { schedules?.delete(id) }.getOrNull() ?: GroupDelete.Failed
                if (r == GroupDelete.Deleted) { done++; continue }
                val left = plan.group.drop(done) + plan.personal
                hidden.update { it - left.toSet() }
                if (a.selected) setSelection(left.toSet())
                toasts.emit(Toast(UiText.of(when (r) {
                    GroupDelete.NeedsConnection -> Res.string.offline_groupDelete
                    GroupDelete.Forbidden -> Res.string.app_editor_groupForbidden
                    else -> Res.string.app_toggleFailed
                }), null))
                return@launch
            }
            done += deletePersonal(plan.personal).size
            toasts.emit(Toast(if (done == 0) UiText.of(Res.string.app_toggleFailed) else deletedText(done), null))
        }
    }

    /** Each one as the editor would open it, then deleted; the ones deleted, as they were. A failed one comes back to the list. */
    private suspend fun deletePersonal(ids: List<String>): List<AlarmEdit> = ids.mapNotNull { id ->
        val before = runCatching { alarms.editable(id) }.getOrNull()
        val deleted = before != null && runCatching { alarms.delete(id) }.getOrDefault(false)
        if (!deleted) hidden.update { it - id }
        before.takeIf { deleted }
    }

    private fun deletedText(n: Int): UiText = if (n == 1) UiText.of(Res.string.da_toast) else LarmuText.app_deleted(n = n)

    /** The snackbar's 실행 취소. */
    fun undo(undo: Undo) {
        when (undo) {
            is Undo.Switch -> if (undo.group) setParticipating(undo.alarmId, undo.enabled) else setEnabled(undo.alarmId, undo.enabled)
            is Undo.Restore -> viewModelScope.launch {
                // Made again as new alarms, in the order they were deleted: scheduled here, moved to the account when signed in.
                val failed = undo.alarms.count { runCatching { alarms.savePersonal(it.copy(alarmId = null)) }.getOrNull() == null }
                if (failed > 0) toasts.emit(Toast(UiText.of(Res.string.app_undoFailed), null))
            }
        }
    }

    fun setEnabled(alarmId: String, enabled: Boolean) {
        viewModelScope.launch {
            val after = alarms.setEnabled(alarmId, enabled)
            val undo = Undo.Switch(alarmId, !enabled)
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
                        Undo.Switch(alarmId, !on, group = true),
                    )
                    ParticipationResult.NeedsConnection -> Toast(UiText.of(Res.string.offline_write), null)
                    ParticipationResult.Failed -> Toast(UiText.of(Res.string.app_toggleFailed), null)
                },
            )
        }
    }

    internal companion object {
        const val FILTER = "larmu.today.filter"
        const val SELECTION = "larmu.today.selection"
        const val SEP = "\n"
    }
}
