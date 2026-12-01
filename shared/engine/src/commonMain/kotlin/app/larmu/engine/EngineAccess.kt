package app.larmu.engine

/**
 * The platform's one engine thread (M10 L2): [call] runs [block] on it and waits for its answer, so ledger and OS side effects
 * never interleave. Android: `EngineHost`; desktop: its engine thread. Never call it from that thread itself.
 */
interface EngineAccess {
    fun <T> call(block: (EngineCore) -> T): T
}
