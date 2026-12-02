package app.larmu.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/**
 * A destination of the app (design/final screen keys). [key] is stable text, saved across process death; screens that
 * later A tasks add (result, conflict, group, invite, devices, …) become new cases with their own key.
 */
sealed interface Route {
    val key: String

    data object Today : Route { override val key = "today" }
    data object Together : Route { override val key = "together" }
    data object History : Route { override val key = "history" }
    data object Settings : Route { override val key = "settings" }

    /** Alarm editor; [alarmId] null = new alarm (FAB). [reedit]: 다시 편집 from its 409 comparison (my edit, on its original base). */
    data class Edit(val alarmId: String? = null, val reedit: Boolean = false) : Route {
        override val key = if (alarmId == null) "edit" else if (reedit) "reedit/$alarmId" else "edit/$alarmId"
    }

    /**
     * 저장 결과 (design `result`): after saving [alarmId], [updated] = an edit rather than a new alarm, [first] = the first
     * alarm saved on this device (then readiness is offered). Opened over 오늘 ([Navigator.resetTo]).
     */
    data class Result(val alarmId: String, val updated: Boolean = false, val first: Boolean = false) : Route {
        override val key = "result/${if (updated) "u" else "c"}${if (first) "f" else ""}/$alarmId"
    }

    /** 그룹 (design `group`): one group's members, alarms and my settings in it (A6); [fresh] right after making it. */
    data class Group(val groupId: String, val fresh: Boolean = false) : Route { override val key = "${if (fresh) "group-fresh" else "group"}/$groupId" }

    /** 멤버와 역할 (design `members`). */
    data class Members(val groupId: String) : Route { override val key = "members/$groupId" }

    /** 보내기 대기 (design `result` kind `draftQueued`·`draftQueuedNew`): a group schedule change kept as a draft (A6). */
    data class DraftResult(val alarmId: String, val isNew: Boolean) : Route { override val key = "draft/${if (isNew) "n" else "c"}/$alarmId" }

    /** 충돌 (design `conflict`, I3-5): the 409 comparison kept for [alarmId]. */
    data class Conflict(val alarmId: String) : Route { override val key = "conflict/$alarmId" }

    /** 기기 (design `devices`, A8). */
    data object Devices : Route { override val key = "devices" }

    /** 내 데이터 (design `data`, A8). */
    data object Data : Route { override val key = "data" }

    /** 오픈소스 라이선스 (docs/sound-plan.md 1.3): the alarm sounds' makers and the libraries the app ships. */
    data object Licenses : Route { override val key = "licenses" }

    /** 계정 삭제 (design `delete`, A8). */
    data object DeleteAccount : Route { override val key = "delete" }

    /** 그룹 만들기 (design `group-new`). */
    data object GroupNew : Route { override val key = "group-new" }

    /**
     * 초대 (design `invite`) for the link held as [ref] in [InviteTokens]: the token itself never goes into a route key, the
     * saved state or a log. After process death the reference finds nothing and the screen asks to open the link again.
     */
    data class Invite(val ref: String) : Route { override val key = "invite/$ref" }

    /**
     * M10 PC에서 로그인: the camera ([ref] null) or a scanned or opened QR held as [ref] in [PairingTokens] (the token never goes
     * into a route key either).
     */
    data class PcSignIn(val ref: String? = null) : Route { override val key = if (ref == null) "pc-signin" else "pc-signin/$ref" }

