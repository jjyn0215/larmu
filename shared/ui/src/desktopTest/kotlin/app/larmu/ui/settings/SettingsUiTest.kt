package app.larmu.ui.settings

import app.larmu.ui.platform.maskEmail
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import app.larmu.shared.domain.ActionType
import app.larmu.shared.protocol.GroupRole
import app.larmu.ui.ProvideResumedLifecycle
import app.larmu.ui.TestPretendard
import app.larmu.ui.app.LarmuApp
import app.larmu.ui.editor.WEEKDAYS
import app.larmu.ui.nav.Navigator
import app.larmu.ui.nav.Route
import app.larmu.ui.platform.AccountDataSummary
import app.larmu.ui.platform.AccountPort
import app.larmu.ui.platform.AccountSummary
import app.larmu.ui.platform.AlarmGroupRef
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.ConnectivityPort
import app.larmu.ui.platform.DeviceKind
import app.larmu.ui.platform.DeviceOverview
import app.larmu.ui.platform.DeviceRow
import app.larmu.ui.platform.GroupMember
import app.larmu.ui.platform.GroupSummary
import app.larmu.ui.platform.GroupView
import app.larmu.ui.platform.LocalSummary
import app.larmu.ui.platform.LogoutCheck
import app.larmu.ui.platform.PreviewAlarms
import app.larmu.ui.platform.PreviewDevices
import app.larmu.ui.platform.PreviewEngine
import app.larmu.ui.platform.PreviewGroups
import app.larmu.ui.platform.PreviewPending
import app.larmu.ui.platform.PreviewPorts
import app.larmu.ui.platform.PreviewRights
import app.larmu.ui.platform.PreviewSettings
import app.larmu.ui.platform.RevocationIssue
import app.larmu.ui.platform.VolumeKeyAction
import app.larmu.ui.theme.ThemeMode
import app.larmu.ui.withLocale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.Clock
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * A8 계정·설정 · 기기 · 내 데이터 · 계정 삭제 (design/final `settings`·`devices`·`data`·`delete`): the display choices applied
 * app-wide, the volume keys (nothing by default), revocations not sent yet told apart (offline / refused / retrying), the
 * device limit from the server (over it: kept, told), receive switches and a browser's ringer, the export with re-auth and
 * its 15 minutes, this device's data deleted, the account deletion with successors and its status.
 */
