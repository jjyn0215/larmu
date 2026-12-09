package app.larmu.ui.settings

import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.clickable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import app.larmu.shared.protocol.PairingLink
import app.larmu.ui.ProvideResumedLifecycle
import app.larmu.ui.TestPretendard
import app.larmu.ui.app.LarmuApp
import app.larmu.ui.nav.Navigator
import app.larmu.ui.nav.PairingTokens
import app.larmu.ui.nav.Route
import app.larmu.ui.platform.AccountPort
import app.larmu.ui.platform.AccountSummary
import app.larmu.ui.platform.DeviceKind
import app.larmu.ui.platform.DeviceOverview
import app.larmu.ui.platform.DeviceRow
import app.larmu.ui.platform.PairingPort
import app.larmu.ui.platform.PcApproval
import app.larmu.ui.platform.PcLookup
import app.larmu.ui.platform.PcRequest
import app.larmu.ui.platform.PlatformPorts
import app.larmu.ui.platform.PreviewDevices
import app.larmu.ui.platform.PreviewEngine
import app.larmu.ui.platform.PreviewPorts
import app.larmu.ui.platform.QrScanPort
import app.larmu.ui.theme.ThemeMode
import app.larmu.ui.withLocale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * M10 Q2 웹이나 PC에서 로그인 (docs/m10-linux-plan.md 5.1, U12/U13): from 기기, the camera reads the PC's QR, the approval shows
 * who asks and warns of another network, approving needs the PC's number (one of three), the plan's limit offers signing in
 * without alarms, and a wrong number, an unknown QR, a refused camera and a signed-out phone each say what to do. A web
 * browser's request (web-qr) is a browser's: its title and name, no alarm switch, approved without alarms.
 */
