package app.larmu.ui

import android.content.Context
import androidx.activity.ComponentActivity
import app.larmu.R
import app.larmu.engine.EngineCore
import app.larmu.engine.EngineHost
import app.larmu.engine.RingingCapabilities
import app.larmu.engine.RingingMode
import app.larmu.shared.domain.DraftContent
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.WeekdaySet
import app.larmu.engine.RingingNotifications
import app.larmu.engine.TestRings
import app.larmu.ui.platform.AccountPort
import app.larmu.ui.platform.AlarmEdit
import app.larmu.ui.platform.AlarmGroupRef
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.AlarmSync
import app.larmu.ui.platform.AlarmsPort
import app.larmu.ui.platform.AppPrefs
import app.larmu.ui.platform.AppSettingsPort
import app.larmu.ui.platform.DevicesPort
import app.larmu.ui.platform.GroupSchedulePort
import app.larmu.ui.platform.HistoryPort
import app.larmu.ui.platform.NextRing
import app.larmu.ui.platform.ParticipationPort
import app.larmu.ui.platform.AccountSummary
import app.larmu.ui.platform.AndroidBackPort
import app.larmu.ui.platform.AndroidHaptics
import app.larmu.ui.platform.AndroidLocaleFormat
import app.larmu.ui.platform.AndroidPermissions
import app.larmu.ui.platform.AndroidSharePort
import app.larmu.ui.platform.AuthPort
import app.larmu.ui.platform.AuthResult
import app.larmu.ui.platform.ConnectivityPort
import app.larmu.ui.platform.EndedTestRing
import app.larmu.ui.platform.EnginePort
import app.larmu.ui.platform.FileSavePort
import app.larmu.ui.platform.GlassCapability
import app.larmu.ui.platform.GroupResult
import app.larmu.ui.platform.GroupSummary
import app.larmu.ui.platform.GroupsPort
import app.larmu.ui.platform.PendingPort
import app.larmu.ui.platform.PlatformPorts
import app.larmu.ui.platform.ReadinessIssue
import app.larmu.ui.platform.ReadinessState
import app.larmu.ui.platform.RightsPort
import app.larmu.ui.platform.RingStyle
import app.larmu.ui.platform.ScheduleDraft
import app.larmu.ui.platform.ScheduleSave
import app.larmu.ui.platform.TestRingStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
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
    /** SAF CreateDocument (A8 내 데이터): the activity's launcher, registered before it started. */
    saveFile: (suspend (String, String, ByteArray) -> Boolean)? = null,
) : PlatformPorts {
    override val engine = AndroidEnginePort(activity.applicationContext)
    override val alarms: AlarmsPort = AndroidAlarmsPort.get(activity)
    override val participation: ParticipationPort = AndroidParticipationPort(activity, AndroidAlarmsPort.get(activity))
    override val permissions = AndroidPermissions(activity, askNotifications, RingingNotifications.CHANNEL_RINGING)
    override val auth = object : AuthPort {
        override suspend fun signInWithGoogle(): AuthResult = AuthResult.Cancelled // Credential Manager: I1
    }
    override val share = AndroidSharePort(activity)
    override val files = object : FileSavePort {
        override suspend fun save(suggestedName: String, mimeType: String, bytes: ByteArray) = saveFile?.invoke(suggestedName, mimeType, bytes) ?: false
    }
    override val back = AndroidBackPort()
    override val haptics = AndroidHaptics(activity.window.decorView)
    override val localeFormat = AndroidLocaleFormat(activity)
    override val account: AccountPort = app.larmu.net.AndroidAccountPort(activity, app.larmu.net.AndroidNetwork.get(activity))
    override val groups: GroupsPort = SignedOutGroups
    override val schedules: GroupSchedulePort = SignedOutSchedules
    private val historyPort = AndroidHistoryPort(activity)
    override val history: HistoryPort = historyPort
    override val devices: DevicesPort = SignedOutDevices(activity)
    override val rights: RightsPort = AndroidRightsPort(activity, files, historyPort)
    override val pending: PendingPort = AndroidPendingPort(activity)
    override val settings: AppSettingsPort = AndroidAppSettings.get(activity)
}

