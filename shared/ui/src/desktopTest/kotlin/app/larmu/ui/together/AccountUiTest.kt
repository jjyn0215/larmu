package app.larmu.ui.together

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import app.larmu.ui.ProvideResumedLifecycle
import app.larmu.ui.TestPretendard
import app.larmu.ui.app.LarmuApp
import app.larmu.ui.editor.WEEKDAYS
import app.larmu.ui.nav.Navigator
import app.larmu.ui.nav.Route
import app.larmu.ui.platform.AccountPort
import app.larmu.ui.platform.AccountSummary
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.ConnectivityPort
import app.larmu.ui.platform.PreviewAlarms
import app.larmu.ui.platform.PreviewEngine
import app.larmu.ui.platform.PreviewPorts
import app.larmu.ui.platform.PreviewSettings
import app.larmu.ui.platform.SignInResult
import app.larmu.ui.theme.ThemeMode
import app.larmu.ui.withLocale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A6 the account path (design/final `SH.migrate`; PRD rev 9: no age question): 계정으로 시작 goes straight to Google, online only,
 * then asks which alarms made before move to the account. The sign-in itself is I1's: before it, the app says it is not ready.
 */
@OptIn(ExperimentalTestApi::class)
class AccountUiTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    @BeforeTest fun main() = Dispatchers.setMain(Dispatchers.Unconfined)
    @AfterTest fun noMain() = Dispatchers.resetMain()

    private val clock = object : Clock { override fun now() = Instant.parse("2026-10-23T22:00:00Z") }
    private val wake = AlarmItem("a-1", "출근", LocalTime(7, 0), WEEKDAYS, "UTC", true)
    private val gym = AlarmItem("a-2", "운동", LocalTime(7, 30), WEEKDAYS, "UTC", true)

    /** Signs in as 지윤; [result] null answers [SignInResult.Unavailable] (the interface's default, as before I1). */
    private class Account(val result: SignInResult?) : AccountPort {
        override val account = MutableStateFlow<AccountSummary?>(null)
        override val ended = MutableStateFlow<app.larmu.ui.platform.AccountEnd?>(null)
        override fun acknowledgeEnd() { ended.value = null }
        var signIns = 0
        val moved = mutableListOf<Set<String>>()
        override suspend fun signIn(): SignInResult {
            signIns++
            val r = result ?: return SignInResult.Unavailable
            if (r is SignInResult.Done) account.value = AccountSummary("acct-1", "지윤")
            return r
        }
        override suspend fun moveToAccount(alarmIds: Set<String>): Int { moved += alarmIds; return alarmIds.size }
    }

    private fun app(account: Account, nav: Navigator, alarms: List<AlarmItem> = listOf(wake, gym), onboarded: Boolean = true, online: Boolean = true,
                    engine: PreviewEngine = PreviewEngine.withIssues(emptySet(), clock), permissions: app.larmu.ui.platform.PreviewPermissions = app.larmu.ui.platform.PreviewPermissions(),
                    block: SkikoComposeUiTest.() -> Unit) =
        runSkikoComposeUiTest(size = Size(720f, 2200f), density = Density(2f)) {
            setContent {
                val ports = remember {
                    PreviewPorts(engine = engine, alarms = PreviewAlarms(alarms), account = account, permissions = permissions,
                        settings = PreviewSettings(onboarded), connectivity = object : ConnectivityPort { override val online = MutableStateFlow(online) })
                }
                ProvideResumedLifecycle {
                    LarmuApp(ports, ThemeMode.FOLLOW_SKY, reduceMotion = true, navigator = nav, clock = clock, zone = { TimeZone.of("UTC") }, fontFamily = TestPretendard)
                }
            }
            waitForIdle()
            block()
        }

    private fun SkikoComposeUiTest.has(text: String, substring: Boolean = false) =
        onAllNodes(hasText(text, substring = substring), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun SkikoComposeUiTest.tap(text: String) { onNodeWithText(text).performScrollTo().performClick(); waitForIdle() }
    private fun SkikoComposeUiTest.click(text: String) { onNodeWithText(text).performClick(); waitForIdle() }

    /** PRD rev 9 (2026-11-29): no age question — 계정으로 시작 signs in at once, then asks which alarms made before move. */
    @Test fun startingAnAccountSignsInAtOnceAndMovesOnlyThePickedAlarms() = withLocale("ko") {
        val account = Account(SignInResult.Done(listOf(wake, gym)))
        val nav = Navigator.start(Route.Together)
        app(account, nav) {
            tap("계정으로 시작")
            assertEquals(1, account.signIns, "straight to Google")
            assertFalse(has("16세", substring = true), "no age anywhere")
            assertTrue(has("이 기기의 알람을 계정으로 옮길까요?") && has("계정으로 옮길 알람을 고르세요 (2개)."))
            assertTrue(has("2개 옮기기"), "all picked")
            onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox) and hasText("운동", substring = true)).performClick()
            waitForIdle()
            click("1개 옮기기")
            assertEquals(listOf(setOf("a-1")), account.moved)
            assertTrue(has("알람 1개를 계정으로 옮겼어요."))
            assertEquals(listOf(Route.Together), nav.backStack.map { it.route })
            assertTrue(has("그룹 없음"), "함께 signed in")
        }
    }

    /** From the first start too: Google at once; cancelled, 첫 시작 stays as it was. */
    @Test fun theFirstStartsAccountButtonSignsInAtOnce() = withLocale("ko") {
        val account = Account(SignInResult.Cancelled)
        val nav = Navigator.start()
        app(account, nav, alarms = emptyList(), onboarded = false) {
            tap("계정으로 시작")
            assertEquals(1, account.signIns)
            assertFalse(has("16세", substring = true) || has("이 기기에서 계속 쓸 수 있어요"), "no age question, no under-16 sheet")
            assertEquals(Route.Today, nav.top.route)
        }
    }

    @Test fun signingInNeedsAConnectionAndIsNotReadyBeforeI1() = withLocale("ko") {
        val offline = Account(SignInResult.Done(emptyList()))
        app(offline, Navigator.start(Route.Together), online = false) {
            tap("계정으로 시작")
            assertEquals(0, offline.signIns)
            assertTrue(has("로그인하려면 연결이 필요해요"))
        }
        val before = Account(null)
        app(before, Navigator.start(Route.Together)) {
            tap("계정으로 시작")
            assertTrue(has("이 화면은 준비 중이에요."))
        }
    }

    /** Signs in when [answer] is completed (Credential Manager's picker still open until then). */
    private class PendingAccount : AccountPort {
        override val account = MutableStateFlow<AccountSummary?>(null)
        var signIns = 0
        var answer = CompletableDeferred<SignInResult>()
        override suspend fun signIn(): SignInResult {
            signIns++
            val r = answer.await()
            if (r is SignInResult.Done) account.value = AccountSummary("acct-1", "지윤")
            return r
        }
    }

    /**
     * Gemini review of 56ad86d (#1): with no age sheet the buttons stay live while the picker is open. Tapping again (here from
     * 계정·설정, which would stay) neither starts a second sign-in nor cancels the first: its answer is taken where the first
     * tap leads (함께, under the open screen), and once it is over a new tap signs in again.
     */
    @Test fun aTapWhileSigningInIsIgnoredAndTheFirstAnswerIsTaken() = withLocale("ko") {
        val account = PendingAccount()
        val nav = Navigator.start(Route.Together)
        runSkikoComposeUiTest(size = Size(720f, 2200f), density = Density(2f)) {
            setContent {
                val ports = remember { PreviewPorts(engine = PreviewEngine.withIssues(emptySet(), clock), alarms = PreviewAlarms(emptyList()), account = account) }
                ProvideResumedLifecycle {
                    LarmuApp(ports, ThemeMode.FOLLOW_SKY, reduceMotion = true, navigator = nav, clock = clock, zone = { TimeZone.of("UTC") }, fontFamily = TestPretendard)
                }
            }
            waitForIdle()
            tap("계정으로 시작") // 함께: then 함께
            assertEquals(1, account.signIns)
            runOnUiThread { nav.selectTab(Route.History); nav.push(Route.Settings) }
            waitForIdle()
            tap("계정으로 시작") // 계정·설정: would stay
            assertEquals(1, account.signIns, "one sign-in at a time")
            account.answer.complete(SignInResult.Done(emptyList()))
            waitForIdle()
            assertTrue(has("로그인했어요"), "the first sign-in's answer is taken")
            assertEquals(listOf(Route.Together, Route.Settings), nav.backStack.map { it.route }, "where the first tap leads: 함께, under 계정·설정")
        }
    }

    /**
     * Over (cancelled), a new tap signs in again; a process restored afterwards (its saved state taken back, everything
     * remembered gone — desktop has no SaveableStateRegistry, so one is provided here) does not start one nobody asked for.
     */
    @Test fun aSignInOverCanStartAgainAndARestoreStartsNone() = withLocale("ko") {
        val account = Account(SignInResult.Cancelled)
        val nav = Navigator.start(Route.Together)
        var saved: Map<String, List<Any?>>? = null
        var registry: SaveableStateRegistry? = null
        var process by mutableIntStateOf(0)
        runSkikoComposeUiTest(size = Size(720f, 2200f), density = Density(2f)) {
            setContent {
                key(process) {
                    val r = remember { SaveableStateRegistry(saved) { true } }.also { registry = it }
                    CompositionLocalProvider(LocalSaveableStateRegistry provides r) {
                        val ports = remember { PreviewPorts(engine = PreviewEngine.withIssues(emptySet(), clock), alarms = PreviewAlarms(listOf(wake)), account = account) }
                        ProvideResumedLifecycle {
                            LarmuApp(ports, ThemeMode.FOLLOW_SKY, reduceMotion = true, navigator = nav, clock = clock, zone = { TimeZone.of("UTC") }, fontFamily = TestPretendard)
                        }
                    }
                }
            }
            waitForIdle()
            tap("계정으로 시작")
            tap("계정으로 시작")
            assertEquals(2, account.signIns, "the first one was over: the second tap signs in again")
            runOnUiThread { saved = registry!!.performSave(); process++ }
            waitForIdle()
            assertTrue(saved!!.isNotEmpty(), "the shell saved its state")
            assertEquals(2, account.signIns, "restored: no sign-in started by itself")
            assertTrue(has("계정으로 시작"))
        }
    }

    /** redroid 2026-11-30: a failed sign-in says so — not the editor's "저장하지 못했어요". */
    @Test fun aFailedSignInSaysSignInFailed() = withLocale("ko") {
        val failed = Account(SignInResult.Failed)
        app(failed, Navigator.start(Route.Together)) {
            tap("계정으로 시작")
            assertEquals(1, failed.signIns)
            assertTrue(has("로그인 실패. 다시 시도하세요."))
            assertFalse(has("저장하지 못했어요", substring = true))
        }
    }

    @Test fun nothingMadeBeforeSignsInAtOnce() = withLocale("ko") {
        val account = Account(SignInResult.Done(emptyList()))
        app(account, Navigator.start(Route.Together)) {
            tap("계정으로 시작")
            assertTrue(has("로그인했어요") && !has("이 기기의 알람을 계정으로 옮길까요?"))
        }
    }

    /** 2026-12-02: signed in at the plan's limit (not receiving here) is said at once, with the way to tidy up the devices. */
    @Test fun signedInAtTheDeviceLimitSaysSoAndLeadsToTheDevices() = withLocale("ko") {
        val account = Account(SignInResult.Done(emptyList(), receiving = false))
        val nav = Navigator.start(Route.Together)
        app(account, nav) {
            tap("계정으로 시작")
            assertTrue(has("로그인했어요. 알람 받을 기기가 다 차서 이 기기는 아직 알람을 받지 않아요."))
            click("기기 정리")
            assertEquals(Route.Devices, nav.backStack.last().route)
        }
    }

    /**
     * P0 2026-12-02 (S24+): signing in on a device whose notifications were never asked shows Android's prompt at once — the
     * account's alarms come here next, and nothing rang here before to ask in its context.
     */
    @Test fun signingInAsksForNotificationsWhenNeverAsked() = withLocale("ko") {
        val ask = app.larmu.ui.platform.ReadinessIssue.entries.associateWith { app.larmu.ui.platform.ReadinessState.OK } +
            (app.larmu.ui.platform.ReadinessIssue.NOTIFICATIONS to app.larmu.ui.platform.ReadinessState.ASK)
        val permissions = app.larmu.ui.platform.PreviewPermissions()
        app(Account(SignInResult.Done(emptyList())), Navigator.start(Route.Together), engine = PreviewEngine(ask, clock), permissions = permissions) {
            assertEquals(emptyList<app.larmu.ui.platform.ReadinessIssue>(), permissions.opened, "nothing rings here and not signed in: not asked yet")
            tap("계정으로 시작")
            assertTrue(has("로그인했어요"))
            assertEquals(listOf(app.larmu.ui.platform.ReadinessIssue.NOTIFICATIONS), permissions.opened, "asked right after sign-in, once")
        }
    }

    /** S1-d5: the account ended here without this device asking — why, once, until acknowledged; an unknown reason says it plainly. */
    @Test fun anAccountEndedElsewhereSaysWhyOnce() = withLocale("ko") {
        val account = Account(null)
        app(account, Navigator.start(Route.Today)) {
            assertFalse(has("로그아웃됐어요"))
            account.ended.value = app.larmu.ui.platform.AccountEnd.of("DEVICE_REMOVED")
            waitForIdle()
            assertTrue(has("로그아웃됐어요") && has("이 기기가 계정에서 제거됐어요.", substring = true))
            assertTrue(has("로컬 알람은 계속 울려요.", substring = true))
            click("확인")
            assertEquals(null, account.ended.value, "told once")
            assertFalse(has("이 기기가 계정에서 제거됐어요.", substring = true))
            account.ended.value = app.larmu.ui.platform.AccountEnd.of("SOMETHING_NEW")
            waitForIdle()
            assertTrue(has("다시 로그인하세요.", substring = true), "a reason this version does not know")
        }
        assertEquals(app.larmu.ui.platform.AccountEnd.Reason.REMOTE_SIGN_OUT, app.larmu.ui.platform.AccountEnd.of("REMOTE_SIGN_OUT").reason)
        assertEquals(app.larmu.ui.platform.AccountEnd.Reason.ACCOUNT_DELETED, app.larmu.ui.platform.AccountEnd.of("ACCOUNT_DELETED").reason)
        assertEquals(app.larmu.ui.platform.AccountEnd.Reason.REPLACED, app.larmu.ui.platform.AccountEnd.of("REPLACED_BY_NEW_WEB_SESSION").reason)
        assertEquals(app.larmu.ui.platform.AccountEnd.Reason.OTHER, app.larmu.ui.platform.AccountEnd.of(null).reason)
    }
}
