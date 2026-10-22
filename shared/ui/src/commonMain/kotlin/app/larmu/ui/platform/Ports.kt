package app.larmu.ui.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.datetime.DayOfWeek

/**
 * Platform capabilities the shared screens reach through (m4-m5-plan §1.6). commonMain sees only these interfaces:
 * Android implements them in androidMain/androidApp (engine, FGS, Direct Boot and receivers stay in androidApp), desktop
 * with fakes until M10. P10 skeleton: each port has the minimum §1.6 names; screens add what they need (P5, A1~A8).
 */
interface PlatformPorts {
    val engine: EnginePort
    val permissions: PermissionPort
    val auth: AuthPort
    val share: SharePort
    val files: FileSavePort
    val back: BackPort
    val glass: GlassCapability
    val haptics: Haptics
    val localeFormat: LocaleFormat
}

val LocalPlatformPorts = staticCompositionLocalOf<PlatformPorts> { error("PlatformPorts not provided: wrap the UI in ProvidePlatformPorts") }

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
}

/** Real background blur available (Android API 31+, not low-RAM, not battery saver); otherwise solid glass tokens. */
interface GlassCapability {
    fun blurAvailable(): Boolean
}

interface Haptics {
    fun perform(kind: HapticKind)
}

enum class HapticKind { TICK, CONFIRM, REJECT }

/** Regional format the screens follow: 12/24-hour clock and first day of the week. */
interface LocaleFormat {
    fun is24Hour(): Boolean
    fun firstDayOfWeek(): DayOfWeek
}
