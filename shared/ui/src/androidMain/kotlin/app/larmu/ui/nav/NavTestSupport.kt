package app.larmu.ui.nav

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory

/**
 * Test support for androidApp's Robolectric tests on the real MainActivity (A1 re-check R1: recreation): the lifecycle
 * state of the top stack entry the host keeps in this activity's ViewModelStore, null before the host ran. Screens
 * read their own `LocalLifecycleOwner`; app code has no use for this.
 */
fun ViewModelStoreOwner.topNavEntryLifecycleState(): Lifecycle.State? =
    ViewModelProvider.create(viewModelStore, viewModelFactory { initializer { EntryStores() } })[EntryStores::class].topState()
