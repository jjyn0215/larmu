package app.larmu.desktop.linux

import app.larmu.ui.platform.ReadinessIssue
import app.larmu.ui.platform.ReadinessState
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Runs a short command and returns its output, null when it is missing, fails or takes more than [timeoutMs]. */
fun interface Commands {
    fun run(vararg command: String): String?

    companion object {
        val SYSTEM = Commands { command ->
            runCatching {
                val p = ProcessBuilder(*command).redirectErrorStream(true).start()
                if (!p.waitFor(2, TimeUnit.SECONDS)) { p.destroyForcibly(); return@runCatching null }
                if (p.exitValue() != 0) null else p.inputStream.bufferedReader().readText()
            }.getOrNull()
        }
    }
}

/**
 * The desktop's readiness checks (plan §3 볼륨/방해금지 확인, §7 준비 상태), read in the background and served from the last read so
 * the screens never wait on a command: a notification server answers; the default sink is not muted or at 0 (`wpctl`, else
 * `pactl`; neither: not known, so 확인 — review 2-9) and the last ring with sound found something to play it; GNOME banners off or the notification server's `Inhibited` → Do Not Disturb (the
 * notification may not show, the sound and the window still do); start at login; ring with the window closed; and the PC
 * asleep or off, always a limitation. Nothing here changes a system setting.
 */
class DesktopReadiness(
    private val notifications: () -> RingNotifications?,
    private val autostart: () -> Boolean,
    private val keepRunning: () -> Boolean,
    private val commands: Commands = Commands.SYSTEM,
    /** The last ring with sound could not play (RING_SOUND_FAILED): 알람 음량 is off until one plays. */
    private val soundFailed: () -> Boolean = { false },
) {
    @Volatile private var last: Map<ReadinessIssue, ReadinessState> = initial()
    @Volatile private var readAt = 0L

    private fun initial() = mapOf(
        ReadinessIssue.NOTIFICATIONS to ReadinessState.OK, ReadinessIssue.ALARM_VOLUME to ReadinessState.OK,
        ReadinessIssue.DO_NOT_DISTURB to ReadinessState.OK, ReadinessIssue.AUTOSTART to ReadinessState.OK,
        ReadinessIssue.BACKGROUND to ReadinessState.OK, ReadinessIssue.SLEEP to ReadinessState.LIMITED,
    )

    /** The last read with the app's own settings as they are now; a new read starts in the background when this one is old. */
    fun states(): Map<ReadinessIssue, ReadinessState> {
        if (System.currentTimeMillis() - readAt > 3_000) refresh()
        return last + own()
    }

    private fun own() = mapOf(
        ReadinessIssue.AUTOSTART to if (autostart()) ReadinessState.OK else ReadinessState.OFF,
        ReadinessIssue.BACKGROUND to if (keepRunning()) ReadinessState.OK else ReadinessState.OFF,
    )

    fun refresh() {
        readAt = System.currentTimeMillis()
        thread(isDaemon = true, name = "larmu-readiness") { last = read() }
    }

    /** Reads every system check now (the background thread, tests). */
    fun read(): Map<ReadinessIssue, ReadinessState> {
        val notifier = notifications()
        val notify = notifier?.available() == true
        return initial() + own() + mapOf(
            ReadinessIssue.NOTIFICATIONS to if (notify) ReadinessState.OK else ReadinessState.OFF,
            ReadinessIssue.ALARM_VOLUME to when {
                soundFailed() -> ReadinessState.OFF
                else -> when (silent()) { true -> ReadinessState.OFF; null -> ReadinessState.CHECK; false -> ReadinessState.OK }
            },
            ReadinessIssue.DO_NOT_DISTURB to if (doNotDisturb(notifier)) ReadinessState.LIMITED else ReadinessState.OK,
        )
    }

    /** The default output muted or at 0; null when no tool says. */
    fun silent(): Boolean? {
        commands.run("wpctl", "get-volume", "@DEFAULT_AUDIO_SINK@")?.let { out ->
            val volume = Regex("""Volume:\s*([0-9.]+)""").find(out)?.groupValues?.get(1)?.toDoubleOrNull()
            return "[MUTED]" in out || (volume != null && volume <= 0.0)
        }
        val mute = commands.run("pactl", "get-sink-mute", "@DEFAULT_SINK@")
        val volume = commands.run("pactl", "get-sink-volume", "@DEFAULT_SINK@")
        if (mute == null && volume == null) return null
        val muted = mute?.contains("yes") == true
        val percents = Regex("""(\d+)%""").findAll(volume.orEmpty()).map { it.groupValues[1].toInt() }.toList()
        return muted || (percents.isNotEmpty() && percents.all { it == 0 })
    }

    private fun doNotDisturb(notifier: RingNotifications?): Boolean {
        val banners = commands.run("gsettings", "get", "org.gnome.desktop.notifications", "show-banners")?.trim()
        if (banners == "false") return true
        return notifier?.inhibited() == true
    }
}
