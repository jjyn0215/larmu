package app.larmu.client

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch

/**
 * s1-verification 10.6 M4 착수 조건 1: `DeviceDto.alarmEnabled` has no server version, so the latest value stored wins in the
 * ledger (`LocalLedger.applyServerReceive`). A device read (`GET /devices`, the snapshot's `device`) that started before this
 * client's last receive write (`POST /devices`, `PATCH /devices/{id}` — a queued receive-off included) finished may carry the
 * value from before the write.
 *
 * Reads and writes take ticks from one counter. A read is stored only through [applyIfCurrent] and a write's answer only through
 * [finishWrite]; both run under one lock, so the check and the store are one step: a read that started before a finished write
 * is never stored after it, and a read that started after it is stored after the write's answer. One fence per app process,
 * owned by the one [LarmuApi] (a second fence or client would order nothing against this one). Not covered: another process or device (the server orders those; a receive revision would need a server
 * change), and values stored outside these two calls (e.g. `alarmDevices` is display-only).
 */
@OptIn(ExperimentalAtomicApi::class)
class ReceiveReadFence {
    private val ticks = AtomicLong(0)
    private val lastWrite = AtomicLong(-1)
    private val lock = Mutex()

    /** Taken right before a device read is sent. */
    fun beginRead(): Long = ticks.incrementAndFetch()

    /** Stores the read begun at [read] with [store] if no receive write finished since; false (nothing stored) otherwise. */
    suspend fun applyIfCurrent(read: Long, store: () -> Unit): Boolean = lock.withLock {
        if (read <= lastWrite.load()) return@withLock false
        store()
        true
    }

    /**
     * A receive write got its answer, or ended without one (it may still have been applied): reads begun before now are stale,
     * and [store] keeps its answer in the same step.
     */
    suspend fun <R> finishWrite(store: () -> R): R = lock.withLock {
        lastWrite.store(ticks.incrementAndFetch())
        store()
    }

    internal fun isCurrent(read: Long): Boolean = read > lastWrite.load()

    /** For tests: whether a store is running under the fence. */
    internal val locked: Boolean get() = lock.isLocked
}
