package app.larmu.desktop.ui

import app.larmu.desktop.engine.DesktopEngineHost
import app.larmu.desktop.engine.DesktopTestRings
import app.larmu.engine.EngineCore
import app.larmu.shared.domain.DraftContent
import app.larmu.shared.protocol.GroupRole
import app.larmu.ui.history.deviceHistory
import app.larmu.ui.history.testHistory
import app.larmu.ui.toItem
import app.larmu.ui.settings.localExportJson
import app.larmu.ui.platform.AccountDataSummary
import app.larmu.ui.platform.AccountPort
import app.larmu.ui.platform.AccountSummary
import app.larmu.ui.platform.AlarmsPort
import app.larmu.ui.platform.AppSettingsPort
import app.larmu.ui.platform.AuthPort
import app.larmu.ui.platform.AuthResult
import app.larmu.ui.platform.ConflictPort
import app.larmu.ui.platform.ConnectivityPort
import app.larmu.ui.platform.DesktopBackPort
import app.larmu.ui.platform.DesktopGlassCapability
import app.larmu.ui.platform.DesktopLocaleFormat
import app.larmu.ui.platform.DeviceOverview
import app.larmu.ui.platform.DeviceWrite
import app.larmu.ui.platform.DevicesPort
import app.larmu.ui.platform.EnginePort
import app.larmu.ui.platform.ExportResult
import app.larmu.ui.platform.FileSavePort
import app.larmu.ui.platform.GlassCapability
import app.larmu.ui.platform.GroupAlarmEdit
import app.larmu.ui.platform.GroupResult
import app.larmu.ui.platform.GroupSchedulePort
import app.larmu.ui.platform.GroupSummary
import app.larmu.ui.platform.GroupsPort
import app.larmu.ui.platform.HapticKind
import app.larmu.ui.platform.Haptics
import app.larmu.ui.platform.HistoryEntry
import app.larmu.ui.platform.HistoryPort
import app.larmu.ui.platform.LinkPort
import app.larmu.ui.platform.LocalSummary
import app.larmu.ui.platform.LocaleFormat
import app.larmu.ui.platform.LogoutCheck
import app.larmu.ui.platform.MySettings
import app.larmu.ui.platform.ParticipationPort
import app.larmu.ui.platform.ParticipationResult
import app.larmu.ui.platform.PendingPort
import app.larmu.ui.platform.PermissionPort
import app.larmu.ui.platform.PlatformPorts
import app.larmu.ui.platform.ReadinessIssue
import app.larmu.ui.platform.RevocationIssue
import app.larmu.ui.platform.RightsPort
import app.larmu.ui.platform.RightsResult
import app.larmu.ui.platform.ScheduleDraft
import app.larmu.ui.platform.ScheduleSave
import app.larmu.ui.platform.SharePort
import app.larmu.ui.platform.mergeHistory
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.test_name
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.Clock
import org.jetbrains.compose.resources.getString
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import kotlin.time.Duration.Companion.days

/**
 * The shared UI's ports on the desktop (plan §7, M10 L5). The engine and the ledger are this process's ([DesktopEngineHost]);
 * the server-backed ports answer "signed out" until the account parts land (L8, L9, Q3) and replace them.
 */
class DesktopPlatformPorts(
    host: DesktopEngineHost,
    tests: DesktopTestRings,
    override val settings: AppSettingsPort,
    override val engine: EnginePort,
    override val alarms: AlarmsPort,
    override val back: DesktopBackPort = DesktopBackPort(),
    override val permissions: PermissionPort = PermissionPort { false },
    override val connectivity: ConnectivityPort = AlwaysOnline,
    override val account: AccountPort = SignedOutAccount,
    override val auth: AuthPort = NoAuth,
    override val participation: ParticipationPort = SignedOutParticipation,
    override val groups: GroupsPort = SignedOutGroups,
    override val schedules: GroupSchedulePort = SignedOutSchedules,
    override val devices: DevicesPort = SignedOutDevices,
    override val pending: PendingPort = NothingPending,
    override val conflicts: ConflictPort = ConflictPort.None,
    /** 소리 고르기's preview (sound-plan L7b); none without the system watchers (tests). */
    override val sounds: app.larmu.ui.platform.SoundPort = app.larmu.ui.platform.SoundPort.None,
    /** 약관·방침·문의 (legal review M1): `xdg-open`, else AWT, in the graph's scope (it ends with the app). */
    override val links: LinkPort,
    window: () -> Frame? = { null },
    rights: ((DesktopPlatformPorts) -> RightsPort)? = null,
) : PlatformPorts {
    override val history: DesktopHistoryPort = DesktopHistoryPort(host, tests)
    override val share: SharePort = ClipboardShare
    override val files: FileSavePort = AwtFileSave(window)
    override val glass: GlassCapability = DesktopGlassCapability()
    override val haptics: Haptics = NoHaptics
    override val localeFormat: LocaleFormat = DesktopLocaleFormat()
    override val rights: RightsPort = rights?.invoke(this) ?: LocalRights(host, tests, files, history, settings)
}

