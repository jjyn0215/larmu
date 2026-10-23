package app.larmu.ui.platform

import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.datetime.DayOfWeek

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
    override val localeFormat: LocaleFormat = object : LocaleFormat {
        override fun is24Hour() = true
        override fun firstDayOfWeek() = DayOfWeek.SUNDAY
    },
    override val connectivity: ConnectivityPort = object : ConnectivityPort {
        override val online = MutableStateFlow(true)
    },
    override val account: AccountPort = object : AccountPort {
        override val account = MutableStateFlow<AccountSummary?>(null)
    },
) : PlatformPorts
