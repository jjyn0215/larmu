package app.larmu.ui

import app.larmu.ui.platform.AndroidBackPort
import org.junit.Test
import kotlin.test.assertTrue

/**
 * 2026-11-30 decision: on Android the system draws the back gesture's edge arrow, so the app draws none of its own (two
 * showed on redroid). The screen host reads this from the port; desktop keeps the app's arrow.
 */
class AndroidBackPortTest {
    @Test fun theSystemDrawsTheBackArrow() {
        assertTrue(AndroidBackPort().drawsBackArrow, "the app's own arrow would show beside the system's")
    }
}