/** App settings in the app's credential-encrypted preferences, one instance per process (A2: past the first start). */
class AndroidAppSettings private constructor(context: Context) : AppSettingsPort {
    private val store = context.applicationContext.getSharedPreferences("larmu.app_settings", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(store.getBoolean(ONBOARDED, false))
    override val onboarded: StateFlow<Boolean> = state.asStateFlow()

    override fun setOnboarded() {
        store.edit().putBoolean(ONBOARDED, true).apply()
        state.value = true
    }

    override fun ownerNoticeSeen(key: String): Instant? = store.getLong(OWNER_SEEN + key, -1L).takeIf { it >= 0 }?.let(Instant::fromEpochMilliseconds)

    override fun setOwnerNoticeSeen(key: String, at: Instant) {
        store.edit().putLong(OWNER_SEEN + key, at.toEpochMilliseconds()).apply()
    }

    private val appContext = context.applicationContext
    override val prefs: StateFlow<AppPrefs> = AndroidPrefs.flow(appContext)
    override fun updatePrefs(change: (AppPrefs) -> AppPrefs) = AndroidPrefs.update(appContext, change)
    override val appVersion: String = runCatching { appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName }.getOrNull().orEmpty()

    companion object {
        private const val ONBOARDED = "onboarded"
        private const val OWNER_SEEN = "ownerSeen."
        @Volatile private var instance: AndroidAppSettings? = null

        fun get(context: Context): AndroidAppSettings = instance ?: synchronized(this) {
            instance ?: AndroidAppSettings(context).also { instance = it }
        }

        /** Tests only: a new Application per Robolectric test. */
        @androidx.annotation.VisibleForTesting
        fun resetForTest() = synchronized(this) { instance = null }
    }
}

/** Until sign-in (I1) there is no account: local-only ledger, the header shows the signed-out profile. */
/**
 * Groups before sign-in (I1 wires `:shared:client`): no account, so no groups and every call says so. A link opened before
 * sign-in is previewed only after it (the design asks to start an account first).
 */
object SignedOutGroups : GroupsPort {
    override val groups: StateFlow<List<GroupSummary>?> = MutableStateFlow(emptyList())
    override fun refresh() = Unit
    override suspend fun group(groupId: String) = GroupResult.SignedOut
    override suspend fun create(name: String, color: Int, displayName: String) = GroupResult.SignedOut
    override suspend fun createInvite(groupId: String, maxUses: Int) = GroupResult.SignedOut
    override suspend fun invites(groupId: String) = GroupResult.SignedOut
    override suspend fun revokeInvite(inviteId: String) = GroupResult.SignedOut
    override suspend fun previewInvite(token: String) = GroupResult.SignedOut
    override suspend fun acceptInvite(token: String, displayName: String) = GroupResult.SignedOut
    override suspend fun setRole(groupId: String, userId: String, role: app.larmu.shared.protocol.GroupRole) = GroupResult.SignedOut
    override suspend fun successor(groupId: String) = GroupResult.SignedOut
    override suspend fun leave(groupId: String, successorUserId: String?, archive: Boolean) = GroupResult.SignedOut
    override suspend fun setSharing(groupId: String, on: Boolean) = GroupResult.SignedOut
    override suspend fun occurrences(groupId: String) = GroupResult.SignedOut
}

/** Group schedules before sign-in and the sync (I1, I3): there are no groups to change, nothing is kept. */
object SignedOutSchedules : GroupSchedulePort {
    override suspend fun draft(alarmId: String): ScheduleDraft? = null
    override suspend fun save(alarmId: String?, groupId: String, content: DraftContent, baseRevision: Long) = ScheduleSave.SignedOut
    override suspend fun dropDraft(alarmId: String) = false
}

object SignedOutAccount : AccountPort {
    override val account: StateFlow<AccountSummary?> = MutableStateFlow(null)
}

/** The engine as the screens see it: re-plan, 1-minute test ring, readiness (PRD 5.2). Work runs on the engine thread. */
class AndroidEnginePort(context: Context) : EnginePort {
    private val context = context.applicationContext // app lifetime: ViewModels may keep this port
    override fun requestReschedule() = EngineHost.get(context).submit { it.reconcileAll("UI") }

