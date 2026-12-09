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
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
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
import app.larmu.ui.platform.CheckedLink
import app.larmu.ui.platform.ConnectivityPort
import app.larmu.ui.platform.DesktopLinkPort
import app.larmu.ui.platform.DeviceKind
import app.larmu.ui.platform.DeviceOverview
import app.larmu.ui.platform.DeviceRow
import app.larmu.ui.platform.GroupMember
import app.larmu.ui.platform.GroupSummary
import app.larmu.ui.platform.GroupView
import app.larmu.ui.platform.LarmuLinks
import app.larmu.ui.platform.LinkPort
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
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

    private inner class Rig(signedIn: Boolean, desktop: app.larmu.ui.platform.DesktopSettings? = null) {
        val settings = PreviewSettings(desktop = desktop)
        val account = MutableStateFlow(if (signedIn) AccountSummary("acct-1", "지윤") else null)
        var signOuts = 0
        val online = MutableStateFlow(true)
        var pending = PreviewPending()
        var devices = PreviewDevices()
        var rights = PreviewRights(signedIn = signedIn, clock = clock)
        var groups = PreviewGroups(signedIn = signedIn)
        var alarms = PreviewAlarms(emptyList())
        /** What the screens asked the port to open, whatever its answer. */
        val asked = mutableListOf<String>()
        var linksOpen = true
        /** Set, the port answers only when the test completes it (the desktop's answer comes after `xdg-open` and AWT). */
        var linksAnswer: CompletableDeferred<Boolean>? = null
        /** Set, this port instead (the desktop's with its steps faked). */
        var linkPort: LinkPort? = null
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
                        links = rig.linkPort ?: object : LinkPort {
                            override fun open(link: CheckedLink): Deferred<Boolean> {
                                rig.asked += link.url
                                return rig.linksAnswer ?: CompletableDeferred(rig.linksOpen)
                            }
                        },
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

    /** M10 review 2-8/2-9: the desktop shows no volume-key choice (a phone's) and says when the sign-in is kept in a file. */
    private fun desk(file: Boolean = false, version: String? = null) = object : app.larmu.ui.platform.DesktopSettings {
        override val keepRunning = MutableStateFlow(true)
        override fun setKeepRunning(on: Boolean) = Unit
        override val autostart = MutableStateFlow(true)
        override val autostartAvailable = true
        override fun setAutostart(on: Boolean) = true
        override fun quit() = Unit
        override val secretsInFile = file
        override val newVersion = MutableStateFlow(version)
    }

    @Test fun theDesktopsSettings() = withLocale("ko") {
        app(Rig(signedIn = false, desktop = desk(file = true)), settings()) {
            assertFalse(has("울릴 때 볼륨 키"), "a PC has no volume keys on the ring")
            assertTrue(has("키링 없음, 파일에 저장"))
            assertTrue(has("Larmu 종료"))
            assertFalse(has("새 버전이 있어요"), "no newer version, no row")
        }
        app(Rig(signedIn = false, desktop = desk(file = false)), settings()) { assertFalse(has("키링 없음, 파일에 저장")) }
        app(Rig(signedIn = false), settings()) { assertTrue(has("울릴 때 볼륨 키"), "a phone keeps it") }
    }

    /** M10 plan §6.1: a newer version in the Linux repository — one line on 오늘 that opens settings, which says how. */
    @Test fun aNewerDesktopVersionIsSaidOnTodayAndInSettings() = withLocale("ko") {
        val desktop = desk(version = "0.1.1")
        app(Rig(signedIn = false, desktop = desktop), Navigator.start()) {
            assertTrue(has("새 버전이 있어요"))
            assertFalse(has("0.1.1", substring = true), "no version number on 오늘")
            assertFalse(has("시스템 업데이트로 설치하세요"), "how is settings'")
            tap("새 버전이 있어요")
            assertTrue(has("새 버전이 있어요"))
            assertTrue(has("시스템 업데이트로 설치하세요"))
            desktop.newVersion.value = null // updated: the row goes
            waitForIdle()
            assertFalse(has("새 버전이 있어요"))
        }
        app(Rig(signedIn = false, desktop = desk()), Navigator.start()) { assertFalse(has("새 버전이 있어요")) }
        app(Rig(signedIn = false), Navigator.start()) { assertFalse(has("새 버전이 있어요"), "never on a phone") }
    }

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

    /** Legal review L6 (2026-12-03): the support rows open the terms, the privacy policy (Korean pages for ko) and a mail. */
    @Test fun theSupportRowsOpenThePoliciesAndAMail() = withLocale("ko") {
        val rig = Rig(signedIn = true)
        app(rig, settings()) {
            assertTrue(has(LarmuLinks.CONTACT_EMAIL), "the address shows, for when no mail app opens")
            tap("이용약관")
            tap("개인정보 처리방침")
            tap("문의 이메일")
            assertEquals(listOf("https://larmu.app/terms/", "https://larmu.app/privacy/", "mailto:${LarmuLinks.CONTACT_EMAIL}"), rig.asked)
            assertFalse(has("링크를 열 수 없어요."))
            rig.linksOpen = false
            tap("이용약관")
            assertTrue(has("링크를 열 수 없어요."))
        }
    }

    /** Review (legal-followup): a failure known only later (xdg-open, then AWT, both failing) still says so. */
    @Test fun aLateFailureStillSaysTheLinkDidNotOpen() = withLocale("ko") {
        val rig = Rig(signedIn = true)
        val answer = CompletableDeferred<Boolean>()
        rig.linksAnswer = answer
        app(rig, settings()) {
            tap("개인정보 처리방침")
            assertFalse(has("링크를 열 수 없어요."), "not before the answer")
            answer.complete(false)
            waitForIdle()
            assertTrue(has("링크를 열 수 없어요."))
            assertEquals(listOf("https://larmu.app/privacy/"), rig.asked)
        }
    }

    /** The desktop's port with both its steps failing: xdg-open, then AWT, were asked, and 설정 says the link did not open. */
    @Test fun whenXdgOpenAndAwtBothFailTheScreenSaysSo() = withLocale("ko") {
        val rig = Rig(signedIn = true)
        val steps = mutableListOf<String>()
        // Unconfined: the steps run on the tap, so the answer is there for the next frame (DesktopLinkPortTest runs them on IO).
        rig.linkPort = DesktopLinkPort(xdgOpen = { steps += "xdg-open $it"; false }, awt = { steps += "awt ${it.url}"; false },
            scope = CoroutineScope(Dispatchers.Unconfined))
        app(rig, settings()) {
            tap("문의 이메일")
            assertEquals(listOf("xdg-open ${LarmuLinks.CONTACT}", "awt ${LarmuLinks.CONTACT}"), steps)
            assertTrue(has("링크를 열 수 없어요."))
        }
    }

    /**
     * Review (legal-followup) M, decided: the opening is the port's from the tap on, the answer the screen's. 설정 left before a
     * late "nothing opened" shows no snackbar over the screen that came after (the port goes on: DesktopLinkPortTest).
     */
    @Test fun aScreenLeftBeforeTheAnswerShowsNothing() = withLocale("ko") {
        val rig = Rig(signedIn = true)
        val answer = CompletableDeferred<Boolean>()
        rig.linksAnswer = answer
        val nav = settings()
        app(rig, nav) {
            tap("개인정보 처리방침")
            assertEquals(listOf("https://larmu.app/privacy/"), rig.asked, "asked on the tap")
            nav.back()
            waitForIdle()
            assertFalse(has("개인정보 처리방침"), "설정 is gone")
            answer.complete(false)
            waitForIdle()
            assertFalse(has("링크를 열 수 없어요."))
        }
    }

    /**
     * Review (legal-followup) M1: back is decided at once, but 설정 is still drawn while it slides out. A failure known in that
     * moment is not 설정's to say any more: no snackbar over 오늘 coming in, nor after (the screen navigated to decides).
     */
    @Test fun aFailureWhileTheScreenSlidesOutShowsNothing() = withLocale("ko") {
        val rig = Rig(signedIn = true)
        val answer = CompletableDeferred<Boolean>()
        rig.linksAnswer = answer
        val nav = settings()
        app(rig, nav) {
            tap("개인정보 처리방침")
            mainClock.autoAdvance = false
            nav.back()
            repeat(3) { mainClock.advanceTimeByFrame() }
            assertTrue(has("개인정보 처리방침"), "설정 is still drawn, on its way out")
            answer.complete(false)
            repeat(3) { mainClock.advanceTimeByFrame() }
            assertTrue(has("개인정보 처리방침"), "still in the transition")
            assertFalse(has("링크를 열 수 없어요."), "not over the screen coming in")
            mainClock.autoAdvance = true
            waitForIdle()
            assertFalse(has("개인정보 처리방침"))
            assertFalse(has("링크를 열 수 없어요."))
        }
    }

    /** Terms art. 3(1): under 계정으로 시작, what starting agrees to and both documents, in English for every language but ko. */
    @Test fun signedOutTheStartSaysWhatItAgreesTo() = withLocale("en") {
        val rig = Rig(signedIn = false)
        app(rig, settings()) {
            assertTrue(has("Starting with an account means you agree to these."))
            onAllNodesWithText("Terms of Service")[0].performScrollTo().performClick(); waitForIdle()
            onAllNodesWithText("Privacy policy")[0].performScrollTo().performClick(); waitForIdle()
            assertEquals(listOf("https://larmu.app/en/terms/", "https://larmu.app/en/privacy/"), rig.asked)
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
            assertTrue(has("계정으로 시작") && !has("로그인하지 않아도 이 기기의 알람은 그대로 울려요.", substring = true), "copy-diet: the action alone")
            assertTrue(selected("없음"), "the volume keys do nothing by default")
            assertFalse(has("주머니 속에서 눌려도", substring = true), "no volume-key note, not even in a help")
            option("스누즈")
            assertEquals(VolumeKeyAction.SNOOZE, rig.settings.prefs.value.volumeKeys)
            assertTrue(has("19:30"), "24-hour here by default, one example")
            option("12시간")
            assertEquals(false, rig.settings.prefs.value.h24)
            assertTrue(has("7:30", substring = true) && !has("19:30"), "applied app-wide at once (the ports carry it)")
            option("항상 어둡게")
            assertEquals(ThemeMode.ALWAYS_DARK, rig.settings.prefs.value.theme)
            assertFalse(has("아침에도 어두운 하늘"), "the segmented control says it")
            tap("주 시작 요일")
            option("월요일")
            assertEquals(DayOfWeek.MONDAY, rig.settings.prefs.value.weekStart)
            tap("언어")
            option("English (영어)")
            assertEquals("en", rig.settings.prefs.value.language)
            assertFalse(has("날짜 형식과 주 시작은 시스템 설정을 따라요.", substring = true), "in the help")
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
            assertTrue(has("철회 전송 대기"))
            assertTrue(has("스터디\n연결되면 보내요"), "no answer is not an error")
            assertTrue(has("우리 가족\n전송 실패. 앱을 업데이트하거나 문의하세요."), "the HTTP code stays out of the user's words")
            assertTrue(has("이 기기\n전송 재시도 3회"))
            assertTrue(has("이 기기는 꺼졌어요.", substring = true))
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
            assertTrue(has("스누즈"), "what others may do to mine")
            onNodeWithContentDescription("우리 가족에 내 응답 공개").performScrollTo().performClick()
            waitForIdle()
            click("공개하기")
            assertTrue(rig.groups.groups.value!!.single().shareResponse)
            tap("로그아웃")
            assertTrue(has("아직 보내지 못한 변경이 있어요") && has("미전송 초안 1개는 삭제돼요. 철회 2개는 같은 계정으로 다시 로그인하면 전송돼요."))
            click("초안 버리고 로그아웃")
            assertEquals(1, rig.signOuts)
            assertEquals(listOf(Route.Today), nav.backStack.map { it.route })
            assertTrue(has("로그아웃했어요. 이 기기의 계정 예약을 취소했어요."))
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
            assertTrue(has("4") && has("/ 3"))
            assertFalse(has("무료 플랜", substring = true), "the count says the limit; no plan line (2026-12-02)")
            assertTrue(has("알람 받을 기기는 3대까지예요") && has("현재 4대예요. 추가하려면 3대보다 적게 줄이세요."), "already over the limit: kept, told")
            assertTrue(has("알람 1개를 예약하지 못했어요"), "a problem: the icon and its cause, once")
            assertFalse(has("실패", substring = true) || has("적용됨", substring = true), "no state words beside it, nothing for a device that is fine")
            onNodeWithContentDescription("Galaxy A40 알람 받기").performScrollTo().performClick()
            waitForIdle()
            assertTrue(has("안 쓰는 기기를 지우거나 다른 기기의 알람 받기를 꺼 주세요."), "422: remove one or turn one off first")
            click("확인")
            onNodeWithContentDescription("Chrome · Windows에서 보조 울림 끄기").performScrollTo().performClick()
            waitForIdle()
            assertEquals(listOf("web"), rig.devices.ringersOff)
            mainClock.advanceTimeBy(6_000) // the snackbar before goes first
            rig.devices.online = false
            rig.online.value = false
            onNodeWithContentDescription("Pixel 8 알람 받기").performScrollTo().performClick()
            waitForIdle()
            assertTrue(has("Pixel 8은 연결될 때까지 울릴 수 있어요."), "off offline: queued, said")
            assertTrue(has("연결되면 서버에 알려요"), "its line: the server told when connected")
        }
        app(Rig(signedIn = false), Navigator.start().apply { push(Route.Devices) }) {
            assertTrue(has("Pixel 8 (이 기기)") && has("다른 기기를 보려면 로그인하세요."))
        }
    }

    /**
     * 2026-12-02 devices cleanup (one phone with a debug and a release app and an earlier installation filled the free 3): rows
     * say when another device was last seen and, for a name on the list more than once, since when; another device is removed
     * after a confirmation (online), this one never; at the limit the card says to remove one, and once one is gone this device
     * can receive.
     */
    @Test fun samePhoneTwiceIsToldApartAndAnotherDeviceIsRemoved() = withLocale("ko") {
        val rig = Rig(signedIn = true)
        rig.devices = PreviewDevices(DeviceOverview(true, listOf(
            DeviceRow("this", "Galaxy S24+", DeviceKind.PHONE, "Android 17", lastSeen = now, current = true, receiving = false, addedAt = Instant.parse("2026-10-23T10:00:00Z")),
            DeviceRow("dbg", "Galaxy S24+", DeviceKind.PHONE, "Android 17", lastSeen = Instant.parse("2026-10-23T21:58:00Z"), receiving = true, addedAt = Instant.parse("2026-10-20T08:00:00Z")),
            DeviceRow("old", "Galaxy S24+", DeviceKind.PHONE, "Android 17", lastSeen = Instant.parse("2026-10-22T20:00:00Z"), receiving = true, failedAlarms = 1, addedAt = Instant.parse("2026-10-01T08:00:00Z")),
            DeviceRow("p8", "Pixel 8", DeviceKind.PHONE, "Android 15", lastSeen = Instant.parse("2026-10-23T21:00:00Z"), receiving = true, addedAt = Instant.parse("2026-09-01T08:00:00Z"), tag = "debug"),
        ), active = 3, limit = 3))
        app(rig, Navigator.start().apply { push(Route.Settings); push(Route.Devices) }) {
            assertTrue(has("Galaxy S24+ (이 기기)"))
            assertTrue(has("Android 17\n오늘 등록"), "this one: since when, not when it was last seen")
            assertTrue(has("2분 전 접속", substring = true) && has("어제 접속", substring = true), "another device: last seen, said so")
            assertEquals(3, onAllNodes(hasText("등록", substring = true), useUnmergedTree = true).fetchSemanticsNodes().size, "only the shared name says since when")
            assertTrue(has("Android 15 (debug)\n1시간 전 접속"), "a platform tag after the system; a name of its own: no date")
            assertTrue(has("알람 받을 기기는 3대까지예요") && has("안 쓰는 기기를 지우거나 다른 기기의 알람 받기를 꺼 주세요."), "full: remove one or turn one off")
            assertTrue(onAllNodesWithContentDescription("Galaxy S24+ 지우기").fetchSemanticsNodes().size == 2, "never this device")
            onAllNodesWithContentDescription("Galaxy S24+ 지우기")[1].performScrollTo().performClick()
            waitForIdle()
            assertTrue(has("기기를 지울까요?") && has("Galaxy S24+에서 로그아웃돼요. 다시 쓰려면 그 기기에서 로그인하세요."))
            click("취소")
            assertEquals(emptyList(), rig.devices.removed)
            rig.devices.online = false
            rig.online.value = false
            onAllNodesWithContentDescription("Galaxy S24+ 지우기")[1].performScrollTo().performClick()
            waitForIdle()
            click("지우기")
            assertEquals(emptyList(), rig.devices.removed, "offline: nothing sent")
            mainClock.advanceTimeBy(6_000)
            rig.devices.online = true
            rig.online.value = true
            onAllNodesWithContentDescription("Galaxy S24+ 지우기")[1].performScrollTo().performClick()
            waitForIdle()
            click("지우기")
            assertEquals(listOf("old"), rig.devices.removed)
            assertTrue(has("Galaxy S24+에서 로그아웃했어요"))
            assertFalse(has("알람 1개를 예약하지 못했어요"))
            onNodeWithText("이 기기에서 알람 받기").performScrollTo().performClick()
            waitForIdle()
            assertTrue(rig.devices.state.value!!.devices.first { it.current }.receiving, "a place free: this device receives")
        }
    }

    @Test fun signedOutTheExportIsThisDevicesFileAndItsDataCanBeDeleted() = withLocale("ko") {
        val rig = Rig(signedIn = false)
        rig.rights.local = LocalSummary(alarms = 2, history = 5)
        app(rig, Navigator.start().apply { push(Route.Data) }) {
            assertTrue(has("알람 2개, 기록 5건"))
            tap("로컬 JSON 내보내기")
            assertEquals(1, rig.rights.exportsLocal)
            assertTrue(has("로컬 파일을 받았어요."))
            mainClock.advanceTimeBy(6_000) // the snackbar before goes first
            tap("이 기기 데이터 삭제")
            click("지우기")
            assertEquals(1, rig.rights.deletedLocal)
            assertTrue(has("알람 0개, 기록 0건"), "read again")
            assertTrue(has("이 기기 데이터를 지웠어요"), "said")
            assertFalse(has("계정 삭제"), "no account to delete")
        }
    }

    @Test fun signedInTheExportNeedsARecentSignInAndItsLinkLasts15Minutes() = withLocale("ko") {
        val rig = Rig(signedIn = true)
        rig.rights.account = AccountDataSummary(alarms = 3, groups = 1, devices = 2, history = 7)
        app(rig, Navigator.start().apply { push(Route.Data) }) {
            assertTrue(has("알람 3개, 그룹 1개, 기기 2대", substring = true))
            tap("JSON으로 내보내기")
            assertTrue(has("본인 확인") && has("Google로 본인 확인 후 받으세요. 링크는 15분간 유효해요."))
            assertFalse(has("(시연)", substring = true), "the design's demo note is gone")
            click("이 계정으로 확인")
            assertEquals(1, rig.rights.exports)
            assertTrue(has("파일을 받았어요. 링크는 15분간 유효해요."))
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
            assertFalse(has("알람 3개, 그룹 1개, 기기 2대", substring = true), "not before the re-auth")
            tap("JSON으로 내보내기")
            click("이 계정으로 확인")
            assertTrue(has("알람 3개, 그룹 1개, 기기 2대", substring = true), "read again after it")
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
            assertTrue(has("본인 확인 후 볼 수 있어요."))
            tap("본인 확인")
            assertTrue(has("서버 데이터를 보려면 Google로 다시 확인하세요."))
            click("이 계정으로 확인")
            assertTrue(has("알람 3개, 그룹 1개, 기기 2대", substring = true))
            assertFalse(has("본인 확인 후 볼 수 있어요."))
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
            assertTrue(has("파일을 저장하지 않았어요. 다시 받을 수 있어요."))
            assertFalse(has("내보내기 실패. 다시 시도하세요."))
            rig.rights.saveAnswer = true
            tap("다시 받기")
            assertEquals(2, rig.rights.exports, "the same file, no new re-auth")
            assertTrue(has("파일을 받았어요. 링크는 15분간 유효해요."))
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
            assertTrue(has("새 소유자: 민준"), "the automatic successor, named")
            onNodeWithContentDescription("우리 가족 새 소유자 고르기").performScrollTo().performClick()
            waitForIdle()
            option("서연")
            click("확인")
            assertTrue(has("소유권이 서연님에게 넘어가요 (내가 고름)"))
            tap("Google로 다시 확인하고 삭제")
            click("이 계정으로 확인")
            assertEquals(listOf(mapOf(familyId to seoyeon)), rig.rights.deletions.toList(), "each successor shown is sent")
            assertTrue(has("계정 삭제 진행 상태") && has("삭제 요청 접수") && has("꺼져 있던 기기의 예약 정리"))
            assertTrue(has("삭제를 시작하면 로그인할 수 없어요.", substring = true), "no sign-in while deleting")
            tap("확인")
            assertEquals(listOf(Route.Today), nav.backStack.map { it.route })
            assertTrue(has("계정 삭제를 시작했어요."))
        }
    }
}
