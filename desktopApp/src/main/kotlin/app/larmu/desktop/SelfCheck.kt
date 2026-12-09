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
                check("locale data") { localeData() }
                // The launcher's --add-opens reach AWT's X11 calls (Gemini review H1: a later start's activation).
                if (System.getProperty("os.name") == "Linux") check("x11 activation") { app.larmu.desktop.linux.X11Activation.selfCheck() }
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

    /**
     * The runtime knows the app's languages' month and weekday names (jdk.localedata in the package): without them java.time
     * falls back to English inside the app's patterns ("Dec 9일 Wed", ubuntu-vm 0.1.1).
     */
    internal fun localeData(): Boolean {
        val day = java.time.LocalDate.of(2026, 12, 9)
        fun names(tag: String) = java.time.format.DateTimeFormatter.ofPattern("MMM E", java.util.Locale.forLanguageTag(tag)).format(day)
        return names("ko") == "12월 수" && names("ja") == "12月 水" && names("zh-Hant-TW") == "12月 週三" && names("de") == "Dez. Mi." && names("en") == "Dec Wed"
    }
}