    companion object {
        /** Tab bar order: 오늘 · 함께 · 기록. */
        val tabs: List<Route> = listOf(Today, Together, History)

        fun parse(key: String): Route? = when {
            key == Today.key -> Today
            key == Together.key -> Together
            key == History.key -> History
            key == Settings.key -> Settings
            key == "edit" -> Edit()
            key.startsWith("edit/") -> Edit(key.removePrefix("edit/").ifEmpty { null })
            key == GroupNew.key -> GroupNew
            key == Devices.key -> Devices
            key == Data.key -> Data
            key == Licenses.key -> Licenses
            key == DeleteAccount.key -> DeleteAccount
            key.startsWith("group/") -> key.removePrefix("group/").takeIf { it.isNotEmpty() }?.let { Group(it) }
            key.startsWith("group-fresh/") -> key.removePrefix("group-fresh/").takeIf { it.isNotEmpty() }?.let { Group(it, fresh = true) }
            key.startsWith("members/") -> key.removePrefix("members/").takeIf { it.isNotEmpty() }?.let(::Members)
            key.startsWith("draft/") -> key.removePrefix("draft/").split('/', limit = 2).takeIf { it.size == 2 && it[1].isNotEmpty() }?.let { (k, id) -> DraftResult(id, k == "n") }
            key.startsWith("invite/") -> key.removePrefix("invite/").takeIf { it.isNotEmpty() }?.let(::Invite)
            key == "pc-signin" -> PcSignIn()
            key.startsWith("pc-signin/") -> key.removePrefix("pc-signin/").takeIf { it.isNotEmpty() }?.let { PcSignIn(it) }
            key.startsWith("result/") -> key.removePrefix("result/").split('/', limit = 2).takeIf { it.size == 2 && it[1].isNotEmpty() }?.let { (flags, id) ->
                Result(id, updated = flags.startsWith("u"), first = flags.endsWith("f"))
            }
            else -> null
        }
    }
}

val Route.tabIndex: Int get() = Route.tabs.indexOf(this)
val Route.isTab: Boolean get() = tabIndex >= 0

/** One screen on the stack. Tab roots have fixed ids (`tab:<key>`), so their saved state outlives tab switches. */
@Immutable
class NavEntry internal constructor(val id: String, val route: Route) {
    val isTabRoot: Boolean get() = id == tabId(route)

    override fun equals(other: Any?) = other is NavEntry && other.id == id
    override fun hashCode() = id.hashCode()
    override fun toString() = "NavEntry($id, ${route.key})"

    internal companion object {
        fun tabId(route: Route) = "tab:${route.key}"
    }
}

/** How the stack last changed; the host picks the screen transition from it (design/final 모션: push · pop · tab). */
enum class NavChange { NONE, PUSH, POP, TAB }

/** What an outside entry did ([Navigator.enter]). */
enum class EntryOutcome {
    OPENED,
    /** It was already showing. */
    ALREADY_OPEN,
    /** Screens are open over the tab root: they stay, and the entry's tab is under them (shown once they close). */
    UNDER_OPEN_SCREENS,
}

/**
 * The back stack (design/final js/mobile.js `M.go`/`M.back`): a tab root at the bottom, pushed screens above it.
 * Switching tabs clears the pushed screens. Back pops a screen, then returns from 함께/기록 to 오늘; at the 오늘 root it
 * is not handled, so the system takes the app home (its own predictive back-to-home animation).
 */
@Stable
class Navigator internal constructor(initial: List<NavEntry>, private var nextId: Long) {
    /**
     * The whole stack and how it last changed as one immutable value, so every change is one plain state write: atomic for
     * readers, and never a nested snapshot applied on the caller's thread — whose apply observers then ran right there and,
     * with a UI thread applying at the same time, could take Compose's locks in the other order (desktop test deadlock,
     * 2026-11-30). Changes come from the UI thread (back, taps, effects).
     */
    @Immutable
    private class State(val entries: List<NavEntry>, val lastChange: NavChange)

    private var state by mutableStateOf(State(initial.toList(), NavChange.NONE))
    private val tabRoots = Route.tabs.associateWith { NavEntry(NavEntry.tabId(it), it) }

    /** Bottom (tab root) to top. */
    val backStack: List<NavEntry> get() = state.entries
    val top: NavEntry get() = state.entries.last()
    val currentTab: Route get() = state.entries.first().route

    val lastChange: NavChange get() = state.lastChange

    private fun change(entries: List<NavEntry>, change: NavChange) {
        state = State(entries, change)
    }

    /** Something to go back to inside the app (else the system handles back: home). */
    val canGoBack: Boolean get() = state.entries.size > 1 || currentTab != Route.Today

    /** Where back leads: the screen below, or the 오늘 root from another tab root. */
    fun backTarget(): NavEntry? {
        val entries = state.entries
        return when {
            entries.size > 1 -> entries[entries.size - 2]
            currentTab != Route.Today -> tabRoot(Route.Today)
            else -> null
        }
    }

