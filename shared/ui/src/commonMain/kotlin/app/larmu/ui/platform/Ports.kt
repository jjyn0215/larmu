package app.larmu.ui.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.RenderEffect
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate

/**
 * Platform capabilities the shared screens reach through (m4-m5-plan §1.6). commonMain sees only these interfaces:
 * Android implements them in androidMain/androidApp (engine, FGS, Direct Boot and receivers stay in androidApp), desktop
 * with fakes until M10. P10 skeleton: each port has the minimum §1.6 names; screens add what they need (P5, A1~A8).
 */
interface PlatformPorts {
    val engine: EnginePort
    val alarms: AlarmsPort
    val participation: ParticipationPort
    val groups: GroupsPort
    val schedules: GroupSchedulePort
    val history: HistoryPort
    val devices: DevicesPort
    val rights: RightsPort
    val pending: PendingPort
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
    val settings: AppSettingsPort
    /** I3-5: the 409 comparisons kept on this device; none before sign-in. */
    val conflicts: ConflictPort get() = ConflictPort.None
    /** M10: approving a PC's QR sign-in from this phone, and the camera that reads the QR; none where no phone approves (U16). */
    val pairing: PairingPort get() = PairingPort.None
    val qrScan: QrScanPort get() = QrScanPort.None
    /** Alarm sound previews and this phone's own sound (docs/sound-plan.md); nothing on a platform without them yet. */
    val sounds: SoundPort get() = SoundPort.None
    /** The terms, the privacy policy and the contact mail outside the app ([LarmuLinks]); none where nothing can open them. */
    val links: LinkPort get() = LinkPort.None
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

    /**
     * Schedules the 1-minute test ring (FR-002) through the real alarm path, at the next whole minute at least 60 s
     * away; [withSound] false = vibrate only. Answers once the engine made and scheduled it (A2 review M2).
     */
    suspend fun startTestRing(withSound: Boolean): TestRingStart

    /**
     * The 1-minute test from the save result (design `res.test`): it rings the way this device rings [alarmId] — its 울림 방식,
     * vibration only when that is 진동 (2026-12-02, S24+ 보고). Without an engine that knows the alarm it is the test with sound.
     */
    suspend fun startTestRing(alarmId: String): TestRingStart = startTestRing(withSound = true)

    /** Every readiness check (PRD 5.2) and its state on this device, read now from the system. */
    fun readiness(): Map<ReadinessIssue, ReadinessState>

    /** What can keep an alarm from ringing on time; empty = ready. A [ReadinessIssue.notice] is never one (nothing to fix). */
    fun readinessIssues(): Set<ReadinessIssue> = readiness().filter { (check, state) -> state != ReadinessState.OK && !check.notice }.keys

    /**
     * The latest test ring that has ended and whose 들렸나요 is not answered (null: none). Older unanswered ones are
     * dropped, a test that never got to ring is dropped silently.
     */
    suspend fun endedTestRing(): EndedTestRing?

    /** Records the answer so it is asked once (history: A7); [heard] null = no answer (it rang out, or 들렸나요 was closed). */
    fun answerTestRing(id: String, heard: Boolean?)
}

/**
 * The readiness checks, in the design's order (READY_KEYS: exact, notif, fullscreen, volume, battery, dnd), then the desktop's
 * (M10 L7a, plan §7): starting at login, ringing with the window closed, and [SLEEP] — the PC asleep or off never rings, a
 * [notice] that is always [ReadinessState.LIMITED] and never counted as something to fix. A platform reports only its checks.
 */
enum class ReadinessIssue(val notice: Boolean = false) {
    EXACT_ALARM, NOTIFICATIONS, FULL_SCREEN_INTENT, ALARM_VOLUME, BATTERY_OPTIMIZATION, DO_NOT_DISTURB,
    AUTOSTART, BACKGROUND, SLEEP(notice = true);

    companion object {
        /** Android's six (the sheet's rows while the platform has not answered yet). */
        val PHONE = listOf(EXACT_ALARM, NOTIFICATIONS, FULL_SCREEN_INTENT, ALARM_VOLUME, BATTERY_OPTIMIZATION, DO_NOT_DISTURB)
    }
}

/**
 * design `rstate`: [OK] 정상; [ASK] 허용 필요 (Android can still show its prompt); [OFF] 꺼짐 (denied or switched off);
 * [CHECK] 확인 필요 (a recommendation: battery optimization); [LIMITED] 제한됨 (Do Not Disturb silences alarms).
 */
