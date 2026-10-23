package app.larmu.ui.platform

import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import app.larmu.shared.domain.ScheduleRule
import kotlinx.datetime.Clock
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.toJavaLocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * Fake ports for desktop previews and Compose UI tests. M4 only compiles and tests the desktop target; the real desktop
 * engine, tray and packaging come in M10 (m4-m5-plan §1.6). Nothing here schedules or rings.
 */
class PreviewPorts(
    override val engine: EnginePort = PreviewEngine(),
    override val alarms: AlarmsPort = PreviewAlarms(),
    override val permissions: PermissionPort = PreviewPermissions(),
    override val auth: AuthPort = object : AuthPort {
        override suspend fun signInWithGoogle(): AuthResult = AuthResult.Cancelled
    },
    override val share: SharePort = object : SharePort {
        override fun shareText(text: String) = Unit
    },
    override val files: FileSavePort = object : FileSavePort {
        override suspend fun save(suggestedName: String, mimeType: String, bytes: ByteArray) = false
    },
    override val back: BackPort = object : BackPort {
        @Composable override fun Handler(enabled: Boolean, onBack: () -> Unit) = Unit
    },
    override val glass: GlassCapability = object : GlassCapability {
        override fun blurAvailable() = false
    },
    override val haptics: Haptics = object : Haptics {
        override fun perform(kind: HapticKind) = Unit
    },
    override val localeFormat: LocaleFormat = PreviewLocaleFormat(),
    override val connectivity: ConnectivityPort = object : ConnectivityPort {
        override val online = MutableStateFlow(true)
    },
    override val account: AccountPort = object : AccountPort {
        override val account = MutableStateFlow<AccountSummary?>(null)
    },
    override val settings: AppSettingsPort = PreviewSettings(),
) : PlatformPorts

/**
 * Alarms kept in memory. The switch flips [AlarmItem.enabled]; the next ring after switching on comes from [nextWhenOn]
 * (the engine's job on a device), switching off clears it. [refreshes] counts [refresh] calls.
 */
class PreviewAlarms(initial: List<AlarmItem>? = emptyList(), private val nextWhenOn: (AlarmItem) -> NextRing? = { it.next }) : AlarmsPort {
    val state = MutableStateFlow(initial)
    override val alarms: StateFlow<List<AlarmItem>?> = state
    var refreshes = 0
        private set

    /** What the editor saved, by alarm ID (the editable side the list does not carry). */
    val edits = mutableMapOf<String, AlarmEdit>()
    val saved = mutableListOf<AlarmEdit>()
    private var nextId = 1

    override suspend fun editable(alarmId: String): AlarmEdit? = edits[alarmId] ?: state.value?.firstOrNull { it.id == alarmId && it.group == null }?.let {
        AlarmEdit(it.id, it.title, ScheduleRule(it.time, it.weekdays, it.zoneId, LocalDate(2026, 10, 1), enabled = it.enabled))
    }

    /** Saved as is; the next ring is [nextOf] (a device engine plans it). */
    var nextOf: (AlarmEdit) -> NextRing? = { null }

    override suspend fun savePersonal(edit: AlarmEdit): AlarmItem? {
        saved += edit
        val id = edit.alarmId ?: "00000000-0000-4000-8000-${(nextId++).toString().padStart(12, '0')}"
        edits[id] = edit.copy(alarmId = id)
        val item = AlarmItem(id, edit.title, edit.rule.localTime, edit.rule.weekdays, edit.rule.zoneId, edit.rule.enabled,
            next = if (edit.rule.enabled) nextOf(edit) else null)
        val list = state.value.orEmpty()
        state.value = if (list.any { it.id == id }) list.map { if (it.id == id) item else it } else list + item
        return item
    }

    override suspend fun delete(alarmId: String): Boolean {
        val list = state.value ?: return false
        if (list.none { it.id == alarmId }) return false
        state.value = list.filterNot { it.id == alarmId }
        edits -= alarmId
        return true
    }

    override fun refresh() { refreshes++ }

