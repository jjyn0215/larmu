package app.larmu

import android.content.BroadcastReceiver
import android.content.Intent
import android.os.Bundle
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBroadcastPendingResult
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Hands [intent] to this receiver as the system would, with a broadcast of its own to finish (`goAsync`), and waits up to
 * [timeoutMs] for it to be finished: whether it was by then.
 */
internal fun BroadcastReceiver.receiveAndAwaitFinish(intent: Intent, timeoutMs: Long = 5_000): Boolean {
    val pending = ReflectionHelpers.callStaticMethod<BroadcastReceiver.PendingResult>(
        ShadowBroadcastPendingResult::class.java, "create",
        ClassParameter.from(Int::class.javaPrimitiveType, 0),
        ClassParameter.from(String::class.java, null),
        ClassParameter.from(Bundle::class.java, null),
        ClassParameter.from(Boolean::class.javaPrimitiveType, false),
    )
    ReflectionHelpers.callInstanceMethod<Unit>(this, "setPendingResult", ClassParameter.from(BroadcastReceiver.PendingResult::class.java, pending))
    onReceive(RuntimeEnvironment.getApplication(), intent)
    return try {
        Shadow.extract<ShadowBroadcastPendingResult>(pending).future.get(timeoutMs, TimeUnit.MILLISECONDS)
        true
    } catch (_: TimeoutException) {
        false
    }
}

/**
 * Holds the pass of [cause] at its end, the alarm core still held (its `RECONCILED` event, written inside the pass), until
 * [release]: a pass that takes long, as one over hundreds of alarms does.
 */
internal class PassGate(private val cause: String) {
    /** Counted down once that pass is held. */
    val reached = CountDownLatch(1)
    private val released = CountDownLatch(1)

    /** To be called by the test's log for every event, before it records it. */
    fun hold(name: String, fields: Map<String, Any?>) {
        if (name != "RECONCILED" || fields["cause"] != cause) return
        reached.countDown()
        released.await(30, TimeUnit.SECONDS)
    }

    fun release() = released.countDown()

    fun awaitReached(): Boolean = reached.await(10, TimeUnit.SECONDS)
}
