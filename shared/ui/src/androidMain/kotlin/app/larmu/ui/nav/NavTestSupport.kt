package app.larmu.ui.nav

import androidx.annotation.VisibleForTesting
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory

/**
 * Test support for androidApp's Robolectric tests on the real MainActivity (A1 re-check R1: recreation): the lifecycle
 * state of the top stack entry the host keeps in this activity's ViewModelStore, null before the host ran. Screens
 * read their own `LocalLifecycleOwner`; nothing in the app calls this. It is in the release dex until R8 is on
 * (m4-m5-plan O5 checks that R8 drops it).
 */
@VisibleForTesting
fun ViewModelStoreOwner.topNavEntryLifecycleState(): Lifecycle.State? =
    ViewModelProvider.create(viewModelStore, viewModelFactory { initializer { EntryStores() } })[EntryStores::class].topState()

/** Same support: the route keys of the stack, bottom to top (O9 entry tests); empty before the host ran. */
@VisibleForTesting
fun ViewModelStoreOwner.navRouteKeys(): List<String> =
    ViewModelProvider.create(viewModelStore, viewModelFactory { initializer { EntryStores() } })[EntryStores::class].routeKeys
