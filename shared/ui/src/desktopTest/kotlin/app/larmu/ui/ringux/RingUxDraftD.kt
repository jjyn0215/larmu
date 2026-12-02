package app.larmu.ui.ringux

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.larmu.shared.domain.ActionType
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
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.stringResource

/*
 * Draft D (2026-12-02, after the user showed One UI's alarm screen): no dial. The name small, the time in one heavy line,
 * the date; the sky of the hour softened as if blurred; a round 끄기 with a glow two thirds down; at the bottom one pill,
 * N분 뒤 다시, with −/+ to change this snooze's length in place. A group send is held a moment after the tap, in the same
 * layout (the circle counts down, the pill becomes 나만 끄기). Not product code.
 */

/** Snooze lengths the −/+ walk through: by the minute up to 5, then by 5 up to 30. */
val SNOOZE_STEPS = listOf(1, 2, 3, 4, 5, 10, 15, 20, 25, 30)

@Composable
internal fun DraftD(ring: RingItem, next: RingItem?, locked: Boolean, online: Boolean, now: Instant, phase: DraftPhase) {
    val after = phase as? DraftPhase.AfterGroup
    val pending = phase as? DraftPhase.NextWithPending
    val minutes = (phase as? DraftPhase.Adjusted)?.minutes ?: ring.snoozeMinutes
    Box(Modifier.fillMaxSize()) {
        Spacer(Modifier.fillMaxSize().softSky())
        BoxWithConstraints(Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (pending != null || next != null) {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        pending?.let { PendingBanner(it, locked) }
                        next?.let { UpNext(it, locked) }
                    }
                    Spacer(Modifier.height(28.dp))
                } else {
                    Spacer(Modifier.height(64.dp))
                }
                TimeBlock(ring, locked, now)
                Spacer(Modifier.weight(1f).heightIn(min = 32.dp))
                if (after != null) HeldCircle(ring, after, locked, online) else StopCircle()
                Spacer(Modifier.weight(0.5f).heightIn(min = 28.dp))
                when {
                    after != null -> Pill(if (after.action == ActionType.DISMISS) tr("나만 끄기", "Stop just me") else tr("나만 미루기", "Snooze just me"))
                    ring.kind == RingItem.Kind.TEST -> Spacer(Modifier.height(64.dp))
                    ring.canSnooze -> SnoozeStepper(ring, minutes)
                    else -> SpentLine()
                }
            }
        }
    }
}

/**
 * The hour's sky (tokens s1–s4 and glow) as if blurred: the same vertical gradient with three wide, soft colour pools and no
 * stars, so the time and the buttons sit on a calm field.
 */
@Composable
private fun Modifier.softSky(): Modifier {
    val live = LocalLiveColors.current
    return drawBehind {
        val c = live.sky
        drawRect(Brush.verticalGradient(0f to c.s1, 0.38f to c.s2, 0.72f to c.s3, 1f to c.s4))
        pool(c.s3, Offset(size.width * 0.92f, size.height * 0.40f), size.width * 0.85f, 0.85f)
        pool(mix(c.s4, c.glow), Offset(size.width * 0.05f, size.height * 0.74f), size.width * 0.95f, 0.9f)
        pool(c.glow.copy(alpha = (c.glow.alpha * 3f).coerceAtMost(1f)), Offset(size.width * 0.5f, size.height * 1.04f), size.width * 1.1f, 1f)
    }
}

private fun DrawScope.pool(color: Color, center: Offset, radius: Float, alpha: Float) {
    drawCircle(Brush.radialGradient(0f to color.copy(alpha = color.alpha * alpha), 1f to color.copy(alpha = 0f), center = center, radius = radius), radius, center)
}

private fun mix(a: Color, b: Color): Color {
    val t = b.alpha
    return Color(a.red + (b.red - a.red) * t, a.green + (b.green - a.green) * t, a.blue + (b.blue - a.blue) * t, 1f)
}

