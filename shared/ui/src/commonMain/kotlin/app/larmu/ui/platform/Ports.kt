package app.larmu.ui.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.RenderEffect
import kotlinx.coroutines.flow.StateFlow
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate

/**
 * Platform capabilities the shared screens reach through (m4-m5-plan §1.6). commonMain sees only these interfaces:
 * Android implements them in androidMain/androidApp (engine, FGS, Direct Boot and receivers stay in androidApp), desktop
 * with fakes until M10. P10 skeleton: each port has the minimum §1.6 names; screens add what they need (P5, A1~A8).
 */
interface PlatformPorts {
    val engine: EnginePort
    val alarms: AlarmsPort
    val permissions: PermissionPort
    val auth: AuthPort
    val share: SharePort
    val files: FileSavePort
    val back: BackPort
    val glass: GlassCapability
    val haptics: Haptics
    val localeFormat: LocaleFormat
    val connectivity: ConnectivityPort
    val account: AccountPort
}

val LocalPlatformPorts = staticCompositionLocalOf<PlatformPorts> { error("PlatformPorts not provided: wrap the UI in ProvidePlatformPorts") }

/** Pass one remembered instance: a new [PlatformPorts] object changes a static local and recomposes the whole UI. */
@Composable
fun ProvidePlatformPorts(ports: PlatformPorts, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalPlatformPorts provides ports, content = content)
}

/** Alarm engine as the screens see it. A successful schedule is reported as scheduled, never as a ring (AGENTS.md). */
interface EnginePort {
    /** Re-plans OS alarms from the local ledger after a change (Android: reconcile; desktop: no engine until M10). */
    fun requestReschedule()

    /** Starts a test ring now; [withSound] false = vibrate only. */
    fun startTestRing(withSound: Boolean)

    /** What can keep an alarm from ringing on time (PRD 5.2); empty = ready. */
    fun readinessIssues(): Set<ReadinessIssue>
}

enum class ReadinessIssue { EXACT_ALARM, NOTIFICATIONS, FULL_SCREEN_INTENT, ALARM_VOLUME, DO_NOT_DISTURB, BATTERY_OPTIMIZATION }

interface PermissionPort {
    fun isGranted(permission: AppPermission): Boolean

    /** Shows the system request or settings screen; [onResult] receives the state afterwards. */
    fun request(permission: AppPermission, onResult: (granted: Boolean) -> Unit)
}

enum class AppPermission { NOTIFICATIONS, EXACT_ALARM, FULL_SCREEN_INTENT, IGNORE_BATTERY_OPTIMIZATIONS }

/** Google sign-in (Android Credential Manager, desktop browser OAuth); the ID token goes to the server session API. */
interface AuthPort {
    suspend fun signInWithGoogle(): AuthResult
}

sealed interface AuthResult {
    class Success(val idToken: String) : AuthResult {
        override fun toString() = "Success(idToken=<redacted>)"
    }
    data object Cancelled : AuthResult
    data class Failed(val reason: String) : AuthResult
}

/** Invite links (`https://larmu.app/invite#<token>`) and other plain text. */
interface SharePort {
    fun shareText(text: String)
}

/** Data export (Android SAF, desktop file chooser); false when the user cancels or the write fails. */
interface FileSavePort {
    suspend fun save(suggestedName: String, mimeType: String, bytes: ByteArray): Boolean
}

/** System back: Android predictive back (androidMain), desktop Esc. */
interface BackPort {
    @Composable
    fun Handler(enabled: Boolean, onBack: () -> Unit)

    /**
     * Back with gesture progress (Android 13+ predictive back): [onProgress] follows the finger, then either [onBack]
     * (committed) or [onCancel]. Platforms without a back gesture call [onBack] only.
     */
    @Composable
    fun PredictiveHandler(enabled: Boolean, onProgress: (BackProgress) -> Unit, onCancel: () -> Unit, onBack: () -> Unit) =
        Handler(enabled, onBack)
}

/** [fraction] 0..1 of the back gesture; [fromLeftEdge] false when it started at the right edge. */
data class BackProgress(val fraction: Float, val fromLeftEdge: Boolean)

/**
 * Real background blur available (Android API 31+, not low-RAM, not battery saver); otherwise solid glass tokens.
 * Implementations may back [blurAvailable] with snapshot state so readers recompose when battery saver toggles.
 */
interface GlassCapability {
    fun blurAvailable(): Boolean

    /**
     * Backdrop filter for one glass role: Gaussian blur [blurRadiusPx] (render-effect radius) then [saturation]
     * (CSS `saturate()`, 1 = none). Null draws the tinted glass without blur.
     */
    fun backdropEffect(blurRadiusPx: Float, saturation: Float): RenderEffect? = null
}

interface Haptics {
    fun perform(kind: HapticKind)
}

enum class HapticKind { TICK, CONFIRM, REJECT }

/** Network reachability for the online-only writes (design/final `requireOnline`: groups, invites, roles, sign-in). */
interface ConnectivityPort {
    val online: StateFlow<Boolean>
}

/** Who is signed in, as the header shows it (avatar initial, settings label). Null = local only, before sign-in. */
interface AccountPort {
    val account: StateFlow<AccountSummary?>
}

data class AccountSummary(val accountId: String, val displayName: String) {
    /** First character of the display name for the avatar (user input: shown as text, never formatted). */
    val initial: String get() = displayName.trim().take(1).ifEmpty { "?" }

    override fun toString() = "AccountSummary(accountId=$accountId, displayName=<redacted>)"
}

/**
 * Regional format the screens follow: 12/24-hour clock, first day of the week, and the platform's localized date and
 * zone names (CLDR patterns on Android). Words the design writes out (오늘·내일, 남은 시간) come from the string contract.
 */
interface LocaleFormat {
    fun is24Hour(): Boolean
    fun firstDayOfWeek(): DayOfWeek

    /** [date] in the user's language and region, as [style] says. */
    fun formatDate(date: LocalDate, style: DateStyle): String

    /** Abbreviated weekday name (월 · Mon) for repeat days. */
    fun weekdayShort(day: DayOfWeek): String

    /** A place name for an IANA zone (서울 · Los Angeles) in badges; the ID itself when the platform has none. */
    fun zoneName(zoneId: String): String
}

/** Date patterns the screens use (skeletons resolved per locale, so order and punctuation follow the region). */
enum class DateStyle {
    /** 10월 24일 토요일 · Saturday, Oct 24 (the 오늘 kicker). */
    WEEKDAY_LONG,

    /** 10월 25일 (일) · Sun, Oct 25 (a day further than tomorrow, badge dates). */
    WEEKDAY_SHORT,
}
