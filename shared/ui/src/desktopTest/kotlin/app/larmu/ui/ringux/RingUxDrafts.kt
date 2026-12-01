package app.larmu.ui.ringux

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.MemberActionGate
import app.larmu.ui.components.ButtonKind
import app.larmu.ui.components.LarmuButton
import app.larmu.ui.components.PillShape
import app.larmu.ui.format.rememberTimeFormat
import app.larmu.ui.format.spokenTime
import app.larmu.ui.glass.glass
import app.larmu.ui.glass.rememberColor
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.app_ring_limited
import app.larmu.ui.resources.ring_generic
import app.larmu.ui.resources.test_name
import app.larmu.ui.ring.RingItem
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import app.larmu.ui.theme.Numeral
import kotlinx.datetime.Instant
import org.jetbrains.compose.resources.stringResource
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/*
 * design/ring-ux drafts (2026-12-02) — NOT product code. Three structures for the ringing screen, drawn with the app's own
 * theme, glass and numerals so the captures read like the app. Strings are inline ko/en here; the chosen draft moves its
 * copy to ui-contract/i18n/strings.json when it is implemented.
 *
 *  A  밀어서 끄기: big snooze + slide to stop. Group scope as one line over the controls, 여기서만 끄기 always (PRD as is).
 *  B  큰 끄기, 끈 뒤 한 단계: tap 끄기 / N분 뒤 다시. The sound stops at once; a group send then waits a few seconds with
 *     나만 끄기 (or 나만 미루기) as the way out. Nothing about scope on the first screen.
 *  C  시계를 길게 눌러 끄기: the dial is the stop button (hold), snooze is the one button. A group alarm adds one line and a
 *     small 나만 끄기 next to it.
 */

enum class RingDraft { A, B, C, D }

/** What the draft shows beyond plain ringing (captures only). */
sealed interface DraftPhase {
    data object Ringing : DraftPhase
    /** A: the thumb part way along. */
    data class Dragging(val fraction: Float) : DraftPhase
    /** C: the dial held part way. */
    data class Holding(val fraction: Float) : DraftPhase
    /** B: the sound is off here; the group send waits [secondsLeft] of [HOLD_SECONDS] unless 나만. */
    data class AfterGroup(val action: ActionType, val secondsLeft: Int) : DraftPhase
    /** B with more than one ringing: the next one rings and the previous one's group send waits in a banner. */
    data class NextWithPending(val previous: RingItem, val secondsLeft: Int) : DraftPhase
    /** D: the snooze length changed with −/+ for this snooze only. */
    data class Adjusted(val minutes: Int) : DraftPhase
}

const val HOLD_SECONDS = 5

@Composable
fun DraftRingScreen(draft: RingDraft, rings: List<RingItem>, locked: Boolean, online: Boolean, now: Instant, phase: DraftPhase = DraftPhase.Ringing) {
    val ring = rings.firstOrNull() ?: return
    val next = rings.getOrNull(1)
    val ringing = tr("울리는 중", "Ringing")
    Box(Modifier.fillMaxSize().semantics { paneTitle = ringing }) {
        when {
            draft == RingDraft.D -> DraftD(ring, next, locked, online, now, phase)
            phase is DraftPhase.AfterGroup -> AfterGroupB(ring, phase, locked, online)
            draft == RingDraft.A -> DraftA(ring, next, locked, online, now, (phase as? DraftPhase.Dragging)?.fraction ?: 0f)
            draft == RingDraft.B -> DraftB(ring, next, locked, now, phase as? DraftPhase.NextWithPending)
            else -> DraftC(ring, next, locked, online, now, (phase as? DraftPhase.Holding)?.fraction)
        }
    }
}

// ------------------------------------------------------------------------------------------------------------ the drafts

