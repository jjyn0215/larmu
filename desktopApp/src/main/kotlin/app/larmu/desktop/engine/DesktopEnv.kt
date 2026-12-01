package app.larmu.desktop.engine

import app.larmu.engine.EngineEnv
import java.nio.file.Files
import java.nio.file.Path

/**
 * The desktop's [EngineEnv] (plan §2): no exact-alarm permission to lose (true means "nothing restricts it", not on-time
 * delivery), no credential lock. The boot is `/proc/sys/kernel/random/boot_id`; elapsed time is `/proc/uptime`, which counts
 * time asleep like Android's elapsedRealtime. Either unreadable → null, and countdowns fall back to UTC.
 */
class DesktopEnv(private val proc: Path = Path.of("/proc")) : EngineEnv {
    override fun exactAlarmAllowed(): Boolean = true
    override fun isUserUnlocked(): Boolean = true

    override fun elapsedRealtimeMs(): Long? = runCatching {
        (Files.readString(proc.resolve("uptime")).trim().substringBefore(' ').toDouble() * 1000).toLong()
    }.getOrNull()

    override fun bootCount(): Int? = runCatching { Files.readString(proc.resolve("sys/kernel/random/boot_id")).trim().takeIf { it.isNotEmpty() }!!.hashCode() }.getOrNull()
}
