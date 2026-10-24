package app.larmu.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.SAVED_STATE_REGISTRY_OWNER_KEY
import androidx.lifecycle.SavedStateViewModelFactory
import androidx.lifecycle.VIEW_MODEL_STORE_OWNER_KEY
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.enableSavedStateHandles
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.savedstate.SavedState
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.compose.LocalSavedStateRegistryOwner
import androidx.savedstate.savedState

/**
 * What one stack entry is to the screen inside it (A1 review M-a): its ViewModelStore, its Lifecycle (the top follows
 * the activity, CREATED below it and while the activity is recreated, DESTROYED once it left the stack) and its SavedStateRegistry, so a screen ViewModel can use
 * `createSavedStateHandle()` and get the values back after process death. Created by [EntryStores] (activity scope,
 * so a configuration change keeps it) and restored once from the entry's saved UI state.
 */
internal class NavEntryOwner(val id: String) :
    ViewModelStoreOwner, LifecycleOwner, SavedStateRegistryOwner, HasDefaultViewModelProviderFactory {
    override val viewModelStore = ViewModelStore()
    private val registry = LifecycleRegistry.createUnsafe(this)
    override val lifecycle: Lifecycle get() = registry
    private val controller = SavedStateRegistryController.create(this)
    override val savedStateRegistry: SavedStateRegistry get() = controller.savedStateRegistry
    override val defaultViewModelProviderFactory: ViewModelProvider.Factory = SavedStateViewModelFactory()
    override val defaultViewModelCreationExtras: CreationExtras
        get() = MutableCreationExtras().apply {
            this[SAVED_STATE_REGISTRY_OWNER_KEY] = this@NavEntryOwner
            this[VIEW_MODEL_STORE_OWNER_KEY] = this@NavEntryOwner
        }
    private var restored = false

    init {
        controller.performAttach()
        enableSavedStateHandles()
    }

    /** Once per owner, before any ViewModel of the entry is created. */
    fun restore(state: SavedState?) {
        if (restored) return
        controller.performRestore(state)
        restored = true
        registry.currentState = Lifecycle.State.CREATED
    }

    fun save(): SavedState = savedState().also { controller.performSave(it) }

    /** Between CREATED and RESUMED: only [destroy] ends an owner. */
    fun moveTo(state: Lifecycle.State) {
        if (!restored || registry.currentState == Lifecycle.State.DESTROYED) return
        registry.currentState = state.coerceAtLeast(Lifecycle.State.CREATED)
    }

    fun destroy() {
        if (restored) registry.currentState = Lifecycle.State.DESTROYED
        viewModelStore.clear()
    }
}

/** One owner per entry, kept in an activity-scoped ViewModel so configuration changes keep them. */
internal class EntryStores : ViewModel() {
    private val owners = mutableMapOf<String, NavEntryOwner>()
    private var stack: Set<String> = emptySet()
    private var top: String? = null
    private var parent: Lifecycle.State = Lifecycle.State.CREATED // until the host reports the activity

    fun owner(id: String, restore: (NavEntryOwner) -> Unit): NavEntryOwner = owners.getOrPut(id) { NavEntryOwner(id).also(restore) }

    /** The top follows the activity; every other entry, in the stack or still animating out, stays CREATED. */
    fun target(id: String): Lifecycle.State = if (id == top && id in stack) parent else Lifecycle.State.CREATED

    /**
     * A destroyed activity counts as CREATED (A1 re-check R1): on a configuration change the activity goes but this
     * store and its owners stay for the new one. Only [retainOnly] and [clearAll] (store cleared) destroy owners.
     */
    fun update(stack: Set<String>, top: String, parent: Lifecycle.State) {
        this.stack = stack; this.top = top; this.parent = parent.coerceAtLeast(Lifecycle.State.CREATED)
        owners.values.forEach { it.moveTo(target(it.id)) }
    }

    fun apply(owner: NavEntryOwner) = owner.moveTo(target(owner.id))

    fun topState(): Lifecycle.State? = top?.let { owners[it]?.lifecycle?.currentState }

    /** The stack's route keys, bottom to top, as the host last saw them (test support only). */
    var routeKeys: List<String> = emptyList()

    /** Destroys entries not in [alive] (tab roots stay), forgetting their saved UI state too. */
    fun retainOnly(alive: Set<String>, forget: (String) -> Unit) {
        val gone = owners.keys.filter { it !in alive && !it.startsWith("tab:") }
        for (id in gone) { owners.remove(id)?.destroy(); forget(id) }
    }

    fun clearAll() { owners.values.forEach { it.destroy() }; owners.clear() }

    override fun onCleared() = clearAll()
}

private const val SAVED_KEY = "larmu.nav.entry"

/** Provides the entry's owner to the screen, restoring it from (and saving it into) the entry's saved UI state. */
@Composable
internal fun ProvideEntryOwner(entry: NavEntry, stores: EntryStores, content: @Composable () -> Unit) {
    val saveable = LocalSaveableStateRegistry.current
    val owner = stores.owner(entry.id) { it.restore(saveable?.consumeRestored(SAVED_KEY) as? SavedState) }
    DisposableEffect(owner, saveable) {
        val provided = saveable?.registerProvider(SAVED_KEY) { owner.save() }
        onDispose { provided?.unregister() }
    }
    SideEffect { stores.apply(owner) }
    CompositionLocalProvider(
        LocalViewModelStoreOwner provides owner,
        LocalLifecycleOwner provides owner,
        LocalSavedStateRegistryOwner provides owner,
        content = content,
    )
}