    /**
     * One-time alarm at the next whole minute at least 60 s ahead, in the device zone (FR-002 test ring), marked as a test
     * before it is made; answers what the engine and the OS did (A2 review M2).
     */
    override suspend fun startTestRing(withSound: Boolean): TestRingStart {
        val zone = TimeZone.currentSystemDefault()
        val at = nextWholeMinute(Clock.System.now() + 60.seconds).toLocalDateTime(zone)
        val title = context.getString(R.string.test_alarm_title)
        val rule = ScheduleRule(LocalTime(at.hour, at.minute), WeekdaySet.NONE, zone.id, at.date)
        val spec = EngineCore.NewAlarm(title, rule, if (withSound) RingingMode.SOUND else RingingMode.VIBRATE_ONLY)
        return suspendCancellableCoroutine { cont ->
            EngineHost.get(context).submit(onError = { cont.resume(TestRingStart.Refused) }) { core ->
                val id = UUID.randomUUID().toString()
                TestRings.add(context, id)
                cont.resume(when (val result = core.createTestAlarm(id, spec)) {
                    is EngineCore.TestRingResult.Scheduled -> TestRingStart.Scheduled(result.at)
                    EngineCore.TestRingResult.Refused -> TestRingStart.Refused.also { TestRings.record(context, id, TestRings.Result.NOT_RUNG) }
                    EngineCore.TestRingResult.Locked -> TestRingStart.Locked
                })
            }
        }
    }

    override fun readiness(): Map<ReadinessIssue, ReadinessState> =
        RingingCapabilities.read(context).states(notificationsNeverAsked = AndroidPermissions.notificationsNeverAsked(context))

    /** On the engine thread: how each unanswered test ended, then [chooseEndedTest]; closed ones are tombstoned. */
    override suspend fun endedTestRing(): EndedTestRing? = suspendCancellableCoroutine { cont ->
        EngineHost.get(context).submit(onError = { cont.resume(null) }) { core ->
            val ends = TestRings.unanswered(context).mapNotNull { id -> core.lastRingEnd(id)?.let { id to it } }.toMap()
            val (ask, closed) = chooseEndedTest(ends)
            closed.forEach { (id, result) -> TestRings.record(context, id, result); core.deleteLocalAlarm(id) }
            cont.resume(ask)
        }
    }

    /** The result first (history keeps it), then the test alarm is tombstoned (A2 review L1). */
    override fun answerTestRing(id: String, heard: Boolean?) {
        TestRings.record(context, id, when (heard) {
            true -> TestRings.Result.HEARD
            false -> TestRings.Result.NOT_HEARD
            null -> TestRings.Result.NO_ANSWER
        })
        EngineHost.get(context).submit { it.deleteLocalAlarm(id) }
    }

    companion object {
        fun nextWholeMinute(at: Instant): Instant = Instant.fromEpochSeconds((at.epochSeconds + if (at.nanosecondsOfSecond > 0) 1 else 0).let { (it + 59) / 60 * 60 })
    }
}

/**
 * Each check as the design's readiness list shows it (`rstate`): notifications not yet asked on Android 13+ are 허용 필요,
 * otherwise off; battery optimization is a recommendation (확인 필요); Do Not Disturb that silences alarms is 제한됨.
 */
fun RingingCapabilities.states(notificationsNeverAsked: Boolean): Map<ReadinessIssue, ReadinessState> = mapOf(
    ReadinessIssue.EXACT_ALARM to if (exactAlarm) ReadinessState.OK else ReadinessState.OFF,
    ReadinessIssue.NOTIFICATIONS to when {
        notifications && ringingChannelEnabled -> ReadinessState.OK
        notificationsNeverAsked -> ReadinessState.ASK
        else -> ReadinessState.OFF
    },
    ReadinessIssue.FULL_SCREEN_INTENT to if (fullScreenIntent) ReadinessState.OK else ReadinessState.OFF,
    ReadinessIssue.ALARM_VOLUME to if (alarmVolume > 0) ReadinessState.OK else ReadinessState.OFF,
    ReadinessIssue.BATTERY_OPTIMIZATION to if (ignoringBatteryOptimizations) ReadinessState.OK else ReadinessState.CHECK,
    ReadinessIssue.DO_NOT_DISTURB to if (dndBlocksAlarms) ReadinessState.LIMITED else ReadinessState.OK,
)

/**
 * Which ended test ring to ask 들렸나요 about: the latest one that rang (a timed-out one only gets the notice); tests that
 * never rang and earlier finished ones are closed without asking (returned results).
 */
fun chooseEndedTest(ends: Map<String, EngineCore.RingEnd>): Pair<EndedTestRing?, Map<String, TestRings.Result>> {
    val rang = ends.filterValues { it.kind != EngineCore.RingEndKind.NOT_RUNG }.toList().sortedBy { it.second.at }
    val closed = ends.filterValues { it.kind == EngineCore.RingEndKind.NOT_RUNG }.mapValues { TestRings.Result.NOT_RUNG } +
        rang.dropLast(1).associate { it.first to TestRings.Result.SUPERSEDED }
    val ask = rang.lastOrNull()?.let { (id, end) -> EndedTestRing(id, timedOut = end.kind == EngineCore.RingEndKind.TIMED_OUT) }
    return ask to closed
}

/**
 * The ledger's alarms for the screens (A2 오늘): read and switched on the engine thread, published as one state for the
 * whole process (a recreated activity sees the same list at once). Test-ring alarms are left out.
 */
class AndroidAlarmsPort private constructor(context: Context) : AlarmsPort {
    private val context = context.applicationContext
    private val state = MutableStateFlow<List<AlarmItem>?>(null)
    override val alarms: StateFlow<List<AlarmItem>?> = state.asStateFlow()

