package app.larmu.desktop.tools

import app.larmu.desktop.DesktopGraph
import app.larmu.desktop.DesktopPaths
import app.larmu.engine.EngineCore
import app.larmu.engine.RingingMode
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.WeekdaySet
import kotlinx.datetime.Clock
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.system.exitProcess
import kotlin.time.Duration.Companion.seconds

/**
 * Smoke tool (Xvfb capture, docs/m10-linux-verification.md): in the XDG directories of the environment — a throwaway HOME — makes
 * a one-time alarm at the next whole minute at least [args0] seconds away (default 40) and marks the first start done, then prints
 * the alarm's UTC instant. Never packaged (tools source set); never run against a real user's directories.
 */
fun main(args: Array<String>) {
    val ahead = args.firstOrNull()?.toLongOrNull() ?: 40
    val zone = TimeZone.currentSystemDefault()
    val soon = Clock.System.now() + ahead.seconds
    val at = kotlinx.datetime.Instant.fromEpochSeconds((soon.epochSeconds + 59) / 60 * 60)
    val local = at.toLocalDateTime(zone)
    val graph = DesktopGraph(DesktopPaths(), systemWatchers = false)
    graph.start()
    val rule = ScheduleRule(LocalTime(local.hour, local.minute), WeekdaySet.NONE, zone.id, local.date)
    val id = graph.host.call { it.createLocalAlarm(EngineCore.NewAlarm("Larmu smoke", rule, RingingMode.SOUND)) }
    graph.settings.setOnboarded()
    graph.close()
    println("$at ${id != null}")
    exitProcess(if (id != null) 0 else 1)
}