@OptIn(ExperimentalTestApi::class)
class PcSignInUiTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    @BeforeTest fun main() = Dispatchers.setMain(Dispatchers.Unconfined)
    @AfterTest fun noMain() { Dispatchers.resetMain(); PairingTokens.clear() }

    private val now = Instant.parse("2026-12-01T13:40:00Z")
    private val clock = object : Clock { override fun now() = now }
    private val token = "AbCd_-0123456789abcdefghijklmnopqrstuvwxyzA"

    private class FakePairing(var lookup: PcLookup, val answers: MutableList<PcApproval>) : PairingPort {
        val approvals = mutableListOf<Triple<String, String, Boolean>>()
        val declined = mutableListOf<String>()
        override suspend fun preview(qrToken: String) = lookup
        override suspend fun approve(qrToken: String, code: String, alarms: Boolean): PcApproval {
            approvals += Triple(qrToken, code, alarms)
            return answers.removeAt(0)
        }
        override fun decline(pairingId: String) { declined += pairingId }
    }

    /** A camera that "reads" [text] when its button is tapped, or refuses like a denied permission. */
    private class FakeCamera(val text: String, val granted: Boolean = true) : QrScanPort {
        override val available = true
        /** The last scanner's callback, kept past the scanner as a late camera frame would be. */
        var last: ((String) -> Unit)? = null
        @Composable
        override fun Scanner(modifier: Modifier, onText: (String) -> Unit, denied: @Composable () -> Unit) {
            last = onText
            if (granted) BasicText("fake-scan", Modifier.clickable { onText(text) }) else denied()
        }
    }

    private fun request(otherNetwork: Boolean = true) =
        PcRequest("p-1", "jiyun-desktop", "Ubuntu 24.04 LTS", now - 20.seconds, now + 100.seconds, otherNetwork, listOf("41", "07", "93"))

    private fun app(pairing: PairingPort, camera: QrScanPort, nav: Navigator, signedIn: Boolean = true, block: SkikoComposeUiTest.() -> Unit) =
        runSkikoComposeUiTest(size = Size(720f, 3200f), density = Density(2f)) {
            setContent {
                val ports = remember {
                    val base = PreviewPorts(
                        engine = PreviewEngine.withIssues(emptySet(), clock),
                        devices = PreviewDevices(DeviceOverview(signedIn, listOf(DeviceRow("this", "Pixel 8", DeviceKind.PHONE, "Android 15", current = true, receiving = true),
                            DeviceRow("pc", "office-pc", DeviceKind.DESKTOP, "Ubuntu 24.04 LTS", receiving = true)), 2, 3)),
                        account = object : AccountPort { override val account = MutableStateFlow(if (signedIn) AccountSummary("acct-1", "지윤") else null) },
                    )
                    object : PlatformPorts by base {
                        override val pairing = pairing
                        override val qrScan = camera
                    }
                }
                ProvideResumedLifecycle {
                    LarmuApp(ports, ThemeMode.FOLLOW_SKY, reduceMotion = true, navigator = nav, clock = clock, zone = { TimeZone.of("Asia/Seoul") }, fontFamily = TestPretendard)
                }
            }
            waitForIdle()
            block()
        }

    private fun SkikoComposeUiTest.has(text: String, substring: Boolean = false) =
        onAllNodes(hasText(text, substring = substring), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun SkikoComposeUiTest.tap(text: String) { onNodeWithText(text).performScrollTo().performClick(); waitForIdle() }
    private fun SkikoComposeUiTest.code(n: String) {
        onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton) and hasText(n)).performScrollTo().performClick()
        waitForIdle()
    }
    private fun SkikoComposeUiTest.picked(n: String) = onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton) and hasText(n))
        .fetchSemanticsNodes().any { it.config.getOrNull(SemanticsProperties.Selected) == true }
    private fun devices() = Navigator.start().apply { push(Route.Settings); push(Route.Devices) }

    @Test fun fromDevicesTheCameraReadsThePcAndThePickedNumberApproves() = withLocale("ko") {
        val pairing = FakePairing(PcLookup.Found(request()), mutableListOf(PcApproval.Done))
        val nav = devices()
        app(pairing, FakeCamera(PairingLink.url(token)), nav) {
            assertTrue(has("office-pc"), "a PC in the device list")
            tap("웹이나 PC에서 로그인")
            assertTrue(has("화면의 QR을 비춰 주세요"))
            tap("fake-scan")
            val top = nav.backStack.last().route
            assertTrue(top is Route.PcSignIn && top.ref != null && PairingTokens.token(top.ref!!) == token && token !in top.key, "$top")
            assertEquals(4, nav.backStack.size, "the camera gave way to the approval: back goes to 기기")
            assertTrue(has("이 PC에 로그인할까요?") && has("jiyun-desktop") && has("Ubuntu 24.04 LTS"))
            assertTrue(has("10:39에 요청", substring = true) || has("22:39에 요청"), "when it asked, in this phone's zone")
            assertTrue(has("다른 네트워크에서 요청했어요"))
            assertTrue(has("41") && has("07") && has("93"))
            onNodeWithText("로그인 허용").assertIsNotEnabled()
            code("07")
            assertTrue(picked("07") && !picked("41"))
            onNodeWithText("로그인 허용").assertIsEnabled()
            tap("로그인 허용")
            assertEquals(listOf(Triple(token, "07", true)), pairing.approvals, "alarms on by default")
            assertEquals(listOf(Route.Settings, Route.Devices), nav.backStack.map { it.route }.drop(1))
            assertTrue(has("PC에 로그인했어요"))
            assertNull(PairingTokens.token((top as Route.PcSignIn).ref!!), "the token is let go")
        }
    }

    @Test fun aBrowserAsksAsABrowserAndNeverReceives() = withLocale("ko") {
        val browser = PcRequest("p-2", "Chrome (Windows)", null, now - 5.seconds, now + 100.seconds, otherNetwork = false, listOf("12", "34", "56"), browser = true)
        val pairing = FakePairing(PcLookup.Found(browser), mutableListOf(PcApproval.Done))
        app(pairing, FakeCamera(""), devices().apply { push(Route.PcSignIn(PairingTokens.hold(token))) }) {
            assertTrue(has("이 브라우저에 로그인할까요?") && has("Chrome (Windows)"))
            assertFalse(has("이 PC에 로그인할까요?"))
            assertFalse(has("이 PC에서도 알람 받기"), "a browser never receives: no switch")
            code("34")
            tap("로그인 허용")
            assertEquals(listOf(Triple(token, "34", false)), pairing.approvals)
            assertTrue(has("브라우저에 로그인했어요"))
        }
        val unnamed = FakePairing(PcLookup.Found(browser.copy(name = null)), mutableListOf())
        app(unnamed, FakeCamera(""), devices().apply { push(Route.PcSignIn(PairingTokens.hold(token))) }) {
            assertTrue(has("이름 없는 브라우저"))
        }
    }

    @Test fun atTheLimitItSignsInWithoutAlarms() = withLocale("ko") {
        val pairing = FakePairing(PcLookup.Found(request(otherNetwork = false)), mutableListOf(PcApproval.LimitReached, PcApproval.Done))
        val nav = devices().apply { push(Route.PcSignIn(PairingTokens.hold(token))) }
        app(pairing, FakeCamera(""), nav) {
            assertFalse(has("다른 네트워크에서 요청했어요"), "same network: no warning")
            code("93")
            tap("로그인 허용")
            assertTrue(has("알람 받을 기기는 3대까지예요") && has("이 PC는 알람 없이 로그인할 수 있어요."))
            tap("알람 받지 않고 로그인")
            assertEquals(listOf(true, false), pairing.approvals.map { it.third })
            assertTrue(has("PC에 로그인했어요"))
        }
    }

    @Test fun aWrongNumberEndsItAndScanningAgainOpensTheCamera() = withLocale("ko") {
        val pairing = FakePairing(PcLookup.Found(request()), mutableListOf(PcApproval.CodeMismatch))
        val nav = devices().apply { push(Route.PcSignIn(PairingTokens.hold(token))) }
        app(pairing, FakeCamera("https://example.com/hello"), nav) {
            code("41"); tap("로그인 허용")
            assertTrue(has("숫자가 달라요. 새 QR로 다시 해 주세요."))
            tap("다시 스캔")
            assertEquals(Route.PcSignIn(), nav.backStack.last().route)
            tap("fake-scan")
            assertTrue(has("Larmu 로그인 QR이 아니에요."), "another QR: said so, the camera stays")
            assertEquals(Route.PcSignIn(), nav.backStack.last().route)
        }
    }

    @Test fun declinedExpiredInUseDeniedAndSignedOut() = withLocale("ko") {
        val pairing = FakePairing(PcLookup.Found(request()), mutableListOf())
        app(pairing, FakeCamera(""), devices().apply { push(Route.PcSignIn(PairingTokens.hold(token))) }) {
            tap("거절")
            assertEquals(listOf("p-1"), pairing.declined)
            assertTrue(has("로그인을 거절했어요"))
        }
        app(FakePairing(PcLookup.InUse, mutableListOf()), FakeCamera(""), devices().apply { push(Route.PcSignIn(PairingTokens.hold(token))) }) {
            assertTrue(has("다른 계정에서 이미 스캔한 QR이에요."))
        }
        // A reference restored after the process ended: the QR is gone with it.
        app(FakePairing(PcLookup.Expired, mutableListOf()), FakeCamera(""), devices().apply { push(Route.PcSignIn("p0-1")) }) {
            assertTrue(has("시간이 지났어요. 새 QR로 다시 해 주세요."))
        }
        app(FakePairing(PcLookup.Failed, mutableListOf()), FakeCamera("", granted = false), devices().apply { push(Route.PcSignIn()) }) {
            assertTrue(has("시스템 카메라로 찍어도 돼요"))
        }
        app(FakePairing(PcLookup.Failed, mutableListOf()), FakeCamera(""), devices().apply { push(Route.PcSignIn()) }, signedIn = false) {
            assertTrue(has("먼저 이 휴대폰에서 로그인하세요.") && has("로그인"))
            assertFalse(has("fake-scan"), "no camera before signing in")
        }
    }

    /** Q2 review 1: a frame read as the camera leaves replaces nothing (not the screen below, not a lone root) and holds no token. */
    @Test fun aLateScanAfterLeavingTheCameraChangesNothing() = withLocale("ko") {
        val camera = FakeCamera(PairingLink.url(token))
        val nav = devices()
        app(FakePairing(PcLookup.Found(request()), mutableListOf()), camera, nav) {
            tap("웹이나 PC에서 로그인")
            assertEquals(Route.PcSignIn(), nav.backStack.last().route)
            nav.back()
            waitForIdle()
            val before = nav.backStack.map { it.route }
            runOnIdle { camera.last!!.invoke(PairingLink.url(token)) }
            waitForIdle()
            assertEquals(before, nav.backStack.map { it.route }, "기기 stays")
            assertEquals(0, PairingTokens.count, "nothing held")
        }
    }

    /** Q2 review 4: at the request's end its offer (sign in without alarms) closes with it. */
    @Test fun theLimitOfferClosesWhenTheRequestRunsOut() = withLocale("ko") {
        val pairing = FakePairing(PcLookup.Found(request().copy(expiresAt = now + 2.seconds)), mutableListOf(PcApproval.LimitReached))
        app(pairing, FakeCamera(""), devices().apply { push(Route.PcSignIn(PairingTokens.hold(token))) }) {
            code("07"); tap("로그인 허용")
            assertTrue(has("이 PC는 알람 없이 로그인할 수 있어요."))
            mainClock.autoAdvance = false
            mainClock.advanceTimeBy(3_000) // a short request: each virtual frame is drawn, a minute of them outlasts the timeout
            mainClock.autoAdvance = true
            waitForIdle()
            assertFalse(has("이 PC는 알람 없이 로그인할 수 있어요."), "the offer is gone")
            assertTrue(has("시간이 지났어요. 새 QR로 다시 해 주세요."))
        }
    }

    @Test fun theRequestRunsOutOnScreen() = withLocale("en") {
        val pairing = FakePairing(PcLookup.Found(request().copy(expiresAt = now + 2.seconds)), mutableListOf())
        app(pairing, FakeCamera(""), devices().apply { push(Route.PcSignIn(PairingTokens.hold(token))) }) {
            assertTrue(has("Sign in on this PC?") && has("Pick the number shown on the screen"))
            mainClock.autoAdvance = false
            mainClock.advanceTimeBy(3_000) // a short request: each virtual frame is drawn, a minute of them outlasts the timeout
            mainClock.autoAdvance = true
            waitForIdle()
            assertTrue(has("This QR has expired. Start again with a new one."), "past its two minutes")
        }
    }
}
