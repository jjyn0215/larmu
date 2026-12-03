package app.larmu.desktop.auth

import app.larmu.client.ApiResult
import app.larmu.client.LarmuApi
import app.larmu.net.DeviceFacts
import app.larmu.shared.domain.OccurrenceId
import app.larmu.shared.protocol.DeviceLoginResponse
import app.larmu.shared.protocol.PairingCreate
import app.larmu.shared.protocol.PairingLink
import app.larmu.shared.protocol.PairingState
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * The PC side of the QR sign-in (plan §5.1, Q3): asks the server for a pairing, shows its QR and code, waits (long-poll) while a
 * signed-in phone scans and approves, then takes the DESKTOP session with the secret only this process holds. The poll secret
 * never leaves this object (not in the QR, not logged).
 *
 * - A QR nobody scanned gives way to a new one 10 s ([renewBefore]) before it expires, after one more look at its state: one the
 *   phone has (scanned or approved) is never cancelled under it — a scanned QR holds to its expiry while the person decides.
 * - Every answer that changed nothing is followed by at least [retryAfter] before the next ask, and a poll never waits under a
 *   second (that time goes to the replacement): a pairing's polls stay far below the server's limit (120 per pairing).
 * - 429, 5xx and no connection back off (doubling from [retryAfter] to [maxBackoff], the server's Retry-After when longer).
 * - An approval is kept until the server answers its completion: no connection asks again, never a new QR over it.
 * - Hidden (the window minimized), nothing is asked: a waiting poll is dropped and resumed when shown.
 * - When [run] ends, the QR goes from [states] (nothing of it stays in memory, the next sign-in starts blank) and an unused
 *   pairing is cancelled, giving up after [cancelWithin] offline.
 */
class QrSignIn(
    private val api: () -> LarmuApi,
    private val facts: () -> DeviceFacts,
    private val installationId: () -> String,
    private val clock: Clock = Clock.System,
    private val waitSeconds: Int = 20,
    private val retryAfter: Duration = 2.seconds,
    private val renewBefore: Duration = 10.seconds,
    private val maxBackoff: Duration = 1.minutes,
    private val cancelWithin: Duration = 3.seconds,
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

    private sealed interface Step {
        data class Signed(val login: DeviceLoginResponse) : Step
        /** The same pairing again; [changed]: its state moved (scanned), ask again at once. */
        data class Again(val changed: Boolean) : Step
        /** Not scanned and about to expire: cancel it, a new QR. */
        data object Renew : Step
        /** Refused, mismatched, expired or used on the server: a new QR. */
        data object Closed : Step
        /** Offline, 429 or 5xx: the same pairing after a backoff ([serverWait]: Retry-After). */
        data class Busy(val serverWait: Duration?) : Step
    }

    /** Runs until a phone approved and the session came: the server's answer (the same as `POST /devices`). Cancel to stop. */
    suspend fun run(): DeviceLoginResponse {
        state.value = State.Starting
        var current: Pairing? = null
        var backoff = Duration.ZERO
        try {
            while (true) {
                visible.first { it }
                val p = current ?: when (val made = create()) {
                    is Made.Ok -> made.pairing.also { current = it; backoff = Duration.ZERO }
                    is Made.Failed -> { backoff = next(backoff, made.serverWait); delay(backoff); continue }
                }
                val asked = TimeSource.Monotonic.markNow()
                when (val step = whileVisible { step(p) } ?: continue) {
                    is Step.Signed -> { current = null; state.value = State.Done; return step.login }
                    is Step.Again -> {
                        backoff = Duration.ZERO
                        if (!step.changed) (retryAfter - asked.elapsedNow()).takeIf { it.isPositive() }?.let { delay(it) }
                    }
                    Step.Renew -> { current = null; cancel(p) }
                    Step.Closed -> current = null
                    is Step.Busy -> { backoff = next(backoff, step.serverWait); delay(backoff) }
                }
            }
        } finally {
            // Left before it was used (the window closed, another way in): the pairing goes with it, briefly tried.
            current?.let { cancel(it) }
            if (state.value != State.Done) state.value = State.Starting
        }
    }

    /** [block] while the window is shown; null as soon as it is hidden (a waiting poll is dropped then). */
    private suspend fun <T> whileVisible(block: suspend () -> T): T? = coroutineScope {
        val work = async { block() }
        val hidden = async { visible.first { !it } }
        select {
            work.onAwait { hidden.cancel(); it }
            hidden.onAwait { work.cancel(); null }
        }
    }

    private fun next(previous: Duration, serverWait: Duration?): Duration =
        maxOf((previous * 2).coerceIn(retryAfter, maxBackoff), serverWait?.coerceAtMost(MAX_SERVER_WAIT) ?: Duration.ZERO)

    private suspend fun cancel(p: Pairing) = withContext(NonCancellable) {
        withTimeoutOrNull(cancelWithin) { runCatching { api().cancelPairing(p.id, p.secret) } }
    }

    private sealed interface Made {
        class Ok(val pairing: Pairing) : Made
        class Failed(val serverWait: Duration?) : Made
    }

    private suspend fun create(): Made {
        val f = facts()
        val req = PairingCreate(
            installationId = installationId(), capabilities = listOf("bestEffort"), planAlgorithmVersion = OccurrenceId.PLAN_ALGORITHM_VERSION,
            schemaVersion = f.schemaVersion, appVersion = f.appVersion?.take(64), osVersion = f.osVersion.take(64),
            displayName = f.name?.trim()?.take(40)?.ifEmpty { null },
        )
        return when (val r = api().createPairing(req)) {
            is ApiResult.Ok -> {
                val c = r.value
                state.value = State.Showing(PairingLink.url(c.qrToken), c.code, clock.now(), c.expiresAt, scanned = false)
                Made.Ok(Pairing(c.pairingId, c.pollSecret, c.expiresAt))
            }
            is ApiResult.Failure -> { state.value = State.Waiting(if (r.status == null) "OFFLINE" else r.code); Made.Failed(r.retryAfter) }
        }
    }

    private suspend fun step(p: Pairing): Step {
        val scanned = (state.value as? State.Showing)?.scanned == true
        // Not scanned, a QR is replaced 10 s before it expires; scanned, it holds to its expiry (the server then says so).
        val left = (if (scanned) p.expiresAt else p.expiresAt - renewBefore) - clock.now()
        if (!scanned && left < 1.seconds) {
            // One more look first: a QR the phone has by now is kept, never cancelled under it.
            return when (val s = status(p, wait = 0)) {
                is Step.Again -> if ((state.value as? State.Showing)?.scanned == true) s else Step.Renew
                else -> s
            }
        }
        return status(p, wait = left.inWholeSeconds.coerceIn(0, waitSeconds.toLong()).toInt())
    }

    private suspend fun status(p: Pairing, wait: Int): Step {
        val shown = state.value as? State.Showing
        val seen = if (shown?.scanned == true) PairingState.SCANNED else PairingState.PENDING
        return when (val r = api().pairingStatus(p.id, p.secret, seen, wait)) {
            is ApiResult.Ok -> when (val now = r.value.status) {
                PairingState.APPROVED -> complete(p)
                PairingState.REJECTED, PairingState.CONSUMED, PairingState.EXPIRED -> Step.Closed
                PairingState.PENDING, PairingState.SCANNED -> {
                    val moved = shown?.takeIf { (now == PairingState.SCANNED) != it.scanned }?.copy(scanned = now == PairingState.SCANNED)
                    moved?.let { state.value = it }
                    Step.Again(changed = moved != null)
                }
            }
            is ApiResult.Failure -> failed(r)
        }
    }

    /** The approval is kept until the server answers: offline and busy ask again (backing off), only an end gives a new QR. */
    private suspend fun complete(p: Pairing): Step {
        var backoff = Duration.ZERO
        while (true) {
            when (val r = api().completePairing(p.id, p.secret)) {
                is ApiResult.Ok -> return Step.Signed(r.value)
                is ApiResult.Failure -> when (val status = r.status) {
                    409 -> return Step.Again(changed = false) // not approved after all: keep waiting on it
                    null, 429 -> { backoff = next(backoff, r.retryAfter); delay(backoff) }
                    else -> if (status >= 500) { backoff = next(backoff, r.retryAfter); delay(backoff) }
                            else return Step.Closed // 410: the approval ended (expired, the phone signed out)
                }
            }
        }
    }

    private fun failed(r: ApiResult.Failure): Step = when (val status = r.status) {
        410, 404 -> Step.Closed
        null -> Step.Busy(null)
        else -> Step.Busy(r.retryAfter.takeIf { status == 429 || status >= 500 })
    }

    private companion object {
        /** A Retry-After is honoured up to the server's own window for these limits (10 minutes). */
        val MAX_SERVER_WAIT = 10.minutes
    }
}
