package app.larmu.ui.together

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.larmu.shared.protocol.GroupRole
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.platform.GroupOccurrence
import app.larmu.ui.platform.GroupResult
import app.larmu.ui.platform.GroupView
import app.larmu.ui.platform.GroupsPort
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.app_share_off
import app.larmu.ui.resources.app_editor_saveFailed
import app.larmu.ui.resources.gd_notEmpty
import app.larmu.ui.resources.offline_write
import app.larmu.ui.resources.own_closeRefused
import app.larmu.ui.resources.own_noOne
import app.larmu.ui.resources.own_notAvailable
import app.larmu.ui.resources.share_onToast
import app.larmu.ui.text.UiText
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource

/**
 * One group for its screens (A6, design `group`·`members`): the group as the server has it, and what this member does in it —
 * responses shared or not, roles and the hand-over (Owner), leaving, deleting it when alone (Owner, PRD rev 13). Every write is
 * the server's: offline it says so and changes nothing, except turning sharing off, which the port takes at once like a
 * revoke. Holds the app-lifetime port only.
 */
class GroupViewModel(private val groups: GroupsPort, private val groupId: String) : ViewModel() {
    sealed interface Load {
        data object Loading : Load
        data class Ready(val view: GroupView) : Load
        /** Not a member any more (left, removed, deleted) or not signed in: the screen goes back. */
        data object Gone : Load
        data object Failed : Load
    }

    sealed interface Event {
        data class Say(val text: UiText) : Event
        /** Left (handed over, closed it) or deleted it: back to 함께 with [text]. */
        data class Left(val text: UiText) : Event
        /**
         * Pick again: the member chosen to take over is no longer there (D1, 422 SUCCESSOR_NOT_AVAILABLE), or someone can take
         * over after all, so it is not closed (PRD rev 13, 422 ARCHIVE_NOT_ALLOWED).
         */
        data object PickAgain : Event
    }

    /** Who the Owner's leave sheet names: still asking, [To] someone, [NoOne] can take over (it would close), or not known. */
    sealed interface Successor {
        data object Asking : Successor
        data class To(val userId: String) : Successor
        data object NoOne : Successor
        data object Unknown : Successor
    }

    private val state = MutableStateFlow<Load>(Load.Loading)
    val load: StateFlow<Load> = state.asStateFlow()
    private val events = MutableSharedFlow<Event>(extraBufferCapacity = 4)
    val messages: SharedFlow<Event> = events.asSharedFlow()
    /** The automatic successor the Owner's leave screens show. */
    private val successor = MutableStateFlow<Successor>(Successor.Asking)
    val autoSuccessor: StateFlow<Successor> = successor.asStateFlow()
    /** Today's occurrences with the responses I may see (D4); empty until read, or when it cannot be. */
    private val occ = MutableStateFlow<List<GroupOccurrence>>(emptyList())
    val occurrences: StateFlow<List<GroupOccurrence>> = occ.asStateFlow()

    init { reload() }

    fun reload() {
        viewModelScope.launch { load() }
    }

    private var resumedOnce = false

    /**
     * The screen came to the front again (A6 review High-2): another screen of the group (멤버와 역할 has its own model) or
     * another member may have changed it — read it again. The first resume is the first read.
     */
    fun resumed() {
        if (resumedOnce) reload() else resumedOnce = true
    }

    private suspend fun load() {
        val r = groups.group(groupId)
        // Keep what shows while a read again fails (offline): only a first read that fails is Failed.
        state.value = when (r) {
            is GroupResult.Ok -> Load.Ready(r.value)
            GroupResult.SignedOut -> Load.Gone
            is GroupResult.Failed -> if (r.code == "NOT_FOUND" || r.code == "NOT_A_MEMBER") Load.Gone else state.value.takeIf { it is Load.Ready } ?: Load.Failed
            else -> state.value.takeIf { it is Load.Ready } ?: Load.Failed
        }
        if (state.value is Load.Ready) (groups.occurrences(groupId) as? GroupResult.Ok)?.let { occ.value = it.value }
    }

    private val view: GroupView? get() = (state.value as? Load.Ready)?.view

