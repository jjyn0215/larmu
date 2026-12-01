package app.larmu.desktop.engine

import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The desktop's one timer (plan §2): actions due at a UTC instant, judged against the wall clock — never the monotonic one,
 * which stops while Linux sleeps — at most every [maxWait] (30 s: a wake-up that costs nothing and never holds the PC awake,
 * NFR-010). Each pass also compares how far the wall clock and the monotonic clock moved: more than [jumpThreshold] apart
 * means the PC slept or someone set the clock, and [onJump] lets the engine reconcile (6.3-9). One daemon thread; [tick] is
 * the pass itself, so tests drive it with fake clocks.
 */
class WallTimer(
    private val clock: Clock,
    private val monotonicNanos: () -> Long = System::nanoTime,
    private val onJump: (Duration) -> Unit = {},
    private val maxWait: Duration = 30.seconds,
    private val jumpThreshold: Duration = 5.seconds,
) {
    private class Entry(val at: Instant, val action: () -> Unit)

    private val entries = LinkedHashMap<String, Entry>()
    private val lock = Any()
    private val wakeUps = java.util.concurrent.LinkedBlockingQueue<Unit>()
    @Volatile private var thread: Thread? = null
    private var lastWall: Instant? = null
    private var lastMono = 0L

    /** Runs at the start of every pass (the time zone check). */
    @Volatile var onPass: (() -> Unit)? = null

    /** Runs [action] on the timer thread once the wall clock reaches [at] (now or past: on the next pass). Replaces [key]'s. */
    fun set(key: String, at: Instant, action: () -> Unit) {
        synchronized(lock) { entries[key] = Entry(at, action) }
        wake()
    }

    fun cancel(key: String) { synchronized(lock) { entries.remove(key) } }

    fun at(key: String): Instant? = synchronized(lock) { entries[key]?.at }

    fun keys(prefix: String = ""): Set<String> = synchronized(lock) { entries.keys.filter { it.startsWith(prefix) }.toSet() }

    /** Pass now (logind said the PC woke, the network came back): the wait is cut short. */
    fun wake() { wakeUps.offer(Unit) }

    /**
     * One pass: a clock jump is reported, every due action runs (earliest first), and the time to wait until the next is
     * returned (at most [maxWait]).
     */
    fun tick(): Duration {
        onPass?.let { runCatching(it) }
        val wall = clock.now()
        val mono = monotonicNanos()
        val previous = lastWall
        if (previous != null) {
            val drift = (wall - previous) - (mono - lastMono).nanoseconds
            if (drift.absoluteValue > jumpThreshold) runCatching { onJump(drift) }
        }
        lastWall = wall; lastMono = mono
        val due = synchronized(lock) {
            entries.entries.filter { it.value.at <= wall }.sortedBy { it.value.at }.onEach { entries.remove(it.key) }.map { it.value }
        }
        due.forEach { runCatching { it.action() } }
        val next = synchronized(lock) { entries.values.minOfOrNull { it.at } }
        val wait = next?.let { it - clock.now() } ?: maxWait
        return wait.coerceIn(10.milliseconds, maxWait)
    }

    fun start() {
        if (thread != null) return
        thread = Thread({
            while (thread != null) {
                val wait = tick()
                runCatching { wakeUps.poll(wait.inWholeMilliseconds.coerceAtLeast(1), java.util.concurrent.TimeUnit.MILLISECONDS) }
                wakeUps.clear()
            }
        }, "larmu-timer").apply { isDaemon = true; start() }
    }

    fun stop() { thread = null; wake() }
}
