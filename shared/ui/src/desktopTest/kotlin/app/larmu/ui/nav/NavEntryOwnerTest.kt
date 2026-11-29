package app.larmu.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import app.larmu.ui.TestScreen
import app.larmu.ui.theme.AppText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A1 review M-a: every stack entry is a full owner — ViewModelStore, SavedStateRegistry with SavedStateHandle support
 * (restored after process death, dropped with the entry) and its own Lifecycle (top RESUMED, below it CREATED, gone
 * DESTROYED).
 */
@OptIn(ExperimentalTestApi::class)
class NavEntryOwnerTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    class Draft(val handle: SavedStateHandle, private val cleared: MutableList<String>, private val name: String) : ViewModel() {
        override fun onCleared() { cleared += name }
    }

    /**
     * Process death: the app's tree leaves the composition (its saved UI state is written out like an activity's saved
     * instance state) and comes back with nothing in memory — new activity ViewModelStore, new entry owners — at the
     * same position, so saved keys match.
     */
    private class Process {
        var alive by mutableStateOf(true)
    }

    @Composable
    private fun App(process: Process, cleared: MutableList<String>, onNav: (Navigator) -> Unit, onEntry: (NavEntry, Draft, Lifecycle) -> Unit) {
        val registry = remember { SaveableStateRegistry(null) { true } }
        CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
            val saved = rememberSaveableStateHolder()
            if (process.alive) saved.SaveableStateProvider("app") {
                val activity = remember { object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() } }
                DisposableEffect(activity) { onDispose { activity.viewModelStore.clear() } }
                CompositionLocalProvider(LocalViewModelStoreOwner provides activity) {
                    TestScreen {
                    val nav = rememberNavigator()
                    onNav(nav)
                    LarmuNavHost(nav) { entry ->
                        val draft = viewModel { Draft(createSavedStateHandle(), cleared, entry.route.key) }
                        onEntry(entry, draft, LocalLifecycleOwner.current.lifecycle)
                        AppText("${entry.route.key} ${draft.handle.get<String>("time") ?: "-"}")
                    }
                    }
                }
            }
        }
    }

    private fun androidx.compose.ui.test.SkikoComposeUiTest.die(process: Process) {
        process.alive = false
        waitForIdle()
        process.alive = true
        waitForIdle()
    }

    @Test fun savedStateHandlesWorkSurviveProcessDeathAndLeaveWithTheEntry() {
        val process = Process()
        val cleared = mutableListOf<String>()
        lateinit var nav: Navigator
        val drafts = mutableMapOf<String, Draft>()
        val lifecycles = mutableMapOf<String, Lifecycle>()
        runSkikoComposeUiTest(size = Size(400f, 800f), density = Density(1f)) {
            setContent { App(process, cleared, { nav = it }) { e, d, l -> drafts[e.id] = d; lifecycles[e.id] = l } }
            waitForIdle()
            nav.push(Route.Edit())
            waitForIdle()
            val edit = nav.top
            drafts.getValue(edit.id).handle["time"] = "07:30"
            assertEquals(Lifecycle.State.RESUMED, lifecycles.getValue(edit.id).currentState)
            assertEquals(Lifecycle.State.CREATED, lifecycles.getValue("tab:today").currentState, "the screen below the top is not started")

            die(process)
            assertEquals(edit.id, nav.top.id, "the stack came back")
            assertEquals("07:30", drafts.getValue(edit.id).handle.get<String>("time"), "the SavedStateHandle value came back")
            assertTrue(onAllNodes(androidx.compose.ui.test.hasText("edit 07:30")).fetchSemanticsNodes().isNotEmpty())

            val beforeBack = lifecycles.getValue(edit.id)
            nav.back()
            waitForIdle()
            assertEquals(Lifecycle.State.DESTROYED, beforeBack.currentState)
            assertTrue("edit" in cleared)
            assertEquals(Lifecycle.State.RESUMED, lifecycles.getValue("tab:today").currentState)
            nav.push(Route.Edit())
            waitForIdle()
            assertNull(drafts.getValue(nav.top.id).handle.get<String>("time"), "a new entry starts with an empty handle")

            die(process) // the removed entry's state is not saved either
            assertNull(drafts.getValue(nav.top.id).handle.get<String>("time"))
        }
    }

    private class FakeActivity : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        override val lifecycle: Lifecycle get() = registry
    }

    /**
     * A1 re-check R1: a configuration change destroys the activity but keeps its ViewModelStore, so the same entry
     * owners serve the new activity — they must follow it back to RESUMED instead of staying DESTROYED.
     */
    @Test fun keptEntriesFollowTheRecreatedActivity() {
        var activity by mutableStateOf(FakeActivity())
        val store = object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() }
        val nav = Navigator.start()
        val lifecycles = mutableMapOf<String, Lifecycle>()
        runSkikoComposeUiTest(size = Size(400f, 800f), density = Density(1f)) {
            setContent {
                CompositionLocalProvider(LocalViewModelStoreOwner provides store) {
                    val current = activity
                    key(current) { // the new activity composes its content afresh
                        TestScreen {
                            CompositionLocalProvider(LocalLifecycleOwner provides current) {
                                LarmuNavHost(nav) { entry ->
                                    lifecycles[entry.id] = LocalLifecycleOwner.current.lifecycle
                                    AppText(entry.route.key)
                                }
                            }
                        }
                    }
                }
            }
            waitForIdle()
            nav.push(Route.Settings)
            waitForIdle()
            val top = lifecycles.getValue(nav.top.id)
            assertEquals(Lifecycle.State.RESUMED, top.currentState)

            activity.registry.currentState = Lifecycle.State.DESTROYED // rotation: the old activity goes
            assertEquals(Lifecycle.State.CREATED, top.currentState, "a kept entry is not destroyed with the activity")
            activity = FakeActivity()
            waitForIdle()
            assertSame(top, lifecycles.getValue(nav.top.id), "the same owner serves the new activity")
            assertEquals(Lifecycle.State.RESUMED, top.currentState)
            assertEquals(Lifecycle.State.CREATED, lifecycles.getValue("tab:today").currentState)

            activity.registry.currentState = Lifecycle.State.STARTED // paused: the top follows, still collecting
            assertEquals(Lifecycle.State.STARTED, top.currentState)
        }
    }
}
