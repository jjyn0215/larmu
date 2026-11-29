package app.larmu.ui.together

import androidx.compose.runtime.remember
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
 * A6 the account path (design/final `SH.age`·`SH.under16`·`SH.migrate`): 16+ asked first (no birth date, no ID), yes signs in
 * online only and asks which alarms made before move to the account, no keeps everything on this device. The sign-in itself
 * is I1's: before it, the sheet says it is not ready.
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
                    block: SkikoComposeUiTest.() -> Unit) =
        runSkikoComposeUiTest(size = Size(720f, 2200f), density = Density(2f)) {
            setContent {
                val ports = remember {
                    PreviewPorts(engine = PreviewEngine.withIssues(emptySet(), clock), alarms = PreviewAlarms(alarms), account = account,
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

    @Test fun sixteenAndOverSignsInAndMovesOnlyThePickedAlarms() = withLocale("ko") {
        val account = Account(SignInResult.Done(listOf(wake, gym)))
        val nav = Navigator.start(Route.Together)
        app(account, nav) {
            tap("계정으로 시작 (만 16세 이상)")
            assertTrue(has("만 16세 이상인가요?") && has("생년월일이나 신분증은 받지 않아요") && has("확인했다는 기록만 저장해요"))
            click("네, 만 16세 이상이에요")
            assertEquals(1, account.signIns)
            assertTrue(has("이 기기의 알람을 계정으로 옮길까요?") && has("로그인 전에 만든 알람이 2개 있어요. 옮길 알람만 고르세요."))
            assertTrue(has("2개 옮기기"), "all picked")
            onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox) and hasText("운동", substring = true)).performClick()
            waitForIdle()
            click("1개 옮기기")
            assertEquals(listOf(setOf("a-1")), account.moved)
            assertTrue(has("로그인했어요 · 알람 1개를 계정으로 옮겼어요"))
            assertEquals(listOf(Route.Together), nav.backStack.map { it.route })
            assertTrue(has("아직 그룹이 없어요. 초대 링크로 참여하거나 새로 만들어 보세요."), "함께 signed in")
        }
    }

    @Test fun underSixteenKeepsEverythingOnThisDevice() = withLocale("ko") {
        val account = Account(SignInResult.Done(emptyList()))
        val nav = Navigator.start()
        app(account, nav, alarms = emptyList(), onboarded = false) {
            tap("계정·그룹으로 시작 (만 16세 이상)")
            click("아니요")
            assertTrue(has("이 기기에서 계속 쓸 수 있어요") && has("계정·그룹은 만들지 않았어요. 지금 있는 알람은 이 기기에 그대로 남고, 평소처럼 울려요."))
            click("알람으로 돌아가기")
            assertEquals(0, account.signIns)
            assertEquals(Route.Edit(), nav.top.route, "from the first start: on to making an alarm")
        }
    }

    @Test fun signingInNeedsAConnectionAndIsNotReadyBeforeI1() = withLocale("ko") {
        val offline = Account(SignInResult.Done(emptyList()))
        app(offline, Navigator.start(Route.Together), online = false) {
            tap("계정으로 시작 (만 16세 이상)")
            click("네, 만 16세 이상이에요")
            assertEquals(0, offline.signIns)
            assertTrue(has("로그인하려면 연결이 필요해요"))
        }
        val before = Account(null)
        app(before, Navigator.start(Route.Together)) {
            tap("계정으로 시작 (만 16세 이상)")
            click("네, 만 16세 이상이에요")
            assertTrue(has("이 화면은 준비 중이에요."))
            assertTrue(!has("만 16세 이상인가요?"), "the sheet closes")
        }
    }

    @Test fun nothingMadeBeforeSignsInAtOnce() = withLocale("ko") {
        val account = Account(SignInResult.Done(emptyList()))
        app(account, Navigator.start(Route.Together)) {
            tap("계정으로 시작 (만 16세 이상)")
            click("네, 만 16세 이상이에요")
            assertTrue(has("로그인했어요") && !has("이 기기의 알람을 계정으로 옮길까요?"))
        }
    }

    /** S1-d5: the account ended here without this device asking — why, once, until acknowledged; an unknown reason says it plainly. */
    @Test fun anAccountEndedElsewhereSaysWhyOnce() = withLocale("ko") {
        val account = Account(null)
        app(account, Navigator.start(Route.Today)) {
            assertFalse(has("로그아웃됐어요"))
            account.ended.value = app.larmu.ui.platform.AccountEnd.of("DEVICE_REMOVED")
            waitForIdle()
            assertTrue(has("로그아웃됐어요") && has("다른 기기나 웹에서 이 기기를 계정에서 뺐어요.", substring = true))
            assertTrue(has("로그인 전에 만든 알람은 그대로 울려요.", substring = true))
            click("확인")
            assertEquals(null, account.ended.value, "told once")
            assertFalse(has("다른 기기나 웹에서 이 기기를 계정에서 뺐어요.", substring = true))
            account.ended.value = app.larmu.ui.platform.AccountEnd.of("SOMETHING_NEW")
            waitForIdle()
            assertTrue(has("이 기기의 로그인이 끝났어요. 다시 로그인할 수 있어요.", substring = true), "a reason this version does not know")
        }
        assertEquals(app.larmu.ui.platform.AccountEnd.Reason.REMOTE_SIGN_OUT, app.larmu.ui.platform.AccountEnd.of("REMOTE_SIGN_OUT").reason)
        assertEquals(app.larmu.ui.platform.AccountEnd.Reason.ACCOUNT_DELETED, app.larmu.ui.platform.AccountEnd.of("ACCOUNT_DELETED").reason)
        assertEquals(app.larmu.ui.platform.AccountEnd.Reason.REPLACED, app.larmu.ui.platform.AccountEnd.of("REPLACED_BY_NEW_WEB_SESSION").reason)
        assertEquals(app.larmu.ui.platform.AccountEnd.Reason.OTHER, app.larmu.ui.platform.AccountEnd.of(null).reason)
    }
}
