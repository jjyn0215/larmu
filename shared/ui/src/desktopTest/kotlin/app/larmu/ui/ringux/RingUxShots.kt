package app.larmu.ui.ringux

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.ui.TestScreen
import app.larmu.ui.hangGuard
import app.larmu.ui.platform.PreviewLocaleFormat
import app.larmu.ui.platform.PreviewPorts
import app.larmu.ui.ring.RingItem
import app.larmu.ui.theme.SkyStage
import app.larmu.ui.withLocale
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalTime
import org.junit.Assume
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.time.Duration

/**
 * design/ring-ux captures, only when `LARMU_SHOTS` names a directory (otherwise skipped): each draft over the same cases,
 * 360×800 dp at 2× (taller for 200 %), as CopyDietShots.
 */
@OptIn(ExperimentalTestApi::class)
class RingUxShots {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = hangGuard()

    private val dir = System.getenv("LARMU_SHOTS")

    /** [scrolled]: also the same screen scrolled to the end (200 % on a 360×800 dp phone does not fit). */
    private fun shot(name: String, lang: String = "ko", fontScale: Float = 1f, height: Float = 1600f, h24: Boolean = true, scrolled: String? = null,
                     stage: SkyStage = SkyStage.DAWN, content: @Composable () -> Unit) {
        Assume.assumeTrue(dir != null)
        withLocale(lang) {
            runSkikoComposeUiTest(size = Size(720f, height), density = Density(2f, fontScale)) {
                setContent {
                    TestScreen(stage = stage, reduceMotion = true, ports = remember { PreviewPorts(localeFormat = PreviewLocaleFormat(h24 = h24)) }, content = content)
                }
                waitForIdle()
                val first = onRoot().captureToImage().toAwtImage()
                ImageIO.write(first, "png", File(dir, "$name.png").also { it.parentFile.mkdirs() })
                if (scrolled != null) {
                    onNode(hasScrollAction()).performTouchInput { repeat(4) { swipeUp(startY = bottom - 20f, endY = top + 20f) } }
                    waitForIdle()
                    val end = onRoot().captureToImage().toAwtImage()
                    val same = end.width == first.width && end.height == first.height &&
                        end.getRGB(0, 0, end.width, end.height, null, 0, end.width).contentEquals(first.getRGB(0, 0, first.width, first.height, null, 0, first.width))
                    if (!same) ImageIO.write(end, "png", File(dir, "$scrolled.png")) // only when it scrolls at all
                }
            }
        }
    }

    private val started = Instant.parse("2026-10-24T07:00:00Z")
    private val now = started + Duration.parse("60s")
    private val wake = RingItem("o1", LocalTime(7, 0), "출근 준비", RingItem.Kind.PERSONAL, snoozeMinutes = 5, snoozesUsed = 1,
        snoozeAllowed = true, dismissScope = ActionScope.SELF_DEVICES, snoozeScope = ActionScope.SELF_DEVICES, startedAt = started,
        ringUntil = started + Duration.parse("10m"))
    private val study = wake.copy(occurrenceId = "o3", title = "스터디 기상", kind = RingItem.Kind.GROUP, groupName = "스터디 모임",
        dismissScope = ActionScope.CONSENTED_GROUP, snoozeScope = ActionScope.CONSENTED_GROUP)
    private val gym = wake.copy(occurrenceId = "o2", time = LocalTime(7, 5), title = "운동")

    private fun case(name: String, content: @Composable () -> Unit): Pair<String, @Composable () -> Unit> = name to content

    private fun cases(d: RingDraft) = listOf(
        case("01-personal") { DraftRingScreen(d, listOf(wake), locked = false, online = true, now = now) },
        case("02-group-online") { DraftRingScreen(d, listOf(study), locked = false, online = true, now = now) },
        case("03-group-offline") { DraftRingScreen(d, listOf(study), locked = false, online = false, now = now) },
        case("04-locked-group") { DraftRingScreen(d, listOf(study.copy(title = null)), locked = true, online = true, now = now) },
        case("05-two-ringing") { DraftRingScreen(d, listOf(study, gym), locked = false, online = true, now = now) },
        case("06-snooze-spent") { DraftRingScreen(d, listOf(wake.copy(snoozesUsed = 3, snoozeAllowed = false)), locked = false, online = true, now = now) },
        case("07-test") { DraftRingScreen(d, listOf(wake.copy(kind = RingItem.Kind.TEST, title = null)), locked = false, online = true, now = now) },
        case("08-limited") { DraftRingScreen(d, listOf(wake.copy(limited = true)), locked = false, online = true, now = now) },
    )

