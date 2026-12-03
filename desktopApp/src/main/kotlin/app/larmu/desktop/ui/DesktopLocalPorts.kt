package app.larmu.desktop.ui

import app.larmu.desktop.PrefsFile
import app.larmu.desktop.engine.DesktopEngineHost
import app.larmu.desktop.engine.DesktopTestRings
import app.larmu.engine.EngineCore
import app.larmu.engine.RingingMode
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.WeekdaySet
import app.larmu.ui.AlarmsPublisher
import app.larmu.ui.EngineRunner
import app.larmu.ui.editorRule
import app.larmu.ui.mode
import app.larmu.ui.platform.AlarmEdit
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.AlarmsPort
import app.larmu.ui.platform.AppPrefs
import app.larmu.ui.platform.AppSettingsPort
import app.larmu.ui.platform.EndedTestRing
import app.larmu.ui.platform.EnginePort
import app.larmu.ui.platform.ReadinessIssue
import app.larmu.ui.platform.ReadinessState
import app.larmu.ui.platform.TestRingStart
import app.larmu.ui.theme.ThemeMode
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.test_name
import app.larmu.ui.style
import app.larmu.ui.toItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.datetime.Clock
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.getString
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.seconds

/** Runs [block] on the engine thread; null when it failed (logged by the host). */
internal suspend fun <T> DesktopEngineHost.onEngine(block: (EngineCore) -> T): T? = suspendCancellableCoroutine { cont ->
    submit(onError = { cont.resume(null) }) { core -> cont.resume(block(core)) }
}

/** The shared engine-bound ports' [EngineRunner] on this host. */
fun DesktopEngineHost.runner(): EngineRunner = object : EngineRunner {
    override suspend fun <T> onEngine(block: (EngineCore) -> T): T? = this@runner.onEngine(block)
}

/**
 * The engine as the screens see it on the desktop, as Android's AndroidEnginePort: re-plan, the 1-minute test ring through the
 * real path (the same window, sound and notification as an alarm), readiness ([readiness]: the desktop's checks, L7).
 */
class DesktopEnginePort(
    private val host: DesktopEngineHost,
    private val tests: DesktopTestRings,
    private val readiness: () -> Map<ReadinessIssue, ReadinessState> = { ReadinessIssue.entries.associateWith { ReadinessState.OK } },
) : EnginePort {
    override fun requestReschedule() = host.reconcile("UI")

    override suspend fun startTestRing(withSound: Boolean): TestRingStart =
        startTest { if (withSound) RingingMode.SOUND else RingingMode.VIBRATE_ONLY }

    /** The save result's test (design `res.test`): rings the way this device rings [alarmId], as on Android. */
    override suspend fun startTestRing(alarmId: String): TestRingStart =
        startTest { core -> core.localAlarm(alarmId)?.mode ?: core.groupAlarm(alarmId)?.mode ?: RingingMode.SOUND }

    /** [mode] is read on the engine thread. */
    private suspend fun startTest(mode: (EngineCore) -> RingingMode): TestRingStart {
        val zone = TimeZone.currentSystemDefault()
        val at = nextWholeMinute(host.clock.now() + 60.seconds).toLocalDateTime(zone)
        val title = runCatching { getString(Res.string.test_name) }.getOrDefault("Larmu")
        val rule = ScheduleRule(LocalTime(at.hour, at.minute), WeekdaySet.NONE, zone.id, at.date)
        return host.onEngine { core ->
            val spec = EngineCore.NewAlarm(title, rule, mode(core))
            val id = UUID.randomUUID().toString()
            tests.add(id)
            when (val result = core.createTestAlarm(id, spec)) {
                is EngineCore.TestRingResult.Scheduled -> TestRingStart.Scheduled(result.at)
                EngineCore.TestRingResult.Refused -> TestRingStart.Refused.also { tests.record(id, DesktopTestRings.Result.NOT_RUNG) }
                EngineCore.TestRingResult.Locked -> TestRingStart.Locked
            }
        } ?: TestRingStart.Refused
    }

    override fun readiness(): Map<ReadinessIssue, ReadinessState> = readiness.invoke()

    override suspend fun endedTestRing(): EndedTestRing? = host.onEngine { core ->
        val ends = tests.unanswered().mapNotNull { id -> core.lastRingEnd(id)?.let { id to it } }.toMap()
        val rang = ends.filterValues { it.kind != EngineCore.RingEndKind.NOT_RUNG }.toList().sortedBy { it.second.at }
        ends.filterValues { it.kind == EngineCore.RingEndKind.NOT_RUNG }.keys.forEach { tests.record(it, DesktopTestRings.Result.NOT_RUNG); core.deleteLocalAlarm(it) }
        rang.dropLast(1).forEach { (id, _) -> tests.record(id, DesktopTestRings.Result.SUPERSEDED); core.deleteLocalAlarm(id) }
        rang.lastOrNull()?.let { (id, end) -> EndedTestRing(id, timedOut = end.kind == EngineCore.RingEndKind.TIMED_OUT) }
    }

    override fun answerTestRing(id: String, heard: Boolean?) {
        tests.record(id, when (heard) {
            true -> DesktopTestRings.Result.HEARD
            false -> DesktopTestRings.Result.NOT_HEARD
            null -> DesktopTestRings.Result.NO_ANSWER
        })
        host.submit { it.deleteLocalAlarm(id) }
    }

    companion object {
        fun nextWholeMinute(at: Instant): Instant = Instant.fromEpochSeconds((at.epochSeconds + if (at.nanosecondsOfSecond > 0) 1 else 0).let { (it + 59) / 60 * 60 })
    }
}