    override fun refresh() = EngineHost.get(context).submit { publish(it) }

    override suspend fun setEnabled(alarmId: String, enabled: Boolean): AlarmItem? = suspendCancellableCoroutine { cont ->
        EngineHost.get(context).submit(onError = { cont.resume(null) }) { core ->
            val changed = core.setAlarmEnabled(alarmId, enabled)
            val list = publish(core)
            cont.resume(if (changed) list?.firstOrNull { it.id == alarmId } else null)
        }
    }

    override suspend fun editable(alarmId: String): AlarmEdit? = onEngine { core ->
        core.localAlarm(alarmId)?.let { a ->
            AlarmEdit(a.definition.id, a.definition.title, a.definition.schedule.rule, a.mode.style(), a.snoozeMinutes)
        }
    }

    override suspend fun savePersonal(edit: AlarmEdit): AlarmItem? = onEngine { core ->
        val id = core.saveLocalAlarm(edit.alarmId, EngineCore.NewAlarm(edit.title, edit.rule, edit.style.mode(), edit.snoozeMinutes))
        val list = publish(core)
        id?.let { saved -> list?.firstOrNull { it.id == saved } }
    }

    override suspend fun delete(alarmId: String): Boolean = onEngine { core ->
        core.deleteLocalAlarm(alarmId).also { publish(core) }
    } ?: false

    /** Runs [block] on the engine thread; null when it failed (logged by the host). */
    private suspend fun <T> onEngine(block: (EngineCore) -> T): T? = suspendCancellableCoroutine { cont ->
        EngineHost.get(context).submit(onError = { cont.resume(null) }) { core -> cont.resume(block(core)) }
    }

    /** On the engine thread: the list as the ledger has it now, published. */
    internal fun publish(core: EngineCore): List<AlarmItem>? =
        core.alarmSummaries(TestRings.ids(context))?.map { it.toItem() }?.also { state.value = it }

    companion object {
        @Volatile private var instance: AndroidAlarmsPort? = null

        fun get(context: Context): AndroidAlarmsPort = instance ?: synchronized(this) {
            instance ?: AndroidAlarmsPort(context).also { instance = it }
        }

        /** Tests only: a new Application per Robolectric test. */
        @androidx.annotation.VisibleForTesting
        fun resetForTest() = synchronized(this) { instance = null }
    }
}

/** Ledger summary → what the card shows. Group names come from the server's group list (I1–I3); not known before. */
fun EngineCore.AlarmSummary.toItem(): AlarmItem {
    val rule = definition.schedule.rule
    return AlarmItem(
        id = definition.id,
        title = definition.title,
        time = rule.localTime,
        weekdays = rule.weekdays,
        zoneId = rule.zoneId,
        enabled = rule.enabled,
        group = definition.groupId?.let { AlarmGroupRef(it, "") },
        participating = optedIn,
        next = next?.let { NextRing(it.at, it.snoozed, it.snoozeCount, it.failed) },
        sync = if (next?.failed == true) AlarmSync.FAILED else AlarmSync.NONE,
        receiving = receiving,
        consentRejected = consentRejected,
        consentProvisional = consentProvisional,
        remoteAllowed = remoteAllowed,
    )
}

/** The editor's ringing choice (design `sound`: both · sound · vibrate) ↔ the engine's mode, one to one. */
fun RingingMode.style(): RingStyle = when (this) {
    RingingMode.SOUND -> RingStyle.SOUND_AND_VIBRATION
    RingingMode.SOUND_ONLY -> RingStyle.SOUND_ONLY
    RingingMode.VIBRATE_ONLY -> RingStyle.VIBRATION
}

fun RingStyle.mode(): RingingMode = when (this) {
    RingStyle.SOUND_AND_VIBRATION -> RingingMode.SOUND
    RingStyle.SOUND_ONLY -> RingingMode.SOUND_ONLY
    RingStyle.VIBRATION -> RingingMode.VIBRATE_ONLY
}