    /** On only after the explanation sheet and online; off at once. */
    fun setSharing(on: Boolean) {
        viewModelScope.launch {
            when (val r = groups.setSharing(groupId, on)) {
                is GroupResult.Ok -> {
                    view?.let { state.value = Load.Ready(it.copy(group = r.value)) }
                    say(UiText.of(if (on) Res.string.share_onToast else Res.string.app_share_off))
                    (groups.occurrences(groupId) as? GroupResult.Ok)?.let { occ.value = it.value } // my row shows or hides
                }
                else -> fail(r)
            }
        }
    }

    /** Owner: another member's role; [GroupRole.OWNER] hands the group over at once. */
    fun setRole(userId: String, role: GroupRole, onDone: () -> Unit = {}) {
        val name = view?.members?.firstOrNull { it.userId == userId }?.displayName ?: return
        viewModelScope.launch {
            when (val r = groups.setRole(groupId, userId, role)) {
                is GroupResult.Ok -> {
                    state.value = Load.Ready(r.value)
                    onDone()
                    say(if (role == GroupRole.OWNER) LarmuText.app_own_transferred(name = name) else LarmuText.role_changed(name = name, role = UiText.of(role.label)))
                }
                else -> fail(r)
            }
        }
    }

    /** For the Owner's leave screens: ask the server once who would take over. */
    fun loadSuccessor() {
        successor.value = Successor.Asking
        viewModelScope.launch { readSuccessor() }
    }

    private suspend fun readSuccessor() {
        successor.value = when (val r = groups.successor(groupId)) {
            is GroupResult.Ok -> r.value?.let { Successor.To(it) } ?: Successor.NoOne
            else -> Successor.Unknown
        }
    }

    /** [to]: the member shown on the confirmation (the automatic one is named too, D1); [archive]: no one can, close it. */
    fun leave(to: String?, archive: Boolean) {
        val v = view ?: return
        val toName = to?.let { id -> v.members.firstOrNull { it.userId == id }?.displayName }
        viewModelScope.launch {
            when (val r = groups.leave(groupId, to, archive)) {
                is GroupResult.Ok -> events.emit(Event.Left(when {
                    archive || (v.group.role == GroupRole.OWNER && toName == null) -> LarmuText.leave_archivedToast(name = v.group.name)
                    toName != null -> LarmuText.leave_toastHanded(name = v.group.name, to = toName)
                    else -> LarmuText.leave_toast(name = v.group.name)
                }))
                GroupResult.SuccessorGone -> pickAgain(Res.string.own_notAvailable)
                // 422 ARCHIVE_NOT_ALLOWED: someone can take over now (PRD rev 13) — they are named when picking again.
                is GroupResult.Failed -> if (r.code == "ARCHIVE_NOT_ALLOWED") pickAgain(Res.string.own_closeRefused) else fail(r)
                else -> fail(r)
            }
        }
    }

    /**
     * Who is still there is the server's — read it, and who would take over, before picking again. No one else left (review M4):
     * no pick — the group screen stays, now offering 그룹 삭제.
     */
    private suspend fun pickAgain(why: StringResource) {
        load()
        val now = view ?: return
        if (now.members.none { !it.me }) { say(UiText.of(Res.string.own_noOne)); return }
        say(UiText.of(why))
        readSuccessor()
        events.emit(Event.PickAgain)
    }

    /** The Owner alone deletes the group (PRD rev 13); someone who joined meanwhile is shown (read again) instead. */
    fun delete() {
        val v = view ?: return
        viewModelScope.launch {
            when (val r = groups.delete(groupId)) {
                is GroupResult.Ok -> events.emit(Event.Left(LarmuText.gd_toast(name = v.group.name)))
                is GroupResult.Failed -> if (r.code == "GROUP_NOT_EMPTY") { say(UiText.of(Res.string.gd_notEmpty)); load() } else fail(r)
                else -> fail(r)
            }
        }
    }

    /**
     * A refused write (403, 404, 409, 422 — web W3) reads the group again, so what shows is the server's; offline it only
     * says why.
     */
    private suspend fun fail(r: GroupResult<*>) {
        say(UiText.of(if (r == GroupResult.NeedsConnection) Res.string.offline_write else Res.string.app_editor_saveFailed))
        if (r is GroupResult.Failed) load()
    }

    private suspend fun say(text: UiText) = events.emit(Event.Say(text))
}