/** PermissionPort from a lambda (desktop fixes are hints only until L7). */
@Suppress("FunctionName")
fun PermissionPort(open: (ReadinessIssue) -> Boolean): PermissionPort = object : PermissionPort {
    override fun openFix(check: ReadinessIssue): Boolean = open(check)
}

/** 기록 on the desktop (A7), as Android's: this device's ledger for the last [HistoryPort.DAYS] days and the test answers. */
class DesktopHistoryPort(private val host: DesktopEngineHost, private val tests: DesktopTestRings, private val clock: Clock = Clock.System) : HistoryPort {
    private val state = MutableStateFlow<List<HistoryEntry>?>(null)
    override val entries: StateFlow<List<HistoryEntry>?> = state.asStateFlow()

    override fun refresh() = host.submit { core -> state.value = read(core) }

    /** On the engine thread. */
    fun read(core: EngineCore): List<HistoryEntry>? {
        val since = clock.now() - HistoryPort.DAYS.days
        val records = core.history(since) ?: return null
        val testIds = tests.ids()
        val titles = records.associate { it.alarmId to it.title }
        val lines = records.filter { it.alarmId !in testIds }.flatMap { deviceHistory(it.alarmId, it.title, it.member) }.filter { it.at >= since }
        val fallback by lazy { runCatching { runBlocking { getString(Res.string.test_name) } }.getOrDefault("Larmu") }
        val testLines = tests.answers().mapNotNull { (id, a) ->
            val at = a.at?.takeIf { it >= since } ?: return@mapNotNull null
            when (a.result) {
                DesktopTestRings.Result.HEARD -> testHistory(id, titles[id] ?: fallback, heard = true, at)
                DesktopTestRings.Result.NOT_HEARD -> testHistory(id, titles[id] ?: fallback, heard = false, at)
                else -> null
            }
        }
        return mergeHistory(lines + testLines, emptyList())
    }
}

/** 내 데이터 before sign-in (A8): this device's summary, export and deletion; the account's parts are L8/L9's. */
private class LocalRights(
    private val host: DesktopEngineHost,
    private val tests: DesktopTestRings,
    private val files: FileSavePort,
    private val history: DesktopHistoryPort,
    private val settings: AppSettingsPort,
) : RightsPort {
    override suspend fun localSummary(): LocalSummary = host.onEngine { core ->
        LocalSummary(core.localAlarmSummaries(tests.ids()).orEmpty().size, history.read(core).orEmpty().size)
    } ?: LocalSummary(0, 0)

    override suspend fun accountSummary(): AccountDataSummary? = null
    override suspend fun exportLocal(): Boolean {
        val json = host.onEngine { core ->
            val alarms = core.localAlarmSummaries(tests.ids()).orEmpty().map { it.toItem() }
            localExportJson(Clock.System.now(), settings.prefs.value, alarms, history.read(core).orEmpty())
        } ?: return false
        return files.save("larmu-this-device.json", "application/json", json.encodeToByteArray())
    }
    override suspend fun reauthenticate(): RightsResult = RightsResult.SignedOut
    override suspend fun export(): ExportResult = ExportResult.Not(RightsResult.SignedOut)
    override suspend fun exportAgain(): ExportResult = ExportResult.Not(RightsResult.SignedOut)
    override suspend fun deleteLocal(): Boolean = host.onEngine { core -> core.deleteLocalData().also { if (it) tests.clear() } } ?: false
    override suspend fun requestDeletion(successors: Map<String, String>): RightsResult = RightsResult.SignedOut
}

