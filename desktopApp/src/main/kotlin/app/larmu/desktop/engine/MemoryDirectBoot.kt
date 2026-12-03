package app.larmu.desktop.engine

import app.larmu.engine.DeSnapshot
import app.larmu.engine.DirectBootStore

/**
 * There is no Direct Boot on a desktop (plan §2): the ledger is always there, so the engine's DE copy lives in memory only —
 * it still carries this process's snooze countdowns, and a new start reads the ledger.
 */
class MemoryDirectBoot : DirectBootStore {
    @Volatile private var snapshot = DeSnapshot()
    override fun load(): DeSnapshot = snapshot
    override fun save(snapshot: DeSnapshot) { this.snapshot = snapshot }
}
