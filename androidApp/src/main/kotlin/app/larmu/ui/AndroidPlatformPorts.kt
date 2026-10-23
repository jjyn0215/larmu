package app.larmu.ui

import android.content.Context
import androidx.activity.ComponentActivity
import app.larmu.R
import app.larmu.engine.EngineCore
import app.larmu.engine.EngineHost
import app.larmu.engine.RingingCapabilities
import app.larmu.engine.RingingMode
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.WeekdaySet
import app.larmu.ui.platform.AccountPort
import app.larmu.ui.platform.AccountSummary
import app.larmu.ui.platform.AndroidBackPort
import app.larmu.ui.platform.AndroidHaptics
import app.larmu.ui.platform.AndroidLocaleFormat
import app.larmu.ui.platform.AndroidPermissions
import app.larmu.ui.platform.AndroidSharePort
import app.larmu.ui.platform.AuthPort
import app.larmu.ui.platform.AuthResult
import app.larmu.ui.platform.ConnectivityPort
import app.larmu.ui.platform.EnginePort
import app.larmu.ui.platform.FileSavePort
import app.larmu.ui.platform.GlassCapability
import app.larmu.ui.platform.PlatformPorts
import app.larmu.ui.platform.ReadinessIssue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration.Companion.seconds

/**
 * The shared UI's ports on Android (m4-m5-plan §1.6). The engine stays in androidApp and is reached only through
 * [AndroidEnginePort]; sign-in (I1) and file export (A8) answer "not available" until their tasks land.
 */
class AndroidPlatformPorts(
    activity: ComponentActivity,
    override val glass: GlassCapability,
    override val connectivity: ConnectivityPort,
    askNotifications: (() -> Unit)? = null,
) : PlatformPorts {
    override val engine = AndroidEnginePort(activity.applicationContext)
    val androidPermissions = AndroidPermissions(activity, askNotifications)
    override val permissions = androidPermissions
    override val auth = object : AuthPort {
        override suspend fun signInWithGoogle(): AuthResult = AuthResult.Cancelled // Credential Manager: I1
    }
    override val share = AndroidSharePort(activity)
    override val files = object : FileSavePort {
        override suspend fun save(suggestedName: String, mimeType: String, bytes: ByteArray) = false // SAF CreateDocument: A8
    }
    override val back = AndroidBackPort()
    override val haptics = AndroidHaptics(activity.window.decorView)
    override val localeFormat = AndroidLocaleFormat(activity)
    override val account: AccountPort = SignedOutAccount
}

/** Until sign-in (I1) there is no account: local-only ledger, the header shows the signed-out profile. */
object SignedOutAccount : AccountPort {
    override val account: StateFlow<AccountSummary?> = MutableStateFlow(null)
}

/** The engine as the screens see it: re-plan, 1-minute test ring, readiness (PRD 5.2). Work runs on the engine thread. */
class AndroidEnginePort(context: Context) : EnginePort {
    private val context = context.applicationContext // app lifetime: ViewModels may keep this port
    override fun requestReschedule() = EngineHost.get(context).submit { it.reconcileAll("UI") }

    /** One-time alarm at the next whole minute at least 60 s ahead, in the device zone (FR-002 test ring). */
    override fun startTestRing(withSound: Boolean) {
        val zone = TimeZone.currentSystemDefault()
        val at = nextWholeMinute(Clock.System.now() + 60.seconds).toLocalDateTime(zone)
        val title = context.getString(R.string.test_alarm_title)
        val rule = ScheduleRule(LocalTime(at.hour, at.minute), WeekdaySet.NONE, zone.id, at.date)
        EngineHost.get(context).submit { it.createLocalAlarm(EngineCore.NewAlarm(title, rule, if (withSound) RingingMode.SOUND else RingingMode.VIBRATE_ONLY)) }
    }

    override fun readinessIssues(): Set<ReadinessIssue> = RingingCapabilities.read(context).issues()

    companion object {
        fun nextWholeMinute(at: Instant): Instant = Instant.fromEpochSeconds((at.epochSeconds + if (at.nanosecondsOfSecond > 0) 1 else 0).let { (it + 59) / 60 * 60 })
    }
}

/** Every check that is not fine counts, like the design's readiness list (battery optimization included). */
fun RingingCapabilities.issues(): Set<ReadinessIssue> = buildSet {
    if (!exactAlarm) add(ReadinessIssue.EXACT_ALARM)
    if (!(notifications && ringingChannelEnabled)) add(ReadinessIssue.NOTIFICATIONS)
    if (!fullScreenIntent) add(ReadinessIssue.FULL_SCREEN_INTENT)
    if (alarmVolume <= 0) add(ReadinessIssue.ALARM_VOLUME)
    if (dndActive) add(ReadinessIssue.DO_NOT_DISTURB)
    if (!ignoringBatteryOptimizations) add(ReadinessIssue.BATTERY_OPTIMIZATION)
}