/**
 * The ledger's alarms for the screens, as Android's AndroidAlarmsPort: read and changed on the engine thread, published as one
 * state. Test rings are left out; group alarms get their group's name from [groupNames]; an account change is sent at once
 * ([sendWrites], the sync's).
 */
class DesktopAlarmsPort(
    private val host: DesktopEngineHost,
    private val tests: DesktopTestRings,
    private val groupNames: () -> Map<String, String> = { emptyMap() },
    private val writes: () -> Unit = {},
) : AlarmsPort, AlarmsPublisher {
    private val state = MutableStateFlow<List<AlarmItem>?>(null)
    override val alarms: StateFlow<List<AlarmItem>?> = state.asStateFlow()

    override fun refresh() = host.submit { publish(it) }

    override suspend fun setEnabled(alarmId: String, enabled: Boolean): AlarmItem? = host.onEngine { core ->
        val changed = core.setAlarmEnabled(alarmId, enabled)
        val list = publish(core)
        if (changed) sendWrites()
        if (changed) list?.firstOrNull { it.id == alarmId } else null
    }

    /** A one-time alarm whose ring is behind it opens off, as 오늘 shows it: editing it does not switch it on (FR-001, DI-05). */
    override suspend fun editable(alarmId: String): AlarmEdit? = host.onEngine { core ->
        // The alarm's sound (sound-plan): kept and changed here as on a phone; a PC has no sound of its own to pick (no deviceSound).
        core.localAlarm(alarmId)?.let { a -> AlarmEdit(a.definition.id, a.definition.title, a.editorRule(), a.mode.style(), a.snoozeMinutes, a.sound) }
    }

    override suspend fun savePersonal(edit: AlarmEdit): AlarmItem? = savePersonal(edit, reedit = false)

    override suspend fun savePersonal(edit: AlarmEdit, reedit: Boolean): AlarmItem? = host.onEngine { core ->
        val id = core.saveLocalAlarm(edit.alarmId, EngineCore.NewAlarm(edit.title, edit.rule, edit.style.mode(), edit.snoozeMinutes, edit.sound), reedit)
        val list = publish(core)
        id?.let { sendWrites() }
        id?.let { saved -> list?.firstOrNull { it.id == saved } }
    }

    override suspend fun delete(alarmId: String): Boolean = host.onEngine { core ->
        core.deleteLocalAlarm(alarmId).also { publish(core); if (it) sendWrites() }
    } ?: false

    override fun sendWrites() = writes()

    /** On the engine thread: the list as the ledger has it now, published. */
    override fun publish(core: EngineCore): List<AlarmItem>? {
        val names = groupNames()
        return core.alarmSummaries(tests.ids())?.map { s -> s.toItem().let { item -> item.group?.let { g -> item.copy(group = g.copy(name = names[g.id].orEmpty())) } ?: item } }
            ?.also { state.value = it }
    }
}

/**
 * The app's own settings on the desktop (A2 first start, A8 preferences, owner notices), in `settings.properties` of the config
 * directory, as Android keeps them in its preferences.
 */
class DesktopAppSettings(private val file: PrefsFile, override val appVersion: String = "", override val desktop: app.larmu.ui.platform.DesktopSettings? = null) : AppSettingsPort {
    private val onboardedState = MutableStateFlow(file.get(ONBOARDED) == "true")
    override val onboarded: StateFlow<Boolean> = onboardedState.asStateFlow()

    override fun setOnboarded() {
        file.edit { it[ONBOARDED] = "true" }
        onboardedState.value = true
    }

    override fun ownerNoticeSeen(key: String): Instant? = file.get(OWNER_SEEN + key)?.toLongOrNull()?.let(Instant::fromEpochMilliseconds)

    override fun setOwnerNoticeSeen(key: String, at: Instant) = file.edit { it[OWNER_SEEN + key] = at.toEpochMilliseconds().toString() }

    private val prefsState = MutableStateFlow(read())
    override val prefs: StateFlow<AppPrefs> = prefsState.asStateFlow()

    override fun updatePrefs(change: (AppPrefs) -> AppPrefs) {
        val next = change(prefsState.value)
        file.edit { e ->
            e[LANGUAGE] = next.language; e[H24] = next.h24?.toString(); e[WEEK_START] = next.weekStart?.name
            e[THEME] = next.theme?.name; e[ZONE] = next.defaultZone; e[VOLUME_KEYS] = next.volumeKeys.name
        }
        prefsState.value = next
    }

    private fun read() = AppPrefs(
        language = file.get(LANGUAGE)?.takeIf { it in AppPrefs.LANGUAGES },
        h24 = file.get(H24)?.toBooleanStrictOrNull(),
        weekStart = file.get(WEEK_START)?.let { runCatching { DayOfWeek.valueOf(it) }.getOrNull() },
        theme = file.get(THEME)?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() },
        defaultZone = file.get(ZONE),
        volumeKeys = file.get(VOLUME_KEYS)?.let { runCatching { app.larmu.ui.platform.VolumeKeyAction.valueOf(it) }.getOrNull() } ?: app.larmu.ui.platform.VolumeKeyAction.NONE,
    )

    private companion object {
        const val ONBOARDED = "onboarded"
        const val OWNER_SEEN = "ownerSeen."
        const val LANGUAGE = "prefs.language"
        const val H24 = "prefs.h24"
        const val WEEK_START = "prefs.weekStart"
        const val THEME = "prefs.theme"
        const val ZONE = "prefs.defaultZone"
        const val VOLUME_KEYS = "prefs.volumeKeys"
    }
}