enum class ReadinessState { OK, ASK, OFF, CHECK, LIMITED }

/** What scheduling the 1-minute test came to: [Scheduled] at [Scheduled.at]; the OS refused it; storage not unlocked yet. */
sealed interface TestRingStart {
    data class Scheduled(val at: Instant) : TestRingStart
    data object Refused : TestRingStart
    data object Locked : TestRingStart
}

/** A finished test ring: [timedOut] = it rang 10 minutes unanswered (no question, only a notice). */
data class EndedTestRing(val id: String, val timedOut: Boolean)

/**
 * Fixing a readiness check. There is no result callback (A1 review L3): while the user is in the system screen the
 * activity may be recreated or the process killed, so the screens read the state again when they resume.
 */
interface PermissionPort {
    /**
     * Opens what fixes [check]: Android's notification prompt while it still asks, otherwise the system screen for that
     * check, falling back to the app's details screen (some makers lack a screen). False when nothing could be opened.
     */
    fun openFix(check: ReadinessIssue): Boolean
}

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

/**
 * Opens an address outside the app ([CheckedLink]): a page in the system's browser, or a new mail in the mail app.
 *
 * The opening starts at once and goes on to its end in the port's own time, whatever becomes of the caller: the person asked for
 * it, and what has started cannot be taken back (Android's is done before it returns; the desktop's `xdg-open` opens the page
 * whatever the screen does), so a screen left meanwhile does not stop the rest either (the desktop's AWT after a failed
 * `xdg-open`). Only the answer is the caller's: false when nothing could open it (no browser or mail app, a headless desktop),
 * known when the desktop has heard from `xdg-open` and then AWT. A caller that is gone stops waiting for it and shows nothing.
 */
interface LinkPort {
    fun open(link: CheckedLink): Deferred<Boolean>

    companion object {
        val None: LinkPort = object : LinkPort {
            override fun open(link: CheckedLink): Deferred<Boolean> = CompletableDeferred(false)
        }
    }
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

    /**
     * The platform draws its own edge arrow while a back gesture drags (Android: the system's back affordance), so the app
     * draws none of its own (2026-11-30 decision: two showed). Where false (desktop) the app's arrow, css `.back-arrow`, is it.
     */
    val drawsBackArrow: Boolean get() = false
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

/** What this device remembers about the app itself (A2: the first start; A8 adds language, 12/24, theme, …). */
interface AppSettingsPort {
    /**
     * Past the first start (design `onboarded`): an alarm was saved here once, or the account path was taken. Until
     * then an empty 오늘 is the 첫 시작 screen; afterwards it is 오늘's own empty state.
     */
    val onboarded: StateFlow<Boolean>

    fun setOnboarded()

    /**
     * The owner change last dismissed with 확인 for [key] (account and group, design G9b — web `ownerSeen.*`): the notice
     * stays hidden for that change on this device, and shows again for a newer one.
     */
    fun ownerNoticeSeen(key: String): Instant? = null

    fun setOwnerNoticeSeen(key: String, at: Instant) = Unit

    /** 계정·설정 (A8): display, time format, week start, theme, the new alarms' zone, the volume keys while ringing. */
    val prefs: StateFlow<AppPrefs>

    fun updatePrefs(change: (AppPrefs) -> AppPrefs)

    /** This build's version for the settings foot (empty in previews). */
    val appVersion: String get() = ""

    /** The desktop app's own switches and its quit (M10 L10); null on Android. */
    val desktop: DesktopSettings? get() = null
}

/**
 * What only the desktop app has (M10, plan §2/§7): whether closing the window keeps it running so alarms ring (U1, on by
 * default), starting at login (U2, an XDG autostart entry; [autostartAvailable] false when the app was not installed), and
 * quitting — the tray's menu does it too, but stock GNOME has no tray.
 */
interface DesktopSettings {
    val keepRunning: StateFlow<Boolean>
    fun setKeepRunning(on: Boolean)
    val autostart: StateFlow<Boolean>
    val autostartAvailable: Boolean
    fun setAutostart(on: Boolean): Boolean
    fun quit()
    /** No keyring (Secret Service) to keep the sign-in in: it is in an owner-only file (review 2-8, said in settings). */
    val secretsInFile: Boolean get() = false
    /**
     * A newer version in the Linux repository (M10 plan §6.1, read once a day by a packaged app), or null: 오늘 says so in one
     * line and settings says how — through the system's updates. Never set where the app was not installed from a package.
     */
    val newVersion: StateFlow<String?> get() = NoNewVersion
}

private val NoNewVersion: StateFlow<String?> = MutableStateFlow(null)

/** Who is signed in, as the header shows it (avatar initial, settings label). Null = local only, before sign-in. */
interface AccountPort {
    val account: StateFlow<AccountSummary?>