    fun navigate(route: Route) {
        if (route.isTab) selectTab(route) else push(route)
    }

    fun push(route: Route) {
        require(!route.isTab) { "tabs are selected, not pushed: $route" }
        change(state.entries + NavEntry("e${nextId++}", route), NavChange.PUSH)
    }

    /** The top screen gives way to [route] (그룹 만들기 → the group, 초대 → the group joined): back skips the one replaced. */
    fun replace(route: Route) {
        require(!route.isTab && state.entries.size > 1) { "only a pushed screen is replaced: $route" }
        change(state.entries.dropLast(1) + NavEntry("e${nextId++}", route), NavChange.PUSH)
    }

    /**
     * 오늘 with [route] on top, whatever was open (design: a save ends the editor with `stack = [today]` and shows the
     * result). One atomic change; the host shows it as a push.
     */
    fun resetTo(route: Route) {
        require(!route.isTab) { "tabs are selected: $route" }
        change(listOf(tabRoot(Route.Today), NavEntry("e${nextId++}", route)), NavChange.PUSH)
    }

    /** One atomic change: readers never see the stack empty between clearing and adding the root. */
    fun selectTab(tab: Route) {
        require(tab.isTab) { "not a tab: $tab" }
        if (state.entries.size == 1 && currentTab == tab) return
        change(listOf(tabRoot(tab)), if (currentTab != tab) NavChange.TAB else NavChange.POP)
    }

    /**
     * An outside entry (O9) on top of whatever stack is there (restored or live). It never closes an open screen (A5 review
     * M1: MainActivity is exported, so any app can send one while the editor holds a draft): a tab route switches to that
     * tab when only a tab root shows, else it goes under the open screens — they close onto it; a screen route is pushed
     * unless it is already on top.
     */
    fun enter(route: Route): EntryOutcome {
        if (!route.isTab) {
            if (top.route == route) return EntryOutcome.ALREADY_OPEN
            push(route)
            return EntryOutcome.OPENED
        }
        if (state.entries.size == 1) {
            if (route == currentTab) return EntryOutcome.ALREADY_OPEN
            selectTab(route)
            return EntryOutcome.OPENED
        }
        // The same entries above, so their saved state (an editor's draft) stays; what shows does not change.
        if (route != currentTab) change(listOf(tabRoot(route)) + state.entries.drop(1), state.lastChange)
        return EntryOutcome.UNDER_OPEN_SCREENS
    }

    /** Back inside the app; false when there is nothing to go back to (오늘 root). */
    fun back(): Boolean = when {
        state.entries.size > 1 -> { change(state.entries.dropLast(1), NavChange.POP); true }
        currentTab != Route.Today -> { selectTab(Route.Today); true }
        else -> false
    }

    internal fun tabRoot(tab: Route): NavEntry = tabRoots.getValue(tab)

    internal fun save(): List<String> = listOf(nextId.toString()) + state.entries.map { "${it.id}|${it.route.key}" }

    companion object {
        fun start(tab: Route = Route.Today): Navigator {
            require(tab.isTab)
            return Navigator(listOf(NavEntry(NavEntry.tabId(tab), tab)), 1)
        }

        internal fun restore(saved: List<String>): Navigator? {
            val next = saved.firstOrNull()?.toLongOrNull() ?: return null
            val restored = saved.drop(1).map { line ->
                val id = line.substringBefore('|')
                val route = Route.parse(line.substringAfter('|')) ?: return null
                NavEntry(id, route)
            }
            if (restored.isEmpty() || !restored.first().isTabRoot || restored.drop(1).any { it.route.isTab }) return null
            return Navigator(restored, next)
        }

        val Saver: Saver<Navigator, Any> = listSaver(save = { it.save() }, restore = { restore(it) ?: start() })
    }
}

/** The app's back stack, kept across configuration changes and process death. */
@Composable
fun rememberNavigator(start: Route = Route.Today): Navigator = rememberSaveable(saver = Navigator.Saver) { Navigator.start(start) }
