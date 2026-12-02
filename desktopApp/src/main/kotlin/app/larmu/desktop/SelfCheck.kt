package app.larmu.desktop

import app.larmu.storage.AlarmDatabase
import java.nio.file.Files
import kotlin.time.Duration.Companion.seconds

/**
 * `larmu --self-check` (plan §8 패키지): without a display, proves an installed or unpacked package runs — the bundled runtime
 * starts, the ledger opens and migrates (in a temporary directory, never the user's), the engine reconciles, the timer passes
 * once and the alarm sounds are packaged. Prints one line per check; exit 0 when all pass.
 */
object SelfCheck {
    fun run(@Suppress("UNUSED_PARAMETER") user: DesktopPaths): Int {
        val dir = Files.createTempDirectory("larmu-self-check")
        val paths = DesktopPaths(env = { name -> if (name.startsWith("XDG_")) dir.resolve(name.lowercase()).toString() else null }, home = dir)
        val checks = mutableListOf<Pair<String, Boolean>>()
        fun check(name: String, block: () -> Boolean) { checks += name to runCatching(block).getOrElse { false } }
        try {
            DesktopGraph(paths, systemWatchers = false).use { graph ->
                graph.start()
                check("ledger v${AlarmDatabase.Schema.version}") { graph.host.call { it.status() }.let { true } }
                check("engine") { graph.host.call { it.localAlarmSummaries() } != null }
                check("timer") { graph.host.timer.tick() <= 30.seconds }
                check("alarm sounds") { app.larmu.shared.domain.AlarmSound.BUNDLED.all { SelfCheck::class.java.getResource(app.larmu.desktop.ring.TonePlayer.resource(it)) != null } }
                check("runtime ${System.getProperty("java.version")}") { true }
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
        checks.forEach { (name, ok) -> println("${if (ok) "ok" else "FAIL"} $name") }
        println("Larmu ${DesktopBuildConfig.APP_VERSION} self-check ${if (checks.all { it.second }) "passed" else "failed"}")
        return if (checks.all { it.second }) 0 else 1
    }
}