@Composable
private fun DraftA(ring: RingItem, next: RingItem?, locked: Boolean, online: Boolean, now: Instant, drag: Float) = Frame(
    top = { next?.let { UpNext(it, locked) } },
    middle = {
        Dial(ring, now, dialSize(272.dp))
        Names(ring, locked, Modifier.padding(top = 18.dp))
    },
    bottom = {
        if (!locked) ScopeLines(ring, online)
        if (ring.kind != RingItem.Kind.TEST) {
            if (ring.canSnooze) SnoozeButton(ring, 76.dp, 21.sp) else SpentLine()
        }
        SlideToStop(drag)
        if (ring.kind != RingItem.Kind.TEST) LarmuButton(tr("여기서만 끄기", "Stop here only"), {}, kind = ButtonKind.TEXT)
    },
)

@Composable
private fun DraftB(ring: RingItem, next: RingItem?, locked: Boolean, now: Instant, pending: DraftPhase.NextWithPending?) = Frame(
    top = {
        pending?.let { PendingBanner(it, locked) }
        next?.let { UpNext(it, locked) }
    },
    middle = {
        Dial(ring, now, dialSize(272.dp))
        Names(ring, locked, Modifier.padding(top = 18.dp))
    },
    bottom = {
        if (ring.kind != RingItem.Kind.TEST) {
            if (ring.canSnooze) SnoozeButton(ring, 64.dp, 18.sp) else SpentLine()
        }
        StopButton()
    },
)

@Composable
private fun DraftC(ring: RingItem, next: RingItem?, locked: Boolean, online: Boolean, now: Instant, hold: Float?) = Frame(
    top = { next?.let { UpNext(it, locked) } },
    middle = {
        Names(ring, locked, Modifier.padding(bottom = 18.dp))
        Dial(ring, now, dialSize(288.dp), hold = hold ?: 0f, pressable = true)
        AppText(tr("길게 눌러 끄기", "Hold to stop"), Modifier.padding(top = 14.dp),
            style = LocalAppTypography.current.body.copy(fontSize = 19.sp, fontWeight = FontWeight(650)), textAlign = TextAlign.Center)
        if (!locked && ring.groupDismiss) {
            Column(Modifier.padding(top = 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ScopeLines(ring, online)
                LarmuButton(tr("나만 끄기", "Stop just me"), {}, kind = ButtonKind.GLASS)
            }
        } else if (locked && ring.kind == RingItem.Kind.GROUP && ring.groupDismiss) {
            LarmuButton(tr("나만 끄기", "Stop just me"), {}, Modifier.padding(top = 16.dp), kind = ButtonKind.GLASS)
        } else if (!locked) {
            ScopeLines(ring, online, Modifier.padding(top = 12.dp))
        }
    },
    bottom = {
        if (ring.kind != RingItem.Kind.TEST) {
            if (ring.canSnooze) SnoozeButton(ring, 80.dp, 21.sp) else SpentLine()
        }
    },
)

/** B, after 끄기 or N분 뒤 다시 on a group-scope alarm: quiet here, the send waits with the way out. */
@Composable
private fun AfterGroupB(ring: RingItem, phase: DraftPhase.AfterGroup, locked: Boolean, online: Boolean) {
    val type = LocalAppTypography.current
    val dismiss = phase.action == ActionType.DISMISS
    Frame(
        middle = {
            Countdown(phase.secondsLeft, dialSize(200.dp))
            AppText(if (dismiss) tr("껐어요", "Stopped") else tr("${ring.snoozeMinutes}분 뒤 다시 울려요", "Rings again in ${ring.snoozeMinutes} min"),
                Modifier.padding(top = 22.dp).semantics { heading() }, style = type.titleL, textAlign = TextAlign.Center)
            val line = when {
                locked -> tr("설정대로 보내요", "Sending as set")
                !online -> tr("연결되면 동의한 멤버에게도 보내요. 2분이 지나면 보내지 않아요", "Goes to consenting members once you reconnect, not after 2 min")
                else -> tr("${ring.groupName}의 동의한 멤버에게도 보내요", "Also goes to consenting members of ${ring.groupName}")
            }
            AppText(line, Modifier.padding(top = 10.dp).widthIn(max = 320.dp).semantics { liveRegion = LiveRegionMode.Polite },
                style = type.body.copy(lineHeight = 1.45.em), color = LocalLiveColors.current.ink2, textAlign = TextAlign.Center)
        },
        bottom = {
            val c = LocalAppColors.current
            val shape = PillShape
            Box(
                Modifier.fillMaxWidth().heightIn(min = 72.dp).glass(Dimens.backdrop.snooze, shape, fill = rememberColor(c.glassStrong)).clip(shape)
                    .clickable(role = Role.Button) {}.padding(horizontal = 20.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                AppText(if (dismiss) tr("나만 끄기", "Stop just me") else tr("나만 미루기", "Snooze just me"),
                    style = type.body.copy(fontSize = 20.sp, fontWeight = FontWeight(650)), textAlign = TextAlign.Center)
            }
            LarmuButton(tr("지금 보내기", "Send now"), {}, kind = ButtonKind.TEXT)
        },
    )
}

// ------------------------------------------------------------------------------------------------------------ pieces

/** The dial in the middle of the space above the controls (no hole between the time and the buttons), controls at the bottom. */
@Composable
private fun Frame(top: @Composable ColumnScope.() -> Unit = {}, middle: @Composable ColumnScope.() -> Unit, bottom: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp), content = top)
            Spacer(Modifier.weight(1f).heightIn(min = 16.dp))
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, content = middle)
            Spacer(Modifier.weight(1f).heightIn(min = 24.dp))
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp), content = bottom)
        }
    }
}