/** The name small, the time in one heavy line (its own size in dp: 200 % text does not push it off), the date. */
@Composable
private fun TimeBlock(ring: RingItem, locked: Boolean, now: Instant) {
    val type = LocalAppTypography.current
    val live = LocalLiveColors.current
    val density = LocalDensity.current
    val name = when {
        ring.kind == RingItem.Kind.TEST -> stringResource(Res.string.test_name)
        locked || ring.title == null -> stringResource(Res.string.ring_generic)
        else -> ring.title
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        AppText(name, Modifier.semantics { heading() }, style = type.body.copy(fontSize = 17.sp, fontWeight = FontWeight(600)), textAlign = TextAlign.Center)
        if (!locked && ring.kind == RingItem.Kind.GROUP) ring.groupName?.let {
            AppText(it, style = type.bodyS.copy(fontWeight = FontWeight(500)), color = live.ink2, textAlign = TextAlign.Center)
        }
        val parts = rememberTimeFormat().parts(ring.time)
        val spoken = spokenTime(ring.time)
        val minutesLeft = ((ring.ringUntil - now).inWholeSeconds.coerceAtLeast(0) + 59) / 60
        val autoStop = tr("${minutesLeft}분 후 자동 종료", "Stops by itself in $minutesLeft min")
        val big = with(density) { 96.dp.toSp() }
        val small = with(density) { 26.dp.toSp() }
        Row(Modifier.padding(top = 2.dp).clearAndSetSemantics { contentDescription = spoken; stateDescription = autoStop }, verticalAlignment = Alignment.Bottom) {
            val ap: @Composable () -> Unit = {
                parts.ap?.let { AppText(it, Modifier.padding(start = 6.dp, end = 6.dp, bottom = 19.dp), style = type.titleS.copy(fontSize = small, fontWeight = FontWeight(650))) }
            }
            if (parts.apFirst) ap()
            AppText(parts.main, style = type.titleXl.copy(fontSize = big, fontWeight = FontWeight(700), letterSpacing = (-0.035).em, lineHeight = 1.05.em))
            if (!parts.apFirst) ap()
        }
        AppText(dateLine(ring.startedAt), style = type.body.copy(fontSize = 17.sp, fontWeight = FontWeight(500)), textAlign = TextAlign.Center)
        if (ring.kind == RingItem.Kind.TEST) {
            AppText(tr("소리가 들리는지 확인하세요", "Check that you can hear it"), Modifier.padding(top = 10.dp), style = type.bodyS, color = live.ink2, textAlign = TextAlign.Center)
        }
        if (ring.limited) {
            AppText(stringResource(Res.string.app_ring_limited), Modifier.padding(top = 10.dp).widthIn(max = 320.dp), style = type.bodyS, color = live.ink2, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun dateLine(at: Instant): String {
    val d = at.toLocalDateTime(TimeZone.UTC).date
    val ko = listOf("월", "화", "수", "목", "금", "토", "일")[d.dayOfWeek.ordinal] + "요일"
    val en = d.dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() }
    val month = d.month.name.lowercase().replaceFirstChar { it.uppercase() }
    return tr("${d.monthNumber}월 ${d.dayOfMonth}일 $ko", "$en, $month ${d.dayOfMonth}")
}

/** The round 끄기 two thirds down: accent fill, a soft glow of the same colour, the word under it (tap, see the README). */
@Composable
private fun StopCircle() {
    val c = LocalAppColors.current
    val label = tr("끄기", "Stop")
    val circle = 108.dp
    // A light sky has a navy 끄기: its glow stays faint so it reads as light around the button, not a smudge.
    val glow = if (c.accent.luminance() < 0.5f) 0.26f else 0.55f
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(circle).drawBehind {
                val r = size.minDimension / 2f
                drawCircle(Brush.radialGradient(0f to c.accent.copy(alpha = glow), 0.5f to c.accent.copy(alpha = glow * 0.3f), 1f to c.accent.copy(alpha = 0f), center = center, radius = r * 2.1f),
                    r * 2.1f, center)
            }.clip(CircleShape).background(c.accent).clickable(role = Role.Button) {}.clearAndSetSemantics { contentDescription = label; role = Role.Button },
            contentAlignment = Alignment.Center,
        ) {
            val ink = c.onAccent
            Canvas(Modifier.size(30.dp)) {
                val w = size.width
                val s = Stroke(3.5.dp.toPx(), cap = StrokeCap.Round)
                drawLine(ink, Offset(0f, 0f), Offset(w, w), s.width, StrokeCap.Round)
                drawLine(ink, Offset(w, 0f), Offset(0f, w), s.width, StrokeCap.Round)
            }
        }
        AppText(label, Modifier.padding(top = 14.dp), style = LocalAppTypography.current.body.copy(fontSize = 17.sp, fontWeight = FontWeight(650)))
    }
}

/**
 * After 끄기 or 다시 on a group-scope alarm: the sound is off here and the circle counts down the seconds before the group
 * send, with what happens in one line under it.
 */
@Composable
private fun HeldCircle(ring: RingItem, held: DraftPhase.AfterGroup, locked: Boolean, online: Boolean) {
    val c = LocalAppColors.current
    val type = LocalAppTypography.current
    val dismiss = held.action == ActionType.DISMISS
    val s = held.secondsLeft
    val counting = tr("${s}초 뒤 보내요", "Sends in $s s")
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(108.dp).clearAndSetSemantics { contentDescription = counting }, contentAlignment = Alignment.Center) {
            val track = c.dialTrack
            Canvas(Modifier.fillMaxSize()) {
                val r = size.minDimension / 2f - 2.dp.toPx()
                drawCircle(track, r, style = Stroke(1.5.dp.toPx()))
                drawArc(c.accent, -90f, 360f * s / HOLD_SECONDS, false, Offset(center.x - r, center.y - r), Size(r * 2, r * 2), style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
            }
            AppText("$s", style = type.titleXl.copy(fontSize = with(LocalDensity.current) { 40.dp.toSp() }, fontWeight = FontWeight(600)))
        }
        AppText(if (dismiss) tr("껐어요", "Stopped") else tr("${ring.snoozeMinutes}분 뒤 다시 울려요", "Rings again in ${ring.snoozeMinutes} min"),
            Modifier.padding(top = 16.dp).semantics { heading() }, style = type.body.copy(fontSize = 19.sp, fontWeight = FontWeight(650)), textAlign = TextAlign.Center)
        val line = when {
            locked -> tr("${s}초 뒤 설정대로 보내요", "Sends as set in $s s")
            !online -> tr("연결되면 동의한 멤버에게도 보내요. 2분이 지나면 보내지 않아요", "Goes to consenting members once you reconnect, not after 2 min")
            dismiss -> tr("${s}초 뒤 ${ring.groupName}의 동의한 멤버도 꺼져요", "Consenting members of ${ring.groupName} stop too in $s s")
            else -> tr("${s}초 뒤 ${ring.groupName}의 동의한 멤버도 미뤄져요", "Consenting members of ${ring.groupName} snooze too in $s s")
        }
        AppText(line, Modifier.padding(top = 6.dp).widthIn(max = 300.dp).semantics { liveRegion = LiveRegionMode.Polite }, style = type.bodyS.copy(lineHeight = 1.45.em),
            color = LocalLiveColors.current.ink2, textAlign = TextAlign.Center)
    }
}

