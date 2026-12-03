package app.larmu.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.AccessibilityManager
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.larmu.ui.TestScreen
import app.larmu.ui.accessibleName
import app.larmu.ui.platform.BackPort
import app.larmu.ui.platform.BackProgress
import app.larmu.ui.platform.PreviewPorts
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.a11y_closeSheet
import app.larmu.ui.resources.badge_off
import app.larmu.ui.resources.badge_remoteUnconfirmed
import app.larmu.ui.resources.badge_syncWait
import app.larmu.ui.resources.common_cancel
import app.larmu.ui.resources.common_ok
import app.larmu.ui.resources.common_save
import app.larmu.ui.resources.snack_undo
import app.larmu.ui.resources.st_d_unknown
import app.larmu.ui.textLayout
import app.larmu.ui.withLocale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * P5 shared components on the desktop JVM: accessible names and roles, 48dp targets, nothing cut at 200% font scale
 * (ko and en, a 360dp phone width), sheet/dialog/snackbar behaviour.
 */
@OptIn(ExperimentalTestApi::class)
class ComponentsUiTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    private fun phone(fontScale: Float, height: Float = 5200f, block: SkikoComposeUiTest.() -> Unit) =
        runSkikoComposeUiTest(size = Size(360f * 2f, height), density = Density(2f, fontScale), block = block)

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun Gallery() {
        var on by remember { mutableStateOf(true) }
        var seg by remember { mutableStateOf(0) }
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            LarmuButton(stringResource(Res.string.common_save), {})
            LarmuButton(stringResource(Res.string.common_cancel), {}, kind = ButtonKind.GLASS)
            LarmuButton(stringResource(Res.string.snack_undo), {}, kind = ButtonKind.TEXT)
            LarmuSwitch(on, { on = it }, contentDescription = "Switch")
            LarmuSegmented(listOf("24-hour", "12-hour (AM/PM)", "System default"), seg, { seg = it })
            // copy-diet 2: the quiet line and the exception states that replaced the badges.
            MetaRow {
                MetaText("Weekdays")
                MetaText("Morning run club", icon = app.larmu.ui.icons.LarmuIcons.users)
                MetaText(stringResource(Res.string.badge_off))
                StateText(stringResource(Res.string.badge_syncWait), ApplyStatus.QUEUED)
                StateText(stringResource(Res.string.badge_remoteUnconfirmed), ApplyStatus.UNKNOWN)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { ApplyStatus.entries.forEach { ApplyStatusIcon(it) } }
            ApplyStatus.entries.forEach { ApplyStatusLine(it, detail = if (it == ApplyStatus.UNKNOWN) stringResource(Res.string.st_d_unknown) else null) }
        }
    }

    private fun SkikoComposeUiTest.clickables(): List<SemanticsNode> = onAllNodes(hasClickAction()).fetchSemanticsNodes()

    private fun SkikoComposeUiTest.assertTargetsAndNames(expected: Int) {
        val min = with(density) { 48.dp.toPx() } - 0.5f
        val nodes = clickables()
        assertTrue(nodes.size >= expected, "clickables ${nodes.size} < $expected")
        for (n in nodes) {
            assertTrue(n.accessibleName.isNotBlank(), "control without an accessible name: ${n.config}")
            assertTrue(n.size.width >= min && n.size.height >= min, "${n.accessibleName}: ${n.size} < 48dp")
        }
    }

    /**
     * No text is cut: no height overflow, every line fits the node's width (TextLayoutResult.didOverflowWidth is not used:
     * for centred text the semantics layout reports the paragraph at the full constraint width), no ellipsis, and the
     * node is not clipped by an ancestor's bounds.
     */
    private fun SkikoComposeUiTest.assertNothingCut(minTexts: Int) {
        val texts = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes()
            .filter { it.config.contains(SemanticsActions.GetTextLayoutResult) }
        assertTrue(texts.size >= minTexts, "text nodes ${texts.size} < $minTexts")
        for (n in texts) {
            val layout = n.textLayout() ?: error("no layout for ${n.accessibleName}")
            val name = n.config[SemanticsProperties.Text].joinToString { it.text }
            assertTrue(!layout.didOverflowHeight, "height overflow: $name")
            for (i in 0 until layout.lineCount) {
                assertTrue(!layout.isLineEllipsized(i), "ellipsized: $name")
                val width = layout.getLineRight(i) - layout.getLineLeft(i)
                assertTrue(width <= n.size.width + 1f, "line $i wider than its node: $name $width > ${n.size.width}")
            }
            val clipped = n.boundsInRoot
            assertTrue(clipped.width >= n.size.width - 1f && clipped.height >= n.size.height - 1f, "clipped by a parent: $name ${n.size} → ${clipped.size}")
        }
    }

    @Test fun dawnBellKeepsItsHandsAndPeachSunAtWelcomeSize() = phone(fontScale = 1f, height = 120f) {
        setContent { LarmuLogo(28.dp, Modifier.testTag("brand")) }
        val node = onNodeWithTag("brand")
        val pixels = node.captureToImage().toPixelMap()
        assertEquals(56, pixels.width)
        assertEquals(56, pixels.height)
        assertEquals(Color(0xFFF6F4FF), pixels[28, 23])
        assertEquals(Color(0xFFFFD3B0), pixels[28, 38])
        assertTrue(node.fetchSemanticsNode().accessibleName.isEmpty())
    }

    @Test fun controlsAreNamedRoledAndAtLeast48dp() = withLocale("ko") {
        phone(fontScale = 1f) {
            setContent { TestScreen { Gallery() } }
            waitForIdle()
            assertTargetsAndNames(7)
            val switch = onNodeWithContentDescription("Switch").fetchSemanticsNode()
            assertEquals(Role.Switch, switch.config[SemanticsProperties.Role])
            assertEquals(ToggleableState.On, switch.config[SemanticsProperties.ToggleableState])
            val radios = onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)).fetchSemanticsNodes()
            assertEquals(3, radios.size)
            assertEquals(listOf(true, false, false), radios.map { it.config[SemanticsProperties.Selected] })
            onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup)).fetchSemanticsNodes().single()
            onNodeWithText("12-hour (AM/PM)").performClick()
            waitForIdle()
            assertEquals(listOf(false, true, false), onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)).fetchSemanticsNodes().map { it.config[SemanticsProperties.Selected] })
            // Apply status icons are images named by their state, the unconfirmed one included (design/final UNKNOWN rule).
            for (label in listOf("저장 대기", "서버 저장", "전달됨", "적용됨", "실패", "꺼짐", "확인 전")) {
                val icon = onNodeWithContentDescription(label).fetchSemanticsNode()
                assertEquals(Role.Image, icon.config[SemanticsProperties.Role])
            }
            onNodeWithText("확인 전").fetchSemanticsNode() // copy-diet 3 C: the state and its detail are two texts, no dot between them
            onNodeWithText("이 기기가 아직 적용 여부를 알려 주지 않았어요", substring = true).fetchSemanticsNode()
        }
    }

    @Test fun nothingIsCutAtFontScale2() {
        for (lang in listOf("en", "ko")) withLocale(lang) {
            phone(fontScale = 2f, height = 9000f) {
                setContent { TestScreen { Gallery() } }
                waitForIdle()
                assertNothingCut(minTexts = 17)
                assertTargetsAndNames(7)
            }
        }
    }

    /**
     * dial review 2026-12-02: at 200% the editor's English labels no longer fit their thirds and broke inside the word. A word
     * wider than its share stacks the options one per row (words whole); labels that fit stay side by side — Korean and the
     * shortened English ("Both", was "Sound+vibe", wider than a third of a 360dp phone already at 100%) at 100%. DI-08 (S24+): a
     * Korean word (어절) is one word too — "소리+진동" at 200% broke as "소리+진 / 동"; now the options stack, each on one line.
     */
    @Test fun segmentedStacksInsteadOfBreakingAWord() {
        val english = listOf("Both", "Sound", "Vibrate")
        val korean = listOf("소리+진동", "소리만", "진동만")
        val cases = listOf(Triple(listOf("소리+진동", "소리", "진동"), 1f, false), Triple(korean, 1f, false), Triple(english, 1f, false),
            Triple(english, 2f, true), Triple(korean, 2f, true))
        for ((labels, scale, stacked) in cases) phone(fontScale = scale, height = 1200f) {
            setContent { TestScreen { LarmuSegmented(labels, 0, {}, Modifier.fillMaxWidth().padding(horizontal = 20.dp)) } }
            waitForIdle()
            val bounds = labels.map { onNodeWithText(it).fetchSemanticsNode().boundsInRoot }
            labels.forEach { label ->
                val lines = onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode().textLayout()!!.lineCount
                assertEquals(1, lines, "“$label” on one line at $scale")
            }
            if (stacked) {
                assertTrue(bounds.zipWithNext().all { (a, b) -> b.top >= a.bottom && a.left == b.left }, "one per row at $scale: $bounds")
                labels.forEach { onNodeWithText(it).assertExists() }
                assertNothingCut(minTexts = 3)
            } else assertTrue(bounds.zipWithNext().all { (a, b) -> a.top == b.top && b.left > a.left }, "side by side at $scale: $bounds")
        }
    }

    /** DI-08: word joiners only inside words with Hangul, kana or CJK; Latin, spaces and a combining mark stay as written. */
    @Test fun keepWordsJoinsOnlyInsideAWordThatWouldBreakAnywhere() {
        val j = '\u2060'
        assertEquals("소${j}리${j}+${j}진${j}동", keepWords("소리+진동"))
        assertEquals("소${j}리 켜${j}기", keepWords("소리 켜기"))
        assertEquals("Sound and vibration", keepWords("Sound and vibration"))
        assertEquals("5${j}분", keepWords("5분"))
        assertEquals("音${j}と${j}振${j}動", keepWords("音と振動"), "a Japanese label is one word: stacked, never broken, when it does not fit")
        assertEquals("10${j}分", keepWords("10分"))
        assertEquals("か\u3099${j}な", keepWords("か\u3099な"), "a mark stays on its letter")
        assertEquals("\u1112\u1161\u11AB${j}글", keepWords("\u1112\u1161\u11AB글"), "conjoining jamo spell one syllable: nothing inside it")
        assertEquals("가\u11A8", keepWords("가\u11A8"), "nor between a syllable and the jamo that ends it")
    }

    @Test fun sheetHasANamedHandleAndMakesTheScreenInert() = withLocale("ko") {
        var dismissed = 0
        var progress: ((BackProgress) -> Unit)? = null
        var commit: (() -> Unit)? = null
        val back = object : BackPort {
            @Composable override fun Handler(enabled: Boolean, onBack: () -> Unit) = Unit
            @Composable override fun PredictiveHandler(enabled: Boolean, onProgress: (BackProgress) -> Unit, onCancel: () -> Unit, onBack: () -> Unit) {
                if (enabled) { progress = onProgress; commit = onBack }
            }
        }
        phone(fontScale = 2f, height = 2400f) {
            var open by mutableStateOf(true)
            setContent {
                TestScreen(ports = PreviewPorts(back = back)) {
                    LarmuButton("behind", {})
                    LarmuBottomSheet(open, { dismissed++; open = false }, title = "준비 상태") {
                        AppTextBlock("울림 준비 확인 2개. 정확한 알람과 알림을 확인해요. 글자를 200%로 키워도 잘리지 않아야 해요.")
                        LarmuButton(stringResource(Res.string.common_ok), {})
                    }
                }
            }
            waitForIdle()
            val label = "시트 닫기"
            onNodeWithContentDescription(label).assertIsFocused()
            onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle)).fetchSemanticsNodes().single().let { assertEquals("준비 상태", it.config[SemanticsProperties.PaneTitle]) }
            assertTrue(onAllNodes(hasText("behind")).fetchSemanticsNodes().isEmpty(), "screen behind the sheet must be inert")
            assertTargetsAndNames(2)
            assertNothingCut(minTexts = 2)
            progress!!(BackProgress(0.5f, fromLeftEdge = true))
            commit!!()
            waitForIdle()
            assertEquals(1, dismissed)
            assertTrue(onAllNodes(hasText("behind")).fetchSemanticsNodes().isNotEmpty(), "screen is reachable again")
            open = true
            waitForIdle()
            onNodeWithContentDescription(label).performClick()
            waitForIdle()
            assertEquals(2, dismissed)
        }
    }

    @Test fun dialogFocusesItsFirstActionAndConfirms() = withLocale("en") {
        var confirmed = 0
        var dismissed = 0
        phone(fontScale = 2f, height = 2400f) {
            var open by mutableStateOf(true)
            setContent {
                TestScreen {
                    LarmuDialog(
                        open, { dismissed++; open = false }, title = "Delete this alarm?",
                        confirm = DialogAction("Delete", { confirmed++; open = false }, destructive = true),
                        dismiss = DialogAction(stringResource(Res.string.common_cancel), { dismissed++; open = false }),
                        text = { DialogText("It stops ringing on this device. Group members are not told.") },
                    )
                }
            }
            waitForIdle()
            onNodeWithText("Cancel").assertIsFocused()
            onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle)).fetchSemanticsNodes().single()
            assertTargetsAndNames(2)
            assertNothingCut(minTexts = 4)
            onNodeWithText("Delete").performClick()
            waitForIdle()
            assertEquals(1, confirmed)
            assertTrue(onAllNodes(hasText("Delete")).fetchSemanticsNodes().isEmpty(), "dialog closed")
        }
    }

    @Test fun snackbarIsAPoliteLiveRegionAndTimesOut() = withLocale("en") {
        phone(fontScale = 1f, height = 1600f) {
            val state = LarmuSnackbarState()
            var result: SnackbarResult? = null
            val scope = CoroutineScope(Dispatchers.Unconfined)
            setContent { TestScreen { LarmuSnackbarHost(state) } }
            mainClock.autoAdvance = false
            scope.launch { result = state.show("Alarm on · rings tomorrow 07:30", "Undo") }
            mainClock.advanceTimeBy(400)
            val bar = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)).fetchSemanticsNodes().single()
            assertEquals(LiveRegionMode.Polite, bar.config[SemanticsProperties.LiveRegion])
            assertTargetsAndNames(1)
            onNodeWithText("Undo").performClick()
            mainClock.advanceTimeBy(400)
            assertEquals(SnackbarResult.ACTION, result)
            scope.launch { result = state.show("Saved", null) }
            mainClock.advanceTimeBy(3_000)
            assertTrue(onAllNodes(hasText("Saved")).fetchSemanticsNodes().isNotEmpty(), "plain snackbar still up at 3.0 s")
            mainClock.advanceTimeBy(1_000)
            assertEquals(SnackbarResult.DISMISSED, result, "plain snackbar gone after 3.4 s")
            scope.cancel()
        }
    }

    /**
     * DI-07 (S24+, 200% text): 실행 취소 stays 10 s. Once it went by itself, a late tap where it was does not reach the alarm switch
     * under it; a moment later taps reach the screen again. While it shows, a tap on its text stops at it too.
     */
    @Test fun anUndoSnackbarStaysLongerAndALateTapDoesNotFallThrough() = withLocale("en") {
        phone(fontScale = 2f, height = 1600f) {
            val state = LarmuSnackbarState()
            var result: SnackbarResult? = null
            var under = 0
            val scope = CoroutineScope(Dispatchers.Unconfined)
            setContent {
                TestScreen {
                    Box(Modifier.fillMaxSize().clickable { under++ })
                    LarmuSnackbarHost(state)
                }
            }
            mainClock.autoAdvance = false
            scope.launch { result = state.show("Deleted", "Undo") }
            mainClock.advanceTimeBy(400)
            val at = onNodeWithText("Undo").fetchSemanticsNode().boundsInRoot.center
            onNodeWithText("Deleted").performClick()
            mainClock.advanceTimeBy(100)
            assertEquals(0, under, "a tap on the snackbar stops at it")
            mainClock.advanceTimeBy(8_900)
            assertNull(result, "still up at 9.4 s")
            mainClock.advanceTimeBy(700)
            assertEquals(SnackbarResult.DISMISSED, result, "gone at 10 s")
            mainClock.advanceTimeBy(250)
            assertTrue(onAllNodes(hasText("Undo")).fetchSemanticsNodes().isEmpty(), "faded out")
            onRoot().performTouchInput { click(at) }
            mainClock.advanceTimeBy(100)
            assertEquals(0, under, "a late tap meant for Undo is absorbed")
            mainClock.advanceTimeBy(LarmuSnackbarState.GHOST_TAP_MILLIS)
            onRoot().performTouchInput { click(at) }
            mainClock.advanceTimeBy(100)
            assertEquals(1, under, "a moment later the screen gets taps there again")
            scope.launch { result = state.show("Saved", null) }
            mainClock.advanceTimeBy(3_800)
            onRoot().performTouchInput { click(at) }
            mainClock.advanceTimeBy(100)
            assertEquals(2, under, "a plain one leaves nothing behind")
            scope.cancel()
        }
    }

    /**
     * DI-07 review: the ghost-tap guard follows a timeout only — not one acted on, cancelled, swiped away or replaced — and only on
     * the same screen at the same place: another screen or offset lets go at once. A sideways swipe dismisses it, `replace` takes
     * the place of the one on screen. (A short accessibility time keeps the virtual clock short; the rule does not depend on it.)
     */
    @Test fun theGhostTapGuardFollowsOnlyATimeoutOnTheSameScreen() = withLocale("en") {
        phone(fontScale = 1f, height = 1600f) {
            val state = LarmuSnackbarState()
            var under = 0
            var screen by mutableStateOf<Any?>("today")
            var offset by mutableStateOf(100.dp)
            val quick = object : AccessibilityManager {
                override fun calculateRecommendedTimeoutMillis(originalTimeoutMillis: Long, containsIcons: Boolean, containsText: Boolean, containsControls: Boolean) = 1_000L
            }
            val scope = CoroutineScope(Dispatchers.Unconfined)
            setContent {
                TestScreen {
                    Box(Modifier.fillMaxSize().clickable { under++ })
                    CompositionLocalProvider(LocalAccessibilityManager provides quick) { LarmuSnackbarHost(state, offset, screen) }
                }
            }
            mainClock.autoAdvance = false
            fun shows(text: String) = onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()
            var result: SnackbarResult? = null
            scope.launch { result = state.show("Deleted", "Undo") }
            mainClock.advanceTimeBy(400)
            val at = onNodeWithText("Undo").fetchSemanticsNode().boundsInRoot.center
            fun tapThere(): Int { onRoot().performTouchInput { click(at) }; mainClock.advanceTimeBy(100); return under }

            onNodeWithText("Undo").performClick()
            mainClock.advanceTimeBy(300)
            assertEquals(SnackbarResult.ACTION, result)
            assertEquals(1, tapThere(), "acted on: nothing left behind")

            val job = scope.launch { state.show("Deleted", "Undo") }
            mainClock.advanceTimeBy(400)
            job.cancel()
            mainClock.advanceTimeBy(300)
            assertEquals(2, tapThere(), "cancelled (its screen went): nothing left behind")

            scope.launch { result = state.show("Deleted", "Undo") }
            mainClock.advanceTimeBy(400)
            onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)).performTouchInput { swipeLeft() }
            mainClock.advanceTimeBy(300)
            assertEquals(SnackbarResult.DISMISSED, result, "a sideways swipe dismisses it")
            assertEquals(3, tapThere(), "swiped away: nothing left behind")

            scope.launch { result = state.show("First", "Undo") }
            mainClock.advanceTimeBy(400)
            var second: SnackbarResult? = null
            scope.launch { second = state.show("Second", "Undo", replace = true) }
            mainClock.advanceTimeBy(400)
            assertEquals(SnackbarResult.DISMISSED, result, "the one on screen gave way at once")
            assertTrue(shows("Second") && !shows("First"))

            mainClock.advanceTimeBy(1_000)
            assertEquals(SnackbarResult.DISMISSED, second, "timed out")
            mainClock.advanceTimeBy(200)
            assertEquals(3, tapThere(), "timed out: the late tap is absorbed")
            screen = "settings"
            mainClock.advanceTimeBy(50)
            assertEquals(4, tapThere(), "another screen: let go at once")

            scope.launch { state.show("Deleted", "Undo") }
            mainClock.advanceTimeBy(1_600)
            assertEquals(4, tapThere(), "timed out again: absorbed")
            offset = 16.dp
            mainClock.advanceTimeBy(50)
            assertEquals(5, tapThere(), "another place: let go at once")
            scope.cancel()
        }
    }

    /** DI-07 review: an accessibility service's longer time for a snackbar with an action is kept (TalkBack, time to take action). */
    @Test fun anAccessibilityServicesLongerTimeIsKept() = withLocale("en") {
        phone(fontScale = 1f, height = 1600f) {
            val state = LarmuSnackbarState()
            var asked: Pair<Long, Boolean>? = null
            val longer = object : AccessibilityManager {
                override fun calculateRecommendedTimeoutMillis(originalTimeoutMillis: Long, containsIcons: Boolean, containsText: Boolean, containsControls: Boolean): Long {
                    asked = originalTimeoutMillis to containsControls
                    return originalTimeoutMillis + 2_000L
                }
            }
            var result: SnackbarResult? = null
            val scope = CoroutineScope(Dispatchers.Unconfined)
            setContent { TestScreen { CompositionLocalProvider(LocalAccessibilityManager provides longer) { LarmuSnackbarHost(state) } } }
            mainClock.autoAdvance = false
            scope.launch { result = state.show("Deleted", "Undo") }
            mainClock.advanceTimeBy(10_500)
            assertEquals(LarmuSnackbarState.ACTION_MILLIS to true, asked, "asked with the 10 s and its control")
            assertNull(result, "still up past 10 s")
            mainClock.advanceTimeBy(1_700)
            assertEquals(SnackbarResult.DISMISSED, result, "gone at 12 s")
            scope.cancel()
        }
    }

    /** P5 review M2 + L1: a dialog opened from a sheet makes the sheet inert; closing gives focus back to the opener. */
    @Test fun dialogOverASheetLeavesTheSheetInertAndFocusReturns() = withLocale("en") {
        phone(fontScale = 1f, height = 2400f) {
            var sheet by mutableStateOf(false)
            var dialog by mutableStateOf(false)
            val openSheet = FocusRequester()
            val openDialog = FocusRequester()
            setContent {
                TestScreen {
                    LarmuButton("Open sheet", { sheet = true }, Modifier.focusRequester(openSheet))
                    LarmuBottomSheet(sheet, { sheet = false }, title = "Sheet", returnFocusTo = openSheet) {
                        LarmuButton("Delete…", { dialog = true }, Modifier.focusRequester(openDialog))
                    }
                    LarmuDialog(
                        dialog, { dialog = false }, title = "Delete?", returnFocusTo = openDialog,
                        confirm = DialogAction("Delete", { dialog = false }, destructive = true), dismiss = DialogAction("Keep", { dialog = false }),
                    )
                }
            }
            waitForIdle()
            onNodeWithText("Open sheet").performClick()
            waitForIdle()
            onNodeWithText("Delete…").performClick()
            waitForIdle()
            val handle = "Close sheet"
            assertTrue(onAllNodes(hasText("Delete…")).fetchSemanticsNodes().isEmpty(), "sheet under the dialog must be inert")
            assertTrue(onAllNodes(hasContentDescription(handle)).fetchSemanticsNodes().isEmpty(), "sheet handle under the dialog must be inert")
            assertEquals(listOf("Delete?"), onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle)).fetchSemanticsNodes().map { it.config[SemanticsProperties.PaneTitle] })
            onNodeWithText("Keep").assertIsFocused()
            onNodeWithText("Keep").performClick()
            waitForIdle()
            onNodeWithText("Delete…").assertIsFocused()
            onNodeWithContentDescription(handle).performClick()
            waitForIdle()
            onNodeWithText("Open sheet").assertIsFocused()
        }
    }

    /** P5 review M3: sheet content stays above the keyboard; a field at the end scrolls into the part it leaves. */
    @Test fun sheetContentStaysAboveTheKeyboard() = withLocale("en") {
        for (rows in listOf(0, 30)) phone(fontScale = 1f, height = 1600f) {
            val keyboard = WindowInsets(bottom = 300.dp)
            setContent {
                TestScreen {
                    LarmuBottomSheet(true, {}, title = "Name", insets = keyboard) {
                        repeat(rows) { Box(Modifier.fillMaxWidth().height(40.dp)) }
                        Box(Modifier.fillMaxWidth().height(56.dp).testTag("field"))
                    }
                }
            }
            waitForIdle()
            onNodeWithTag("field").performScrollTo()
            waitForIdle()
            val keyboardTop = 1600f - with(density) { 300.dp.toPx() }
            val field = onNodeWithTag("field").fetchSemanticsNode().boundsInRoot
            assertTrue(field.height > 0f && field.bottom <= keyboardTop + 0.5f, "rows=$rows: field ${field.top}..${field.bottom} under the keyboard top $keyboardTop")
        }
    }
}

@Composable
private fun AppTextBlock(text: String) = app.larmu.ui.theme.AppText(text, style = app.larmu.ui.theme.LocalAppTypography.current.bodyS)