@Composable
private fun dialSize(normal: Dp): Dp = if (LocalDensity.current.fontScale >= 1.5f) 184.dp else normal

/** The name (generic when locked, 시험 알람 for the test), the group's name under it when unlocked, and the limited/test line. */
@Composable
private fun Names(ring: RingItem, locked: Boolean, modifier: Modifier) {
    val type = LocalAppTypography.current
    val ink2 = LocalLiveColors.current.ink2
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        val name = when {
            ring.kind == RingItem.Kind.TEST -> stringResource(Res.string.test_name)
            locked || ring.title == null -> stringResource(Res.string.ring_generic)
            else -> ring.title
        }
        AppText(name, Modifier.semantics { heading() }, style = type.titleM.copy(fontWeight = FontWeight(600)), textAlign = TextAlign.Center)
        if (!locked && ring.kind == RingItem.Kind.GROUP) ring.groupName?.let {
            AppText(it, Modifier.padding(top = 2.dp), style = type.bodyS.copy(fontWeight = FontWeight(500)), color = ink2, textAlign = TextAlign.Center)
        }
        if (ring.kind == RingItem.Kind.TEST) {
            AppText(tr("소리가 들리는지 확인하세요", "Check that you can hear it"), Modifier.padding(top = 4.dp), style = type.bodyS, color = ink2, textAlign = TextAlign.Center)
        }
        if (ring.limited) {
            AppText(stringResource(Res.string.app_ring_limited), Modifier.padding(top = 4.dp), style = type.bodyS, color = ink2, textAlign = TextAlign.Center)
        }
    }
}

/** The next one that rings once this one is off (동시 울림 하나로): its time and name, the generic name when locked. */
@Composable
internal fun UpNext(next: RingItem, locked: Boolean) {
    val format = rememberTimeFormat()
    val name = if (locked || next.title == null) stringResource(Res.string.ring_generic) else next.title
    val time = format.text(next.time)
    AppText(tr("이어서 $time $name", "Up next $time $name"), style = LocalAppTypography.current.bodyS.copy(fontWeight = FontWeight(600)),
        color = LocalLiveColors.current.ink2, textAlign = TextAlign.Center)
}

/**
 * The group scope as words outside any button, only when the action goes to the group (personal and own-devices scopes say
 * nothing: that is the default). Offline adds the 2-minute rule in one line.
 */
