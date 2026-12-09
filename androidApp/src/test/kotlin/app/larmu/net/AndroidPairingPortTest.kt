package app.larmu.net

import app.larmu.client.ApiResult
import app.larmu.shared.protocol.ApiError
import app.larmu.shared.protocol.ApiStatus
import app.larmu.shared.protocol.PairingPreview
import app.larmu.shared.protocol.Platform
import app.larmu.ui.platform.PcApproval
import app.larmu.ui.platform.PcLookup
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.datetime.Instant

/** M10 Q2: what each server answer to a pairing preview or approval means on the phone's screen (a browser's too, web-qr). */
class AndroidPairingPortTest {
    private fun failure(status: Int?, code: String) =
        ApiResult.Failure(status, ApiStatus.of(status), code, status?.let { ApiError(code, "error.${code.lowercase()}", "r") })

    @Test fun previewAnswers() {
        assertEquals(PcLookup.NotFound, AndroidPairingPort.lookupOf(failure(404, "PAIRING_NOT_FOUND")))
        assertEquals(PcLookup.Expired, AndroidPairingPort.lookupOf(failure(410, "PAIRING_EXPIRED")))
        assertEquals(PcLookup.InUse, AndroidPairingPort.lookupOf(failure(409, "PAIRING_IN_USE")))
        assertEquals(PcLookup.NeedsConnection, AndroidPairingPort.lookupOf(failure(null, ApiResult.NO_ANSWER)))
        assertEquals(PcLookup.SignedOut, AndroidPairingPort.lookupOf(failure(401, ApiStatus.SESSION_REVOKED)))
        assertEquals(PcLookup.Failed, AndroidPairingPort.lookupOf(failure(403, "PAIRING_APPROVER_UNSUPPORTED")))
        assertEquals(PcLookup.Failed, AndroidPairingPort.lookupOf(failure(429, "RATE_LIMITED")))
    }

    @Test fun aBrowserIsToldApartFromAPc() {
        val at = Instant.parse("2026-12-09T00:00:00Z")
        val pc = PairingPreview("p-1", Platform.DESKTOP, "office-pc", "Ubuntu 24.04 LTS", "0.1.1", at, at, sameNetwork = true, codeChoices = listOf("07", "41", "93"))
        val pcRequest = AndroidPairingPort.requestOf(pc)
        assertFalse(pcRequest.browser); assertFalse(pcRequest.otherNetwork)
        assertEquals("Ubuntu 24.04 LTS", pcRequest.os); assertEquals(listOf("07", "41", "93"), pcRequest.codes)
        val web = AndroidPairingPort.requestOf(pc.copy(platform = Platform.WEB, displayName = "Chrome (Windows)", osVersion = null, appVersion = null, sameNetwork = false))
        assertTrue(web.browser); assertTrue(web.otherNetwork)
        assertEquals("Chrome (Windows)", web.name)
    }

    @Test fun approvalAnswers() {
        assertEquals(PcApproval.LimitReached, AndroidPairingPort.approvalOf(failure(422, "DEVICE_LIMIT_EXCEEDED")))
        assertEquals(PcApproval.CodeMismatch, AndroidPairingPort.approvalOf(failure(422, "PAIRING_CODE_MISMATCH")))
        assertEquals(PcApproval.Expired, AndroidPairingPort.approvalOf(failure(410, "PAIRING_EXPIRED")))
        assertEquals(PcApproval.InUse, AndroidPairingPort.approvalOf(failure(409, "PAIRING_IN_USE")))
        assertEquals(PcApproval.NeedsConnection, AndroidPairingPort.approvalOf(failure(null, ApiResult.NO_ANSWER)))
        assertEquals(PcApproval.Failed, AndroidPairingPort.approvalOf(failure(409, "PLATFORM_MISMATCH")))
    }
}
