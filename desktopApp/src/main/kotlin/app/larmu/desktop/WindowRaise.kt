package app.larmu.desktop

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.swing.SwingUtilities

/**
 * Requests to bring the main window to the front — a later start of the app, the tray's 열기 — counted on the EDT, where Compose
 * reads window state (review 2-6: the single-instance listener runs on its own thread). Each request counts, also while the
 * window is already shown: behind other windows or minimized, it comes to the front again.
 */
class WindowRaise {
    private val count = MutableStateFlow(0)
    val requests: StateFlow<Int> = count.asStateFlow()

    /** Whether the last request was counted on the EDT (tests). */
    @Volatile internal var lastOnEdt = false
        private set

    /** The launch of the start that asked last, until the window takes it ([takeStartupId]). EDT only. */
    private var startupId: String? = null

    /** [startupId]: a later start's launch (its startup ID), which lets the window manager bring the window forward. */
    fun request(startupId: String? = null) = SwingUtilities.invokeLater {
        lastOnEdt = SwingUtilities.isEventDispatchThread()
        this.startupId = startupId
        count.value++
    }

    /** The last request's startup ID, once (the launch is ended with it). On the EDT. */
    fun takeStartupId(): String? = startupId.also { startupId = null }
}