@Composable
private fun ScopeLines(ring: RingItem, online: Boolean, modifier: Modifier = Modifier) {
    if (ring.kind != RingItem.Kind.GROUP) return
    val line = when {
        ring.groupDismiss && ring.groupSnooze -> tr("동의한 멤버도 같이 끄고 미뤄요", "Consenting members stop and snooze with you")
        ring.groupDismiss -> tr("끄면 동의한 멤버도 같이 꺼져요", "Stopping also stops consenting members")
        ring.groupSnooze -> tr("미루면 동의한 멤버도 같이 미뤄져요", "Snoozing also snoozes consenting members")
        else -> return
    }
    val type = LocalAppTypography.current
    Column(modifier.widthIn(max = 330.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        AppText(line, style = type.bodyS.copy(fontWeight = FontWeight(600)), textAlign = TextAlign.Center)
        if (!online) AppText(tr("오프라인이에요. 2분 안에 연결되면 보내요", "Offline. Sent if you reconnect within 2 min"),
            style = type.bodyS, color = LocalLiveColors.current.ink2, textAlign = TextAlign.Center)
    }
}

/** N분 뒤 다시 with the snoozes left as words (no dots). */
@Composable
private fun SnoozeButton(ring: RingItem, height: Dp, size: androidx.compose.ui.unit.TextUnit) {
    val c = LocalAppColors.current
    val type = LocalAppTypography.current
    val label = tr("${ring.snoozeMinutes}분 뒤 다시", "Again in ${ring.snoozeMinutes} min")
    val left = tr("${ring.snoozesLeft}번 남음", "${ring.snoozesLeft} left")
    val shape = PillShape
    Column(
        Modifier.fillMaxWidth().heightIn(min = height).glass(Dimens.backdrop.snooze, shape, fill = rememberColor(c.glassStrong)).clip(shape)
            .clickable(role = Role.Button) {}.clearAndSetSemantics { contentDescription = "$label, $left"; role = Role.Button }
            .padding(horizontal = 20.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        AppText(label, style = type.body.copy(fontSize = size, fontWeight = FontWeight(650), letterSpacing = (-0.01).em), textAlign = TextAlign.Center)
        AppText(left, style = type.bodyS.copy(fontWeight = FontWeight(500)), color = LocalLiveColors.current.ink2, textAlign = TextAlign.Center)
    }
}

/** Spent (or not allowed): no disabled button, one quiet line where it was. */
@Composable
internal fun SpentLine() {
    AppText(tr("더 미룰 수 없어요", "No more snoozes"), Modifier.heightIn(min = 48.dp).padding(top = 12.dp),
        style = LocalAppTypography.current.body.copy(fontWeight = FontWeight(500)), color = LocalLiveColors.current.ink2, textAlign = TextAlign.Center)
}

/** B: the large cream 끄기. */
@Composable
private fun StopButton() {
    val c = LocalAppColors.current
    val label = tr("끄기", "Stop")
    Box(
        Modifier.fillMaxWidth().heightIn(min = 128.dp).clip(RoundedCornerShape(48.dp)).background(c.dismiss).clickable(role = Role.Button) {}
            .clearAndSetSemantics { contentDescription = label; role = Role.Button }.padding(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        val size = with(LocalDensity.current) { if (32.sp.toDp() > 48.dp) 48.dp.toSp() else 32.sp }
        AppText(label, style = LocalAppTypography.current.body.copy(fontSize = size, fontWeight = FontWeight(700), letterSpacing = (-0.01).em), color = rememberColor(c.onDismiss))
    }
}

/** A: a cream thumb slid along a glass track. TalkBack and switch access get a plain button (double tap stops). */
@Composable
private fun SlideToStop(fraction: Float) {
    val c = LocalAppColors.current
    val type = LocalAppTypography.current
    val label = tr("밀어서 끄기", "Slide to stop")
    val stop = tr("끄기", "Stop")
    val shape = PillShape
    BoxWithConstraints(
        Modifier.fillMaxWidth().heightIn(min = 84.dp).glass(Dimens.backdrop.snooze, shape, fill = rememberColor(c.glassStrong)).clip(shape)
            .clearAndSetSemantics { contentDescription = stop; role = Role.Button; onClick(stop) { true } },
    ) {
        val pad = 7.dp
        val thumb = 70.dp
        val travel = (maxWidth - thumb - pad * 2).coerceAtLeast(0.dp)
        if (fraction > 0f) {
            Box(Modifier.align(Alignment.CenterStart).padding(start = pad).width(thumb + travel * fraction).heightIn(min = thumb).background(c.dismiss.copy(alpha = 0.28f), shape))
        }
        AppText(label, Modifier.align(Alignment.Center).padding(start = thumb + pad, end = 16.dp, top = 8.dp, bottom = 8.dp).alpha((1f - fraction * 1.6f).coerceIn(0f, 1f)),
            style = type.body.copy(fontSize = 20.sp, fontWeight = FontWeight(650)), textAlign = TextAlign.Center)
        Box(Modifier.align(Alignment.CenterStart).padding(start = pad).offset(x = travel * fraction).size(thumb).background(c.dismiss, CircleShape), contentAlignment = Alignment.Center) {
            val ink = c.onDismiss
            Canvas(Modifier.size(26.dp)) {
                val w = size.width
                val stroke = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                drawLine(ink, Offset(w * 0.12f, w / 2), Offset(w * 0.86f, w / 2), 3.dp.toPx(), StrokeCap.Round)
                drawPath(Path().apply { moveTo(w * 0.56f, w * 0.2f); lineTo(w * 0.88f, w / 2); lineTo(w * 0.56f, w * 0.8f) }, ink, style = stroke)
            }
        }
    }
}

/**
 * The ring dial (as RingScreen's: the day's track and the sun going round in the ten minutes before the ring stops by
 * itself), the time inside. C: [pressable] gives it a faint disc and [hold] draws the cream arc of a hold in progress.
 */
@Composable
private fun Dial(ring: RingItem, now: Instant, size: Dp, hold: Float = 0f, pressable: Boolean = false) {
    val c = LocalAppColors.current
    val live = LocalLiveColors.current
    val total = (ring.ringUntil - ring.startedAt).inWholeMilliseconds.coerceAtLeast(1)
    val progress = ((now - ring.startedAt).inWholeMilliseconds.toFloat() / total).coerceIn(0f, 1f)
    val format = rememberTimeFormat()
    val parts = format.parts(ring.time)
    val spoken = spokenTime(ring.time)
    val minutesLeft = ((ring.ringUntil - now).inWholeSeconds.coerceAtLeast(0) + 59) / 60
    val autoStop = tr("${minutesLeft}분 후 자동 종료", "Stops by itself in $minutesLeft min")
    val big = LocalDensity.current.fontScale >= 1.5f
    val stop = tr("끄기", "Stop")
    val holdLabel = tr("길게 눌러 끄기", "Hold to stop")
    val a11y = if (pressable) Modifier.clearAndSetSemantics {
        contentDescription = "$spoken, $holdLabel"; stateDescription = autoStop; role = Role.Button; onClick(stop) { true }
    } else Modifier.clearAndSetSemantics { contentDescription = spoken; stateDescription = autoStop }
    Box(Modifier.size(size).then(a11y), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val r = this.size.minDimension / 2f * (140f / 146f)
            if (pressable) {
                drawCircle(c.glassStrong.copy(alpha = c.glassStrong.alpha * 0.55f), r - 2.dp.toPx())
                drawCircle(c.dismiss.copy(alpha = 0.16f * hold), r - 2.dp.toPx())
            }
            drawCircle(c.dialTrack, r, style = Stroke(1.dp.toPx()))
            if (hold > 0f) drawArc(c.dismiss, -90f, 360f * hold, false, Offset(center.x - r, center.y - r), androidx.compose.ui.geometry.Size(r * 2, r * 2),
                style = Stroke(6.dp.toPx(), cap = StrokeCap.Round))
            val angle = 2 * PI * progress - PI / 2
            val sun = Offset(center.x + r * cos(angle).toFloat(), center.y + r * sin(angle).toFloat())
            drawCircle(c.arcB.copy(alpha = 0.35f), 9.dp.toPx(), sun)
            drawCircle(live.sky.ink, 5.dp.toPx(), sun)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val type = LocalAppTypography.current
            // 200 %: a fixed size in dp (RingScreen's 68.sp grows with the font scale and pushes the minutes out of the dial).
            val bigSize = with(LocalDensity.current) { 50.dp.toSp() }
            val style = type.numeral(Numeral.RING).let { if (big) it.copy(fontSize = bigSize) else if (size < 280.dp) it.copy(fontSize = it.fontSize * 0.93f) else it }.copy(lineHeight = 0.98.em)
            parts.ap?.let { AppText(it, Modifier.padding(bottom = 2.dp), style = type.label.copy(fontWeight = FontWeight(600), letterSpacing = 0.06.em), color = live.ink2) }
            val (h, m) = parts.main.split(':').let { it.first() to it.last() }
            AppText(h.padStart(2, '0'), style = style)
            AppText(m, style = style, color = live.ink2)
        }
    }
}

/** B: the seconds before the group send, as a thin ring running down around the number. */
@Composable
private fun Countdown(secondsLeft: Int, size: Dp) {
    val c = LocalAppColors.current
    val label = tr("${secondsLeft}초 뒤 보내요", "Sends in $secondsLeft s")
    Box(Modifier.size(size).clearAndSetSemantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val r = this.size.minDimension / 2f - 4.dp.toPx()
            drawCircle(c.dialTrack, r, style = Stroke(1.dp.toPx()))
            drawArc(c.dismiss, -90f, 360f * secondsLeft / HOLD_SECONDS, false, Offset(center.x - r, center.y - r), androidx.compose.ui.geometry.Size(r * 2, r * 2),
                style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
        }
        AppText("$secondsLeft", style = LocalAppTypography.current.numeral(Numeral.RING).copy(fontSize = if (size < 200.dp) 56.sp else 84.sp, lineHeight = 1.em))
    }
}

/** B with several ringing: the one just stopped, its group send still waiting, over the next one's screen. */
@Composable
internal fun PendingBanner(p: DraftPhase.NextWithPending, locked: Boolean) {
    val type = LocalAppTypography.current
    val shape = RoundedCornerShape(22.dp)
    val name = if (locked || p.previous.title == null) stringResource(Res.string.ring_generic) else p.previous.title
    Row(
        Modifier.fillMaxWidth().glass(Dimens.backdrop.glass, shape).padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            AppText(tr("$name 껐어요", "$name stopped"), style = type.bodyS.copy(fontWeight = FontWeight(600)))
            AppText(tr("${p.secondsLeft}초 뒤 동의한 멤버에게도 보내요", "Goes to consenting members in ${p.secondsLeft} s"), style = type.caption, color = LocalLiveColors.current.ink2)
        }
        LarmuButton(tr("나만", "Just me"), {}, kind = ButtonKind.GLASS)
    }
}

// ------------------------------------------------------------------------------------------------------------ helpers

internal val RingItem.snoozesLeft get() = (MemberActionGate.MAX_TOTAL_SNOOZES - snoozesUsed).coerceAtLeast(0)
internal val RingItem.canSnooze get() = kind != RingItem.Kind.TEST && snoozeAllowed && snoozesLeft > 0
internal val RingItem.groupDismiss get() = kind == RingItem.Kind.GROUP && dismissScope == ActionScope.CONSENTED_GROUP
internal val RingItem.groupSnooze get() = kind == RingItem.Kind.GROUP && snoozeScope == ActionScope.CONSENTED_GROUP

@Composable
internal fun tr(ko: String, en: String): String = if (Locale.current.language == "en") en else ko
