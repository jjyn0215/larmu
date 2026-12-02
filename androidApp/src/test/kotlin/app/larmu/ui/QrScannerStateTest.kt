package app.larmu.ui

import app.larmu.ui.ScannerState.Show
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Q2 review 3: what the scanner shows from the camera permission and the camera — never an empty screen once answered. */
class QrScannerStateTest {
    @Test fun askedOnceThenTheAnswerShows() {
        val fresh = ScannerState.start(granted = false)
        assertTrue(fresh.shouldAsk); assertEquals(Show.WAITING, fresh.show)
        assertEquals(Show.CAMERA, fresh.answered(true).show)
        val refused = fresh.answered(false)
        assertEquals(Show.DENIED, refused.show); assertFalse(refused.shouldAsk)
        // Granted later in the system settings: the camera on return.
        assertEquals(Show.CAMERA, refused.resumed(true).show)
    }

    @Test fun takenBackWhileAwayIsRefusedNotEmpty() {
        val granted = ScannerState.start(granted = true)
        assertFalse(granted.shouldAsk); assertEquals(Show.CAMERA, granted.show)
        val revoked = granted.resumed(false)
        assertEquals(Show.DENIED, revoked.show); assertFalse(revoked.shouldAsk, "not asked again on its own")
        // A resume while the first request is still up changes nothing.
        assertEquals(Show.WAITING, ScannerState.start(granted = false).resumed(false).show)
    }

    @Test fun aCameraThatCannotOpenSaysTheSystemCameraWorks() {
        assertEquals(Show.DENIED, ScannerState.start(granted = true).failed().show)
    }
}
