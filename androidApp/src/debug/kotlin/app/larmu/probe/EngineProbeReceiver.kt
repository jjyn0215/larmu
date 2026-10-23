package app.larmu.probe

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.util.Log
import app.larmu.engine.ActionResult
import app.larmu.engine.AlarmRingingService
import app.larmu.engine.RingRequest
import app.larmu.engine.EngineCore
import app.larmu.engine.EngineHost
import app.larmu.engine.RingingCapabilities
import app.larmu.engine.RingingMode
import app.larmu.engine.RingingRegistry
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.WeekdaySet
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.time.Duration.Companion.seconds

/**
 * Debug-only scripted access to the real engine (never in release). `adb shell am broadcast -n <pkg>/app.larmu.probe.EngineProbeReceiver
 * --es cmd <create|status|dismiss|snooze|reconcile|delete|edit|mode|receive> ...`. The JSON answer is the broadcast result data and a
 * `LarmuProbe` log line. It drives the same EngineCore paths as the UI; it never fakes a ring.
 */
class EngineProbeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val cmd = intent.getStringExtra("cmd") ?: "status"
        EngineHost.get(context).submit(onError = { answer(pending, cmd, buildJsonObject { put("error", it.javaClass.simpleName); put("detail", it.message) }) }) { core ->
            answer(pending, cmd, run(context, core, cmd, intent))
        }
    }

    private fun answer(pending: PendingResult, cmd: String, body: JsonObject) {
        val text = buildJsonObject { put("cmd", cmd); put("wallMs", System.currentTimeMillis()); put("result", body) }.toString()
        Log.i(TAG, text)
        pending.resultData = text
        pending.finish()
    }

    private fun run(context: Context, core: EngineCore, cmd: String, intent: Intent): JsonObject = when (cmd) {
        "create" -> {
            val zone = TimeZone.of(intent.getStringExtra("zone") ?: TimeZone.currentSystemDefault().id)
            val inSec = intent.getIntExtra("inSec", 60)
            val planned = nextWholeMinute(Clock.System.now() + inSec.seconds)
            val local = planned.toLocalDateTime(zone)
            val weekdays = WeekdaySet(intent.getIntExtra("weekdays", 0))
            val mode = RingingMode.valueOf(intent.getStringExtra("mode") ?: RingingMode.SOUND.name)
            val alarmId = core.createLocalAlarm(EngineCore.NewAlarm(intent.getStringExtra("title") ?: "probe",
                ScheduleRule(LocalTime(local.hour, local.minute), weekdays, zone.id, local.date), mode, intent.getIntExtra("snooze", 5)))
            buildJsonObject { put("alarmId", alarmId); put("plannedMs", planned.toEpochMilliseconds()); put("zone", zone.id); put("local", local.toString()) }
        }
        "edit" -> {
            val alarmId = intent.getStringExtra("alarm")!!
            val zone = TimeZone.of(intent.getStringExtra("zone") ?: TimeZone.currentSystemDefault().id)
            val planned = nextWholeMinute(Clock.System.now() + intent.getIntExtra("inSec", 60).seconds)
            val local = planned.toLocalDateTime(zone)
            val ok = core.editLocalAlarm(alarmId, intent.getStringExtra("title") ?: "probe",
                ScheduleRule(LocalTime(local.hour, local.minute), WeekdaySet(intent.getIntExtra("weekdays", 0)), zone.id, local.date))
            buildJsonObject { put("ok", ok); put("plannedMs", planned.toEpochMilliseconds()) }
        }
        "delete" -> {
            val target = intent.getStringExtra("alarm") ?: "all"
            val ids = if (target == "all") core.status().alarms else listOf(target)
            buildJsonObject { put("deleted", JsonArray(ids.filter { core.deleteLocalAlarm(it) }.map(::JsonPrimitive))) }
        }
        "mode" -> buildJsonObject { put("ok", core.setRingingMode(intent.getStringExtra("alarm")!!, RingingMode.valueOf(intent.getStringExtra("mode")!!))) }
        "receive" -> buildJsonObject { put("ok", core.setReceiving(intent.getStringExtra("alarm")!!, intent.getBooleanExtra("enabled", true))) }
        "reconcile" -> { core.reconcileAll("PROBE"); status(context, core) }
        // Review item 5: start the ringing FGS directly (no exact-permission check in front), as when the permission is
        // revoked between the trigger and onStartCommand. Needs the app in the foreground on API31+.
        "fgs" -> {
            val now = Clock.System.now()
            val request = RingRequest("probe-fgs-${now.toEpochMilliseconds()}", "probe", "cycle-probe", now, now, now + 30.seconds,
                RingingMode.valueOf(intent.getStringExtra("mode") ?: RingingMode.VIBRATE_ONLY.name), 5, false, false, false, null, false)
            RingingRegistry.put(RingingRegistry.ActiveRing(request, limited = false))
            val started = runCatching { context.startForegroundService(AlarmRingingService.startIntent(context, request)) }
            buildJsonObject { put("occurrenceId", request.occurrenceId); put("started", started.isSuccess); put("error", started.exceptionOrNull()?.javaClass?.simpleName) }
        }
        "dismiss", "snooze" -> {
            val occurrence = intent.getStringExtra("occ")?.takeUnless { it == "ringing" } ?: RingingRegistry.rings.value.firstOrNull()?.request?.occurrenceId
            if (occurrence == null) buildJsonObject { put("rejected", "NOTHING_RINGING") }
            else when (val r = core.localAction(occurrence, if (cmd == "dismiss") ActionType.DISMISS else ActionType.SNOOZE)) {
                is ActionResult.Applied -> buildJsonObject { put("occurrenceId", occurrence); put("applied", r.type.name); put("snoozeUntilMs", r.snoozeUntil?.toEpochMilliseconds()) }
                is ActionResult.Rejected -> buildJsonObject { put("occurrenceId", occurrence); put("rejected", r.reason) }
            }
        }
        else -> status(context, core)
    }

    private fun status(context: Context, core: EngineCore): JsonObject {
        val s = core.status()
        val caps = RingingCapabilities.read(context)
        return buildJsonObject {
            put("unlocked", s.unlocked); put("ns", s.ns); put("exact", s.exact); put("pendingOutbox", s.pendingOutbox)
            put("deEntries", s.deEntries); put("deJournal", s.deJournal); put("deCancelled", s.deCancelled)
            put("alarms", JsonArray(s.alarms.map(::JsonPrimitive)))
            put("open", JsonArray(s.open.map { o ->
                buildJsonObject {
                    put("occurrenceId", o.occurrenceId); put("alarmId", o.alarmId); put("plannedMs", o.plannedAt.toEpochMilliseconds())
                    put("desired", o.desired); put("desiredMs", o.desiredAt?.toEpochMilliseconds()); put("applied", o.applied)
                    put("api", o.api); put("triggerMs", o.triggerAt?.toEpochMilliseconds()); put("status", o.status.name)
                    put("cycleId", o.cycleId); put("totalSnoozes", o.totalSnoozes)
                }
            }))
            put("rings", JsonArray(RingingRegistry.rings.value.map { r ->
                buildJsonObject { put("occurrenceId", r.request.occurrenceId); put("cycleId", r.request.cycleId); put("limited", r.limited); put("mode", r.request.mode.name) }
            }))
            put("caps", buildJsonObject {
                put("sdk", caps.sdkInt); put("exact", caps.exactAlarm); put("fsi", caps.fullScreenIntent); put("notifications", caps.notifications)
                put("alarmVolume", caps.alarmVolume); put("channel", caps.ringingChannelEnabled); put("dnd", caps.dndBlocksAlarms)
            })
            put("locked", context.getSystemService(KeyguardManager::class.java).isKeyguardLocked)
            put("interactive", context.getSystemService(PowerManager::class.java).isInteractive)
            put("systemZone", TimeZone.currentSystemDefault().id)
        }
    }

    private fun nextWholeMinute(at: Instant) = Instant.fromEpochSeconds((at.epochSeconds + if (at.nanosecondsOfSecond > 0) 1 else 0).let { (it + 59) / 60 * 60 })


    companion object { const val TAG = "LarmuProbe" }
}
