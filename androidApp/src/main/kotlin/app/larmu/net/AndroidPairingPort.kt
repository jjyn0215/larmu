package app.larmu.net

import app.larmu.client.ApiResult
import app.larmu.client.newIdempotencyKey
import app.larmu.shared.protocol.PairingApprove
import app.larmu.ui.platform.PairingPort
import app.larmu.ui.platform.PcApproval
import app.larmu.ui.platform.PcLookup
import app.larmu.ui.platform.PcRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * M10 QR sign-in on this phone (docs/m10-linux-plan.md 5.1): the PC's request looked up, approved or declined with this
 * account's session over [app.larmu.client.LarmuApi]. The token is the QR's; it is sent to this app's own API only.
 */
class AndroidPairingPort(private val network: AndroidNetwork.Graph) : PairingPort {
    private val api get() = network.api

    override suspend fun preview(qrToken: String): PcLookup = withContext(Dispatchers.IO) {
        if (network.store.session.value == null) return@withContext PcLookup.SignedOut
        when (val r = api.previewPairing(qrToken)) {
            is ApiResult.Ok -> PcLookup.Found(r.value.let {
                PcRequest(it.pairingId, it.displayName, it.osVersion, it.requestedAt, it.expiresAt, otherNetwork = !it.sameNetwork, codes = it.codeChoices)
            })
            is ApiResult.Failure -> lookupOf(r)
        }
    }

    override suspend fun approve(qrToken: String, code: String, alarms: Boolean): PcApproval = withContext(Dispatchers.IO) {
        if (network.store.session.value == null) return@withContext PcApproval.Failed
        when (val r = api.approvePairing(PairingApprove(qrToken, code, alarms), newIdempotencyKey())) {
            // The PC joins the device list once it completes; the devices screen reads it again then (SSE/its own refresh).
            is ApiResult.Ok -> PcApproval.Done.also { network.devices.refresh() }
            is ApiResult.Failure -> approvalOf(r)
        }
    }

    /** In the network's own scope: the screen is gone by the time the answer comes (or none: the request ends on its own). */
    override fun decline(pairingId: String) {
        if (network.store.session.value == null) return
        network.scope.launch(Dispatchers.IO) { api.rejectPairing(pairingId, newIdempotencyKey()) }
    }

    companion object {
        internal fun lookupOf(f: ApiResult.Failure): PcLookup = when {
            f.revokedSession -> PcLookup.SignedOut
            f.status == null -> PcLookup.NeedsConnection
            f.code == "PAIRING_IN_USE" -> PcLookup.InUse
            f.status == 404 -> PcLookup.NotFound
            f.status == 410 -> PcLookup.Expired
            else -> PcLookup.Failed
        }

        internal fun approvalOf(f: ApiResult.Failure): PcApproval = when {
            f.status == null -> PcApproval.NeedsConnection
            f.code == "DEVICE_LIMIT_EXCEEDED" -> PcApproval.LimitReached
            f.code == "PAIRING_CODE_MISMATCH" -> PcApproval.CodeMismatch
            f.code == "PAIRING_IN_USE" -> PcApproval.InUse
            f.status == 410 -> PcApproval.Expired
            else -> PcApproval.Failed
        }
    }
}
