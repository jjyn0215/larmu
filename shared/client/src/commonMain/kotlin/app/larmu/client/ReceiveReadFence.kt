package app.larmu.client

import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch

/**
 * s1-verification 10.6 M4 착수 조건 1: `DeviceDto.alarmEnabled` has no server version, so the latest answer wins in the ledger
 * (`LocalLedger.applyServerReceive`). A device read (`GET /devices`, the snapshot's `device`) that started before this client's
 * last receive write (`POST /devices`, `PATCH /devices/{id}` — a queued receive-off included) finished may carry the value from
 * before the write and must not be applied after it. Reads and writes take ticks from one counter; a read is current only if it
 * started after the last write finished. One fence per client (one per app process).
 */
@OptIn(ExperimentalAtomicApi::class)
class ReceiveReadFence {
    private val ticks = AtomicLong(0)
    private val lastWrite = AtomicLong(-1)

    /** Taken right before a device read is sent. */
    fun beginRead(): Long = ticks.incrementAndFetch()

    /** A receive write got its answer, or ended without one (it may still have been applied). */
    fun writeFinished() {
        val tick = ticks.incrementAndFetch()
        while (true) {
            val seen = lastWrite.load()
            if (seen >= tick || lastWrite.compareAndSet(seen, tick)) return
        }
    }

    /** Whether the read begun at [read] started after every finished receive write. */
    fun isCurrent(read: Long): Boolean = read > lastWrite.load()
}