@OptIn(ExperimentalTestApi::class)
class SettingsUiTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    @BeforeTest fun main() = Dispatchers.setMain(Dispatchers.Unconfined)
    @AfterTest fun noMain() = Dispatchers.resetMain()

    private var now = Instant.parse("2026-10-23T22:00:00Z")
    private val clock = object : Clock { override fun now() = now }
    private val me = "00000000-0000-4000-8000-0000000000aa"
    private val familyId = "00000000-0000-4000-8000-00000000f00d"

    private inner class Rig(signedIn: Boolean) {
        val settings = PreviewSettings()
        val account = MutableStateFlow(if (signedIn) AccountSummary("acct-1", "지윤") else null)
        var signOuts = 0
        val online = MutableStateFlow(true)
        var pending = PreviewPending()
        var devices = PreviewDevices()
        var rights = PreviewRights(signedIn = signedIn, clock = clock)
        var groups = PreviewGroups(signedIn = signedIn)
        var alarms = PreviewAlarms(emptyList())
    }

    private fun app(rig: Rig, nav: Navigator, block: SkikoComposeUiTest.() -> Unit) =
        runSkikoComposeUiTest(size = Size(720f, 3200f), density = Density(2f)) {
            setContent {
                val ports = remember {
                    PreviewPorts(
                        engine = PreviewEngine.withIssues(emptySet(), clock), alarms = rig.alarms, groups = rig.groups, settings = rig.settings,
                        devices = rig.devices, rights = rig.rights, pending = rig.pending,
                        account = object : AccountPort {
                            override val account = rig.account
                            override suspend fun signOut(): Boolean { rig.signOuts++; rig.account.value = null; return true }
                        },
                        connectivity = object : ConnectivityPort { override val online = rig.online },
                    )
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
    private fun SkikoComposeUiTest.option(label: String) {
        onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton) and hasText(label)).performScrollTo().performClick()
        waitForIdle()
    }
    private fun SkikoComposeUiTest.selected(label: String) = onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton) and hasText(label))
        .fetchSemanticsNodes().any { it.config.getOrNull(SemanticsProperties.Selected) == true }
    private fun settings() = Navigator.start().apply { push(Route.Settings) }

    /** css `.row .seg { max-width: 240px }`: the choice takes what it needs, not the row. */
    @Test fun theSegmentsInARowAreNotWiderThanTheDesign() = withLocale("ko") {
        app(Rig(signedIn = true), settings()) {
            val width = onNodeWithContentDescription("시간 형식").getBoundsInRoot().let { it.right - it.left }
            assertTrue(width <= 240.dp, "$width")
        }
    }

    /** Design `acct`: the address is shown masked, never as it is. */
    @Test fun theAccountCardShowsTheMaskedAddress() = withLocale("ko") {
        val rig = Rig(signedIn = true)
        rig.account.value = AccountSummary("acct-1", "지윤", maskEmail("jiyun@gmail.com"))
        app(rig, settings()) {
            assertTrue(has("ji•••@gmail.com"))
        }
    }

    @Test fun anAddressIsMaskedToItsFirstLettersAndDomain() {
        assertEquals("ji•••@gmail.com", maskEmail("jiyun@gmail.com"))
        assertEquals("j•••@b.co", maskEmail("jy@b.co"), "a short name keeps less")
        assertEquals("a•••@b.co", maskEmail("a@b.co"))
        assertEquals(null, maskEmail("no-address"))
        assertEquals(null, maskEmail("@b.co"))
    }

    @Test fun displayChoicesApplyAndTheVolumeKeysDoNothingByDefault() = withLocale("ko") {
        val rig = Rig(signedIn = false)
        app(rig, settings()) {
            assertTrue(has("로그인하지 않아도 이 기기의 알람은 그대로 울려요.", substring = true) && has("계정으로 시작"))
            assertTrue(selected("아무 동작 안 함"), "the volume keys do nothing by default")
            option("스누즈")
            assertEquals(VolumeKeyAction.SNOOZE, rig.settings.prefs.value.volumeKeys)
            assertTrue(has("07:30 · 19:30"), "24-hour here by default")
            option("12시간")
            assertEquals(false, rig.settings.prefs.value.h24)
            assertTrue(has("7:30", substring = true) && !has("07:30 · 19:30"), "applied app-wide at once (the ports carry it)")
            option("항상 어둡게")
            assertEquals(ThemeMode.ALWAYS_DARK, rig.settings.prefs.value.theme)
            assertTrue(has("아침에도 어두운 하늘"))
            tap("주 시작 요일")
            option("월요일")
            assertEquals(DayOfWeek.MONDAY, rig.settings.prefs.value.weekStart)
            tap("언어")
            option("English (영어)")
            assertEquals("en", rig.settings.prefs.value.language)
            assertTrue(has("지역 형식(날짜·주 시작)은 시스템 설정을 따라요", substring = true))
        }
    }

    @Test fun revocationsNotSentYetSayOfflineRefusedOrRetrying() = withLocale("ko") {
        val rig = Rig(signedIn = true)
        rig.alarms = PreviewAlarms(listOf(AlarmItem("g-1", "스터디", LocalTime(7, 0), WEEKDAYS, "UTC", true, group = AlarmGroupRef(familyId, "우리 가족"))))
        rig.pending = PreviewPending(listOf(
            RevocationIssue(RevocationIssue.Kind.CONSENT, "g-1", 2, status = null, refused = null),
            RevocationIssue(RevocationIssue.Kind.SHARING, familyId, 1, status = 422, refused = 422),
            RevocationIssue(RevocationIssue.Kind.RECEIVE, "this", 3, status = 503, refused = null),
        ))
        rig.groups = PreviewGroups(listOf(GroupView(GroupSummary(familyId, "우리 가족", 1, GroupRole.MEMBER, 2), listOf(GroupMember(me, "지윤", GroupRole.MEMBER, now, me = true)))), me = me)
        rig.devices = PreviewDevices(DeviceOverview(true, listOf(DeviceRow("this", "Pixel 8", DeviceKind.PHONE, current = true)), 0, 3))
        app(rig, settings()) {
            assertTrue(has("아직 서버에 보내지 못한 끄기"))
            assertTrue(has("스터디 · 연결되면 보내요"), "no answer is not an error")
            assertTrue(has("우리 가족 · 서버가 받지 않았어요(HTTP 422) · 앱을 업데이트하거나 문의해 주세요"))
            assertTrue(has("이 기기 · 다시 보내는 중 · 3번 시도했어요"))
            assertTrue(has("이 기기에서는 이미 꺼져 있어요.", substring = true))
        }
    }

    @Test fun sharingRemoteConsentsAndLogoutWithWhatIsLeft() = withLocale("ko") {
        val rig = Rig(signedIn = true)
        rig.groups = PreviewGroups(listOf(GroupView(GroupSummary(familyId, "우리 가족", 1, GroupRole.MEMBER, 2), listOf(GroupMember(me, "지윤", GroupRole.MEMBER, now, me = true)))), me = me)
        rig.alarms = PreviewAlarms(listOf(AlarmItem("g-1", "스터디", LocalTime(7, 0), WEEKDAYS, "UTC", true, group = AlarmGroupRef(familyId, "우리 가족"),
            remoteAllowed = setOf(ActionType.SNOOZE))))
        rig.pending = PreviewPending(check = LogoutCheck(drafts = 1, revocations = 2))
        val nav = settings()
        app(rig, nav) {
            assertTrue(has("스누즈 · 다른 멤버에게서 받기"), "what others may do to mine")
            onNodeWithContentDescription("우리 가족에 내 응답 공개").performScrollTo().performClick()
            waitForIdle()
            click("공개하기")
            assertTrue(rig.groups.groups.value!!.single().shareResponse)
            tap("로그아웃")
            assertTrue(has("아직 보내지 못한 변경이 있어요") && has("미전송 철회 2개 · 일정 초안 1개.", substring = true))
            click("초안 버리고 로그아웃")
            assertEquals(1, rig.signOuts)
            assertEquals(listOf(Route.Today), nav.backStack.map { it.route })
            assertTrue(has("로그아웃했어요 · 계정 알람 예약을 이 기기에서 지웠어요"))
        }
    }

    @Test fun devicesCountAgainstTheServersLimitAndNothingIsRemovedForTheUser() = withLocale("ko") {
        val rig = Rig(signedIn = true)
        rig.devices = PreviewDevices(DeviceOverview(true, listOf(
            DeviceRow("this", "Galaxy A40", DeviceKind.PHONE, "Android 11", current = true, receiving = false),
            DeviceRow("p8", "Pixel 8", DeviceKind.PHONE, "Android 15", receiving = true),
            DeviceRow("tab", "Galaxy Tab S9", DeviceKind.TABLET, "Android 14", receiving = true, failedAlarms = 1),
            DeviceRow("s24", "Galaxy S24+", DeviceKind.PHONE, "Android 16", receiving = true),
            DeviceRow("k11", "IMUZ K11", DeviceKind.TABLET, "Android 15", receiving = true),
            DeviceRow("web", "Chrome · Windows", DeviceKind.WEB, ringer = true),
        ), active = 4, limit = 3, webRingerLimit = 1, webSessionLimit = 2))
        val nav = Navigator.start().apply { push(Route.Settings); push(Route.Devices) }
        app(rig, nav) {
            assertTrue(has("4") && has("/ 3") && has("무료 플랜 · 알람 받을 기기 3대 · 울리는 브라우저 1개 · 웹 로그인 2개"))
            assertTrue(has("지금 4대가 알람을 받고 있어요(이 플랜은 3대).", substring = true), "already over the limit: kept, told")
            assertTrue(has("실패 1개", substring = true))
            onNodeWithContentDescription("Galaxy A40 알람 받기").performScrollTo().performClick()
            waitForIdle()
            assertTrue(has("알람 받을 기기는 3대까지예요"), "422: turn another one off first")
            click("확인")
            onNodeWithContentDescription("Chrome · Windows에서 보조 울림 끄기").performScrollTo().performClick()
            waitForIdle()
            assertEquals(listOf("web"), rig.devices.ringersOff)
            mainClock.advanceTimeBy(6_000) // the snackbar before goes first
            rig.devices.online = false
            rig.online.value = false
            onNodeWithContentDescription("Pixel 8 알람 받기").performScrollTo().performClick()
            waitForIdle()
            assertTrue(has("연결되면 Pixel 8 받기를 꺼요", substring = true), "off offline: queued, said")
            assertTrue(has("꺼짐") && has("연결되면 서버에 알려요"), "its line: off, the server told when connected (two texts)")
        }
        app(Rig(signedIn = false), Navigator.start().apply { push(Route.Devices) }) {
            assertTrue(has("Pixel 8 · 이 기기") && has("이 설치의 정보만 보여요.", substring = true))
        }
    }

    @Test fun signedOutTheExportIsThisDevicesFileAndItsDataCanBeDeleted() = withLocale("ko") {
        val rig = Rig(signedIn = false)
        rig.rights.local = LocalSummary(alarms = 2, history = 5)
        app(rig, Navigator.start().apply { push(Route.Data) }) {
            assertTrue(has("이 기기에만 있는 알람 2개 · 기록 5건. 서버로 보내지 않아요."))
            tap("이 기기 데이터 JSON으로 내보내기")
            assertEquals(1, rig.rights.exportsLocal)
            assertTrue(has("완료 · 이 기기 데이터 파일을 받았어요"))
            mainClock.advanceTimeBy(6_000) // the snackbar before goes first
            tap("이 기기 데이터 삭제")
            click("지우기")
            assertEquals(1, rig.rights.deletedLocal)
            assertTrue(has("이 기기에만 있는 알람 0개 · 기록 0건. 서버로 보내지 않아요."), "read again")
            assertTrue(has("이 기기 데이터를 지웠어요"), "said")
            assertFalse(has("계정 삭제"), "no account to delete")
        }
    }

    @Test fun signedInTheExportNeedsARecentSignInAndItsLinkLasts15Minutes() = withLocale("ko") {
        val rig = Rig(signedIn = true)
        rig.rights.account = AccountDataSummary(alarms = 3, groups = 1, devices = 2, history = 7)
        app(rig, Navigator.start().apply { push(Route.Data) }) {
            assertTrue(has("알람 3개 · 그룹 1개 · 기기 2대", substring = true))
            tap("JSON으로 내보내기")
            assertTrue(has("본인 확인") && has("내 정보를 내보내려면 Google 계정으로 다시 확인해요.", substring = true))
            assertFalse(has("(시연)", substring = true), "the design's demo note is gone")
            click("이 계정으로 확인")
            assertEquals(1, rig.rights.exports)
            assertTrue(has("완료 · 파일을 받았어요(링크 15분 유효)"))
            tap("다시 받기")
            assertEquals(2, rig.rights.exports, "the same file while the link lasts")
            now += 16.minutes
            tap("다시 받기")
            assertTrue(has("본인 확인"), "after 15 minutes: a new re-auth")
        }
    }

    /** I1 review 6: the account's counts need the same recent sign-in (D8): they appear once it is there. */
    @Test fun theAccountsCountsAppearAfterTheSignIn() = withLocale("ko") {
        val rig = Rig(signedIn = true)
        rig.rights.account = AccountDataSummary(alarms = 3, groups = 1, devices = 2, history = 7)
        rig.rights.accountNeedsReauth = true
        app(rig, Navigator.start().apply { push(Route.Data) }) {
            assertFalse(has("알람 3개 · 그룹 1개 · 기기 2대", substring = true), "not before the re-auth")
            tap("JSON으로 내보내기")
            click("이 계정으로 확인")
            assertTrue(has("알람 3개 · 그룹 1개 · 기기 2대", substring = true), "read again after it")
        }
    }

    /**
     * 화면 점검 결정 3: the account's card is there before the recent sign-in, saying what it takes; the sign-in from it reads the
     * counts and starts no export.
     */
    @Test fun theAccountsCardAsksForTheSignInThenShowsTheCounts() = withLocale("ko") {
        val rig = Rig(signedIn = true)
        rig.rights.account = AccountDataSummary(alarms = 3, groups = 1, devices = 2, history = 7)
        rig.rights.accountNeedsReauth = true
        app(rig, Navigator.start().apply { push(Route.Data) }) {
            assertTrue(has("계정(서버)"), "the card is there")
            assertTrue(has("다시 확인하면 서버에 있는 내 데이터 수를 볼 수 있어요."))
            tap("다시 확인하고 보기")
            assertTrue(has("서버에 있는 내 데이터 수를 보려면 Google 계정으로 다시 확인해요."))
            click("이 계정으로 확인")
            assertTrue(has("알람 3개 · 그룹 1개 · 기기 2대", substring = true))
            assertFalse(has("다시 확인하고 보기"))
            assertEquals(0, rig.rights.exports, "the counts only")
        }
    }

    /** I1 review 6: a closed save is not a failure — the file is still there while its link lasts, no new job. */
    @Test fun aClosedSaveKeepsTheFileToDownloadAgain() = withLocale("ko") {
        val rig = Rig(signedIn = true)
        rig.rights.saveAnswer = false
        app(rig, Navigator.start().apply { push(Route.Data) }) {
            tap("JSON으로 내보내기")
            click("이 계정으로 확인")
            assertTrue(has("저장하지 않았어요 · 링크가 유효한 동안 다시 받을 수 있어요"))
            assertFalse(has("실패 · 연결을 확인하고 다시 시도해 주세요"))
            rig.rights.saveAnswer = true
            tap("다시 받기")
            assertEquals(2, rig.rights.exports, "the same file, no new re-auth")
            assertTrue(has("완료 · 파일을 받았어요(링크 15분 유효)"))
        }
    }

    @Test fun deletingTheAccountNamesEachSuccessorAndShowsItsSteps() = withLocale("ko") {
        val rig = Rig(signedIn = true)
        val minjun = "00000000-0000-4000-8000-0000000000b1"
        val seoyeon = "00000000-0000-4000-8000-0000000000b2"
        rig.groups = PreviewGroups(listOf(GroupView(GroupSummary(familyId, "우리 가족", 1, GroupRole.OWNER, 3), listOf(
            GroupMember(me, "지윤", GroupRole.OWNER, now, me = true), GroupMember(minjun, "민준", GroupRole.ADMIN, now), GroupMember(seoyeon, "서연", GroupRole.MEMBER, now)))), me = me)
        rig.rights.reauthed = false
        val nav = Navigator.start().apply { push(Route.Settings); push(Route.Data); push(Route.DeleteAccount) }
        app(rig, nav) {
            assertTrue(has("소유권이 민준님에게 넘어가요. 다른 사람을 고를까요?"), "the automatic successor, named")
            onNodeWithContentDescription("우리 가족 새 소유자 고르기").performScrollTo().performClick()
            waitForIdle()
            option("서연")
            click("확인")
            assertTrue(has("소유권이 서연님에게 넘어가요 (내가 고름)"))
            tap("Google로 다시 확인하고 삭제")
            click("이 계정으로 확인")
            assertEquals(listOf(mapOf(familyId to seoyeon)), rig.rights.deletions.toList(), "each successor shown is sent")
            assertTrue(has("계정 삭제 진행 상태") && has("삭제 요청 접수") && has("꺼져 있던 기기의 예약 정리"))
            assertTrue(has("진행 상태는 이 화면에서만 볼 수 있어요.", substring = true), "del.webToo as it is: no sign-in while deleting")
            tap("확인")
            assertEquals(listOf(Route.Today), nav.backStack.map { it.route })
            assertTrue(has("계정 삭제를 시작했어요 · 이 기기는 로그인 전 상태예요"))
        }
    }
}