    /**
     * S1-d5: the account ended on this device without this device asking (signed out elsewhere, this device removed, the
     * account deleted — a 401 SESSION_REVOKED or the SESSION_REVOKED push): why, until the person has been told
     * ([acknowledgeEnd]). Null otherwise; this device's own sign-out and deletion say nothing here (their screens do).
     */
    val ended: StateFlow<AccountEnd?> get() = AccountEnd.NONE

    fun acknowledgeEnd() {}

    /**
     * 로그아웃 (design `finishLogout`): revocations are tried first and stay queued for this account; drafts and the account's
     * copy on this device go; local alarms stay (I1). False when it could not be done.
     */
    suspend fun signOut(): Boolean = false

    /**
     * After the 16+ self-confirmation (FR-026, design `SH.age`): Google (Credential Manager), then the server account with
     * [app.larmu.shared.protocol.PolicyVersions] — I1. [SignInResult.Done] lists the alarms made before sign-in that could
     * move to the account (design `SH.migrate`).
     */
    suspend fun signIn(): SignInResult = SignInResult.Unavailable

    /** Moves [alarmIds] (made before sign-in) to the account; the others stay on this device only. Returns how many moved. */
    suspend fun moveToAccount(alarmIds: Set<String>): Int = 0
}

/** Why the account ended here (S1-d5 `SessionRevokeReason`); [Reason.OTHER] for a reason this version does not know, or none. */
data class AccountEnd(val reason: Reason) {
    enum class Reason { SIGNED_OUT, REMOTE_SIGN_OUT, DEVICE_REMOVED, ACCOUNT_DELETED, REPLACED, OTHER }

    companion object {
        val NONE: StateFlow<AccountEnd?> = kotlinx.coroutines.flow.MutableStateFlow<AccountEnd?>(null)

        /** The server's reason code (`SessionRevokeReason`), unknown or absent → [Reason.OTHER]. */
        fun of(code: String?) = AccountEnd(when (code) {
            "SIGNED_OUT" -> Reason.SIGNED_OUT
            "REMOTE_SIGN_OUT" -> Reason.REMOTE_SIGN_OUT
            "DEVICE_REMOVED" -> Reason.DEVICE_REMOVED
            "ACCOUNT_DELETED" -> Reason.ACCOUNT_DELETED
            "REPLACED_BY_NEW_WEB_SESSION" -> Reason.REPLACED
            else -> Reason.OTHER
        })
    }
}

sealed interface SignInResult {
    /** [receiving] false: signed in at the plan's alarm-device limit, so this device does not receive (FR-004: nothing removed). */
    data class Done(val local: List<AlarmItem>, val receiving: Boolean = true) : SignInResult
    data object Cancelled : SignInResult
    data object NeedsConnection : SignInResult
    data object Failed : SignInResult
    /** Not in this build yet (the sign-in itself is I1). */
    data object Unavailable : SignInResult
}

data class AccountSummary(val accountId: String, val displayName: String, val maskedEmail: String? = null) {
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

    /** Full weekday name (월요일 · Monday): what TalkBack reads on a day button. */
    fun weekdayLong(day: DayOfWeek): String

    /** A place name for an IANA zone (서울 · Los Angeles) in badges; the ID itself when the platform has none. */
    fun zoneName(zoneId: String): String

    /** A country's name for its ISO 3166 code (대한민국 · South Korea), for the time zone sheet; the code when unknown. */
    fun countryName(code: String): String = code
}

/** Date patterns the screens use (skeletons resolved per locale, so order and punctuation follow the region). */
enum class DateStyle {
    /** 10월 24일 토요일 · Saturday, Oct 24 (the 오늘 kicker). */
    WEEKDAY_LONG,

    /** 10월 25일 (일) · Sun, Oct 25 (a day further than tomorrow, badge dates). */
    WEEKDAY_SHORT,
}

/**
 * An address as the account card shows it (design `acct`: `ji•••@gmail.com`): the first letters of its name, the rest hidden, its
 * domain. The only form of it kept or shown here. Null for something that is no address.
 */
fun maskEmail(email: String): String? {
    val at = email.indexOf('@')
    if (at <= 0 || at == email.lastIndex) return null
    return email.take(if (at > 2) 2 else 1) + "•••" + email.substring(at)
}