    private fun en200(d: RingDraft, phase: DraftPhase = DraftPhase.Ringing, name: String = "09-en-12h-200pct") =
        // D rings in the sky of its hour (19:30 is 황혼); A–C were drawn on 새벽 throughout.
        shot("${d.name}/$name", lang = "en", fontScale = 2f, h24 = false, scrolled = "${d.name}/$name-end", stage = if (d == RingDraft.D) SkyStage.DUSK else SkyStage.DAWN) {
            val s = study.copy(time = LocalTime(19, 30), title = "Study wake-up", groupName = "Study group", startedAt = started, snoozesUsed = 1)
            DraftRingScreen(d, listOf(s, gym.copy(time = LocalTime(19, 35), title = "Gym")), locked = false, online = true, now = now, phase = phase)
        }

    private fun all(d: RingDraft) = cases(d).forEach { (name, content) -> shot("${d.name}/$name", content = content) }

    @Test fun draftA() {
        all(RingDraft.A)
        en200(RingDraft.A)
        shot("A/10-sliding") { DraftRingScreen(RingDraft.A, listOf(wake), locked = false, online = true, now = now, phase = DraftPhase.Dragging(0.55f)) }
    }

    @Test fun draftB() {
        all(RingDraft.B)
        en200(RingDraft.B)
        shot("B/10-after-stop-group") { DraftRingScreen(RingDraft.B, listOf(study), false, true, now, DraftPhase.AfterGroup(ActionType.DISMISS, 4)) }
        shot("B/11-after-stop-offline") { DraftRingScreen(RingDraft.B, listOf(study), false, false, now, DraftPhase.AfterGroup(ActionType.DISMISS, 4)) }
        shot("B/12-after-stop-locked") { DraftRingScreen(RingDraft.B, listOf(study.copy(title = null)), true, true, now, DraftPhase.AfterGroup(ActionType.DISMISS, 4)) }
        shot("B/13-after-snooze-group") { DraftRingScreen(RingDraft.B, listOf(study), false, true, now, DraftPhase.AfterGroup(ActionType.SNOOZE, 4)) }
        shot("B/14-two-ringing-next") { DraftRingScreen(RingDraft.B, listOf(gym), false, true, now, DraftPhase.NextWithPending(study, 3)) }
        en200(RingDraft.B, DraftPhase.AfterGroup(ActionType.DISMISS, 4), "15-en-200pct-after-stop")
    }

    @Test fun draftC() {
        all(RingDraft.C)
        en200(RingDraft.C)
        shot("C/10-holding") { DraftRingScreen(RingDraft.C, listOf(wake), locked = false, online = true, now = now, phase = DraftPhase.Holding(0.6f)) }
    }

    @Test fun draftD() {
        all(RingDraft.D)
        en200(RingDraft.D)
        val d = RingDraft.D
        shot("D/10-after-stop-group") { DraftRingScreen(d, listOf(study), false, true, now, DraftPhase.AfterGroup(ActionType.DISMISS, 4)) }
        shot("D/11-after-stop-offline") { DraftRingScreen(d, listOf(study), false, false, now, DraftPhase.AfterGroup(ActionType.DISMISS, 4)) }
        shot("D/12-after-stop-locked") { DraftRingScreen(d, listOf(study.copy(title = null)), true, true, now, DraftPhase.AfterGroup(ActionType.DISMISS, 4)) }
        shot("D/13-after-snooze-group") { DraftRingScreen(d, listOf(study), false, true, now, DraftPhase.AfterGroup(ActionType.SNOOZE, 4)) }
        shot("D/14-two-ringing-next") { DraftRingScreen(d, listOf(gym), false, true, now, DraftPhase.NextWithPending(study, 3)) }
        en200(d, DraftPhase.AfterGroup(ActionType.DISMISS, 4), "15-en-200pct-after-stop")
        shot("D/16-snooze-adjusted") { DraftRingScreen(d, listOf(wake.copy(snoozesUsed = 2)), false, true, now, DraftPhase.Adjusted(10)) }
        val day = Instant.parse("2026-10-24T10:00:00Z")
        shot("D/17-day-10h", stage = SkyStage.DAY) {
            DraftRingScreen(d, listOf(wake.copy(time = LocalTime(10, 0), title = "회의 준비", snoozesUsed = 0, startedAt = day, ringUntil = day + Duration.parse("10m"))), false, true, day + Duration.parse("60s"))
        }
        val night = Instant.parse("2026-10-24T23:30:00Z")
        shot("D/18-night-23h", stage = SkyStage.NIGHT) {
            DraftRingScreen(d, listOf(wake.copy(time = LocalTime(23, 30), title = "약 먹기", snoozesUsed = 0, startedAt = night, ringUntil = night + Duration.parse("10m"))), false, true, night + Duration.parse("60s"))
        }
    }

