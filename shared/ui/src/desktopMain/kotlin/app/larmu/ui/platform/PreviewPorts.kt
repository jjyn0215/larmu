package app.larmu.ui.platform

import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.datetime.DayOfWeek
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
    override val engine: EnginePort = object : EnginePort {
        override fun requestReschedule() = Unit
        override fun startTestRing(withSound: Boolean) = Unit
        override fun readinessIssues(): Set<ReadinessIssue> = emptySet()
    },
    override val alarms: AlarmsPort = PreviewAlarms(),
    override val permissions: PermissionPort = object : PermissionPort {
        override fun isGranted(permission: AppPermission) = true
        override fun request(permission: AppPermission, onResult: (granted: Boolean) -> Unit) = onResult(true)
    },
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

    override fun zoneName(zoneId: String): String = zoneId.substringAfterLast('/').replace('_', ' ')
}