/** Invite links and other text go to the clipboard (there is no share sheet on Linux desktops). */
private object ClipboardShare : SharePort {
    override fun shareText(text: String) {
        runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) }
    }
}

/** 내보내기 with AWT's file dialog (the toolkit's own chooser on GNOME/KDE through GTK). */
private class AwtFileSave(private val window: () -> Frame?) : FileSavePort {
    override suspend fun save(suggestedName: String, mimeType: String, bytes: ByteArray): Boolean {
        val dialog = FileDialog(window(), null, FileDialog.SAVE).apply { file = suggestedName }
        dialog.isVisible = true // modal
        val name = dialog.file ?: return false
        return runCatching { File(dialog.directory, name).writeBytes(bytes) }.isSuccess
    }
}

private object NoHaptics : Haptics { override fun perform(kind: HapticKind) = Unit }

/** Online without asking (tests, no system watchers). */
internal object AlwaysOnline : ConnectivityPort { override val online: StateFlow<Boolean> = MutableStateFlow(true) }

private object NoAuth : AuthPort { override suspend fun signInWithGoogle(): AuthResult = AuthResult.Cancelled }

private object SignedOutAccount : AccountPort { override val account: StateFlow<AccountSummary?> = MutableStateFlow(null) }

private object SignedOutParticipation : ParticipationPort {
    override suspend fun groupAlarm(alarmId: String): GroupAlarmEdit? = null
    override suspend fun revokeConsent(alarmId: String, types: Set<app.larmu.shared.domain.ActionType>): GroupAlarmEdit? = null
    override suspend fun setParticipating(alarmId: String, on: Boolean): ParticipationResult = ParticipationResult.Failed
    override suspend fun saveMySettings(alarmId: String, settings: MySettings): ParticipationResult = ParticipationResult.Failed
}

private object SignedOutGroups : GroupsPort {
    override val groups: StateFlow<List<GroupSummary>?> = MutableStateFlow(emptyList())
    override fun refresh() = Unit
    override suspend fun group(groupId: String) = GroupResult.SignedOut
    override suspend fun create(name: String, color: Int, displayName: String) = GroupResult.SignedOut
    override suspend fun createInvite(groupId: String, maxUses: Int) = GroupResult.SignedOut
    override suspend fun invites(groupId: String) = GroupResult.SignedOut
    override suspend fun revokeInvite(inviteId: String) = GroupResult.SignedOut
    override suspend fun previewInvite(token: String) = GroupResult.SignedOut
    override suspend fun acceptInvite(token: String, displayName: String) = GroupResult.SignedOut
    override suspend fun setRole(groupId: String, userId: String, role: GroupRole) = GroupResult.SignedOut
    override suspend fun successor(groupId: String) = GroupResult.SignedOut
    override suspend fun leave(groupId: String, successorUserId: String?, archive: Boolean) = GroupResult.SignedOut
    override suspend fun delete(groupId: String) = GroupResult.SignedOut
    override suspend fun setSharing(groupId: String, on: Boolean) = GroupResult.SignedOut
    override suspend fun occurrences(groupId: String) = GroupResult.SignedOut
}

private object SignedOutSchedules : GroupSchedulePort {
    override suspend fun draft(alarmId: String): ScheduleDraft? = null
    override suspend fun save(alarmId: String?, groupId: String, content: DraftContent, baseRevision: Long, base: DraftContent?) = ScheduleSave.SignedOut
    override suspend fun dropDraft(alarmId: String): Boolean = false
}

private object SignedOutDevices : DevicesPort {
    override val devices: StateFlow<DeviceOverview?> = MutableStateFlow(DeviceOverview(signedIn = false, devices = emptyList(), active = 0, limit = 0))
    override fun refresh() = Unit
    override suspend fun setReceiving(deviceId: String, on: Boolean): DeviceWrite = DeviceWrite.Failed
    override suspend fun ringerOff(deviceId: String): DeviceWrite = DeviceWrite.Failed
    override suspend fun remove(deviceId: String): DeviceWrite = DeviceWrite.Failed
}

private object NothingPending : PendingPort {
    override val revocations: StateFlow<List<RevocationIssue>> = MutableStateFlow(emptyList())
    override fun refresh() = Unit
    override suspend fun logoutCheck(): LogoutCheck = LogoutCheck(0, 0)
}