    /** The implemented screen (app.larmu.ui.ring.RingScreen, D1) over the same cases, into shots/impl. */
    @Test fun implemented() {
        val steps = listOf(1, 2, 3, 4, 5, 10, 15, 20, 25, 30)
        val date = kotlinx.datetime.LocalDate(2026, 10, 24)
        fun real(name: String, rings: List<RingItem>, locked: Boolean = false, stage: SkyStage = SkyStage.DAWN, lang: String = "ko", fontScale: Float = 1f,
                 h24: Boolean = true, at: Instant = now, held: app.larmu.ui.ring.RingHold? = null) =
            shot("impl/$name", lang = lang, fontScale = fontScale, h24 = h24, stage = stage, scrolled = if (fontScale > 1f) "impl/$name-end" else null) {
                app.larmu.ui.ring.RingScreen(rings.map { it.copy(date = date) }, locked, onDismiss = {}, onSnooze = { _, _ -> }, snoozeSteps = steps,
                    held = held?.let { it.copy(ring = it.ring.copy(date = date)) }, clock = object : kotlinx.datetime.Clock { override fun now() = at })
            }
        fun hold(ring: RingItem, type: ActionType = ActionType.DISMISS, online: Boolean = true) =
            app.larmu.ui.ring.RingHold(ring, type, ring.snoozeMinutes, now + Duration.parse("4s"), online)
        real("10-held-group", emptyList(), held = hold(study))
        real("11-held-offline", emptyList(), held = hold(study, online = false))
        real("12-held-locked", emptyList(), locked = true, held = hold(study.copy(title = null)))
        real("13-held-snooze", emptyList(), held = hold(study, ActionType.SNOOZE))
        real("14-held-band", listOf(gym), held = hold(study))
        real("15-held-en-200pct", emptyList(), held = hold(study.copy(time = LocalTime(19, 30), title = "Study wake-up", groupName = "Study group")),
            stage = SkyStage.DUSK, lang = "en", fontScale = 2f, h24 = false)
        real("01-personal", listOf(wake))
        real("02-group", listOf(study))
        real("04-locked-group", listOf(study.copy(title = null)), locked = true)
        real("05-two-ringing", listOf(study, gym))
        real("06-snooze-spent", listOf(wake.copy(snoozesUsed = 3, snoozeAllowed = false)))
        real("07-test", listOf(wake.copy(kind = RingItem.Kind.TEST, title = null)))
        real("08-limited", listOf(wake.copy(limited = true)))
        real("09-en-12h-200pct", listOf(study.copy(time = LocalTime(19, 30), title = "Study wake-up", groupName = "Study group"), gym.copy(time = LocalTime(19, 35), title = "Gym")),
            stage = SkyStage.DUSK, lang = "en", fontScale = 2f, h24 = false)
        real("16-first-ring-10min", listOf(wake.copy(snoozesUsed = 0, snoozeMinutes = 10)))
        val day = Instant.parse("2026-10-24T10:00:00Z")
        real("17-day-10h", listOf(wake.copy(time = LocalTime(10, 0), title = "회의 준비", snoozesUsed = 0, startedAt = day, ringUntil = day + Duration.parse("10m"))),
            stage = SkyStage.DAY, at = day + Duration.parse("60s"))
        val night = Instant.parse("2026-10-24T23:30:00Z")
        real("18-night-23h", listOf(wake.copy(time = LocalTime(23, 30), title = "약 먹기", snoozesUsed = 0, startedAt = night, ringUntil = night + Duration.parse("10m"))),
            stage = SkyStage.NIGHT, at = night + Duration.parse("60s"))
    }
}
