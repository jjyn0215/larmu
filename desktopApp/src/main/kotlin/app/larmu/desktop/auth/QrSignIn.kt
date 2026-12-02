package app.larmu.desktop.auth

import app.larmu.client.ApiResult
import app.larmu.client.LarmuApi
import app.larmu.net.DeviceFacts
import app.larmu.shared.domain.OccurrenceId
import app.larmu.shared.protocol.DeviceLoginResponse
import app.larmu.shared.protocol.PairingCreate
import app.larmu.shared.protocol.PairingLink
import app.larmu.shared.protocol.PairingState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The PC side of the QR sign-in (plan §5.1, Q3): asks the server for a pairing, shows its QR and code, waits (long-poll) while a
 * signed-in phone scans and approves, then takes the DESKTOP session with the secret only this process holds. A refused, mismatched
 * or expired pairing is replaced by a new QR, and so is one about to expire (10 s before) while the window is shown; hidden, it stops
 * asking. The poll secret never leaves this object (not in the QR, not logged).
 */
class QrSignIn(
    private val api: () -> LarmuApi,
    private val facts: () -> DeviceFacts,
    private val installationId: () -> String,
    private val clock: Clock = Clock.System,
    private val waitSeconds: Int = 20,
    private val retryAfter: Duration = 2.seconds,
    private val renewBefore: Duration = 10.seconds,
) {
    sealed interface State {
        data object Starting : State
        /** Scan [link] (the QR's text), check [code]; [scanned]: the phone has it and the person is deciding. */
        data class Showing(val link: String, val code: String, val createdAt: Instant, val expiresAt: Instant, val scanned: Boolean) : State
        /** No pairing could be made (offline, too many from this network): tried again. */
        data class Waiting(val reason: String) : State
        data object Done : State
    }

    private val state = MutableStateFlow<State>(State.Starting)
    val states: StateFlow<State> = state.asStateFlow()

    /** Whether the sign-in window is shown: hidden, nothing is asked of the server. */
    val visible = MutableStateFlow(true)

    private class Pairing(val id: String, val secret: String, val expiresAt: Instant)

    /** Runs until a phone approved and the session came: the server's answer (the same as `POST /devices`). Cancel to stop. */
    suspend fun run(): DeviceLoginResponse {
        var current: Pairing? = null
        try {
            while (true) {
                visible.first { it }
                val p = current?.takeIf { clock.now() < it.expiresAt - renewBefore } ?: run {
                    current?.let { old -> runCatching { api().cancelPairing(old.id, old.secret) } }
                    current = null
                    create() ?: run { delay(retryAfter); null }
                }?.also { current = it } ?: continue
                when (val outcome = poll(p)) {
                    is Outcome.Approved -> {
                        when (val done = api().completePairing(p.id, p.secret)) {
                            is ApiResult.Ok -> { state.value = State.Done; current = null; return done.value }
                            is ApiResult.Failure -> if (done.status == 409) continue else current = null // 410 and the rest: a new QR
                        }
                    }
                    Outcome.Again -> Unit
                    Outcome.Closed -> current = null
                    Outcome.Offline -> delay(retryAfter)
                }
            }
        } finally {
            // Left before it was used (the window closed, another way in): the pairing goes with it.
            current?.let { old -> kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { runCatching { api().cancelPairing(old.id, old.secret) } } }
        }
    }

    private sealed interface Outcome {
        data object Approved : Outcome
        /** Keep waiting on the same pairing. */
        data object Again : Outcome
        /** Refused, mismatched, expired or used: a new QR. */
        data object Closed : Outcome
        data object Offline : Outcome
    }

    private suspend fun create(): Pairing? {
        val f = facts()
        val req = PairingCreate(
            installationId = installationId(), capabilities = listOf("bestEffort"), planAlgorithmVersion = OccurrenceId.PLAN_ALGORITHM_VERSION,
            schemaVersion = f.schemaVersion, appVersion = f.appVersion?.take(64), osVersion = f.osVersion.take(64),
            displayName = f.model.trim().take(40).ifEmpty { null },
        )
        return when (val r = api().createPairing(req)) {
            is ApiResult.Ok -> {
                val c = r.value
                state.value = State.Showing(PairingLink.url(c.qrToken), c.code, clock.now(), c.expiresAt, scanned = false)
                Pairing(c.pairingId, c.pollSecret, c.expiresAt)
            }
            is ApiResult.Failure -> { state.value = State.Waiting(if (r.status == null) "OFFLINE" else r.code); null }
        }
    }

    private suspend fun poll(p: Pairing): Outcome {
        val shown = state.value as? State.Showing
        val seen = if (shown?.scanned == true) PairingState.SCANNED else PairingState.PENDING
        // Never past the point where this QR is replaced (10 s before it expires).
        val wait = minOf(waitSeconds.toLong(), (p.expiresAt - renewBefore - clock.now()).inWholeSeconds).coerceAtLeast(0).toInt()
        val asked = kotlin.time.TimeSource.Monotonic.markNow()
        return when (val r = api().pairingStatus(p.id, p.secret, seen, wait)) {
            is ApiResult.Ok -> when (val now = r.value.status) {
                PairingState.APPROVED -> Outcome.Approved
                PairingState.REJECTED, PairingState.CONSUMED, PairingState.EXPIRED -> Outcome.Closed
                PairingState.PENDING, PairingState.SCANNED -> {
                    if (shown != null && (now == PairingState.SCANNED) != shown.scanned) state.value = shown.copy(scanned = now == PairingState.SCANNED)
                    // The same state back at once (the server at its wait limit, or no wait left): not straight away again.
                    else if (asked.elapsedNow() < retryAfter && wait > 0) delay(retryAfter)
                    Outcome.Again
                }
            }
            is ApiResult.Failure -> when {
                r.status == null -> Outcome.Offline
                r.status == 410 || r.status == 404 -> Outcome.Closed
                else -> { delay(retryAfter); Outcome.Again }
            }
        }
    }
}