    override suspend fun setEnabled(alarmId: String, enabled: Boolean): AlarmItem? {
        val list = state.value ?: return null
        val index = list.indexOfFirst { it.id == alarmId }.takeIf { it >= 0 } ?: return null
        val updated = list[index].let { it.copy(enabled = enabled, next = if (enabled) nextWhenOn(it) else null) }
        state.value = list.toMutableList().also { it[index] = updated }
        return updated
    }
}

/**
 * java.time with the JVM default locale (what Compose MP strings follow on desktop). Desktop has no CLDR skeletons in
 * JDK 17, so the two date styles use the patterns Android's skeletons give for ko and en; M10 revisits this.
 */
class PreviewLocaleFormat(private val h24: Boolean = true, private val firstDay: DayOfWeek = DayOfWeek.SUNDAY) : LocaleFormat {
    override fun is24Hour() = h24
    override fun firstDayOfWeek() = firstDay

    override fun formatDate(date: LocalDate, style: DateStyle): String {
        val locale = Locale.getDefault()
        val ko = locale.language == "ko"
        val pattern = when (style) {
            DateStyle.WEEKDAY_LONG -> if (ko) "MMM d일 EEEE" else "EEEE, MMM d"
            DateStyle.WEEKDAY_SHORT -> if (ko) "MMM d일 (E)" else "EEE, MMM d"
        }
        return DateTimeFormatter.ofPattern(pattern, locale).format(date.toJavaLocalDate())
    }

    override fun weekdayShort(day: DayOfWeek): String = java.time.DayOfWeek.of(day.isoDayNumber).getDisplayName(TextStyle.SHORT, Locale.getDefault())

    override fun weekdayLong(day: DayOfWeek): String = java.time.DayOfWeek.of(day.isoDayNumber).getDisplayName(TextStyle.FULL, Locale.getDefault())

    override fun zoneName(zoneId: String): String = zoneId.substringAfterLast('/').replace('_', ' ')
}

/**
 * No engine on desktop until M10: readiness is whatever [states] says (all fine by default), a test ring is only
 * recorded ([testRings]) and [ended] plays back a finished one; [answers] keeps what was answered.
 */
class PreviewEngine(
    var states: Map<ReadinessIssue, ReadinessState> = ReadinessIssue.entries.associateWith { ReadinessState.OK },
    private val clock: Clock = Clock.System,
) : EnginePort {
    val testRings = mutableListOf<Boolean>()
    var ended: EndedTestRing? = null
    val answers = mutableListOf<Pair<String, Boolean?>>()

    override fun requestReschedule() = Unit

    /** What a test ring comes to for the time it would ring at (scheduled by default). */
    var testResult: (Instant) -> TestRingStart = { TestRingStart.Scheduled(it) }

    override suspend fun startTestRing(withSound: Boolean): TestRingStart {
        testRings += withSound
        val now = clock.now()
        return testResult(Instant.fromEpochSeconds((now.epochSeconds + 60 + 59) / 60 * 60))
    }

    override fun readiness(): Map<ReadinessIssue, ReadinessState> = states

    override suspend fun endedTestRing(): EndedTestRing? = ended

    companion object {
        /** [issues] OFF (battery: CHECK), the rest OK. */
        fun withIssues(issues: Set<ReadinessIssue>, clock: Clock = Clock.System) = PreviewEngine(ReadinessIssue.entries.associateWith {
            when {
                it !in issues -> ReadinessState.OK
                it == ReadinessIssue.BATTERY_OPTIMIZATION -> ReadinessState.CHECK
                else -> ReadinessState.OFF
            }
        }, clock)
    }

    override fun answerTestRing(id: String, heard: Boolean?) {
        answers += id to heard
        if (ended?.id == id) ended = null
    }
}

/** Records which fixes were opened; with [available] false nothing can be opened (an OEM without the screen). */
class PreviewPermissions(var available: Boolean = true) : PermissionPort {
    val opened = mutableListOf<ReadinessIssue>()

    override fun openFix(check: ReadinessIssue): Boolean {
        if (available) opened += check
        return available
    }
}

/** In memory; [onboarded] true by default (previews show 오늘 itself), false to see 첫 시작. */
class PreviewSettings(onboarded: Boolean = true) : AppSettingsPort {
    override val onboarded = MutableStateFlow(onboarded)
    override fun setOnboarded() { onboarded.value = true }
}