/** The bottom pill: N분 뒤 다시 between − and +; the snoozes left under it only once one is used. */
@Composable
private fun SnoozeStepper(ring: RingItem, minutes: Int) {
    val c = LocalAppColors.current
    val type = LocalAppTypography.current
    val label = tr("${minutes}분 뒤 다시", "Again in $minutes min")
    val left = ring.snoozesLeft
    val leftText = tr("${left}번 남음", "$left left")
    val a11y = if (left < 3) "$label, $leftText" else label
    val i = SNOOZE_STEPS.indexOf(minutes)
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            Modifier.widthIn(max = 330.dp).fillMaxWidth().heightIn(min = 64.dp).glass(Dimens.backdrop.snooze, PillShape, fill = rememberColor(c.glassStrong)).padding(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Step(plus = false, enabled = i > 0, label = tr("더 짧게", "Shorter"), now = label)
            Box(
                Modifier.weight(1f).heightIn(min = 52.dp).clip(PillShape).clickable(role = Role.Button) {}.clearAndSetSemantics { contentDescription = a11y; role = Role.Button }
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                AppText(label, style = type.body.copy(fontSize = 18.sp, fontWeight = FontWeight(650)), textAlign = TextAlign.Center)
            }
            Step(plus = true, enabled = i in 0 until SNOOZE_STEPS.lastIndex, label = tr("더 길게", "Longer"), now = label)
        }
        if (left < 3) AppText(leftText, Modifier.padding(top = 8.dp), style = type.caption, color = LocalLiveColors.current.ink2)
    }
}

@Composable
private fun Step(plus: Boolean, enabled: Boolean, label: String, now: String) {
    val ink = LocalLiveColors.current.sky.ink
    Box(
        Modifier.size(52.dp).clip(CircleShape).background(ink.copy(alpha = 0.10f)).clickable(enabled = enabled, role = Role.Button) {}
            .clearAndSetSemantics { contentDescription = label; stateDescription = now; role = Role.Button; if (!enabled) disabled() }.alpha(if (enabled) 1f else 0.35f),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(18.dp)) {
            val w = size.width
            drawLine(ink, Offset(0f, w / 2), Offset(w, w / 2), 2.dp.toPx(), StrokeCap.Round)
            if (plus) drawLine(ink, Offset(w / 2, 0f), Offset(w / 2, w), 2.dp.toPx(), StrokeCap.Round)
        }
    }
}

/** The same pill with one action (나만 끄기 / 나만 미루기 while a group send is held). */
@Composable
private fun Pill(text: String) {
    val c = LocalAppColors.current
    Box(
        Modifier.widthIn(max = 330.dp).fillMaxWidth().heightIn(min = 64.dp).glass(Dimens.backdrop.snooze, PillShape, fill = rememberColor(c.glassStrong)).clip(PillShape)
            .clickable(role = Role.Button) {}.padding(horizontal = 20.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        AppText(text, style = LocalAppTypography.current.body.copy(fontSize = 18.sp, fontWeight = FontWeight(650)), textAlign = TextAlign.Center)
    }
}

