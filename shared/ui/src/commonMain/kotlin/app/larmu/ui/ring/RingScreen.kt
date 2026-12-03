package app.larmu.ui.ring

import androidx.compose.foundation.Canvas
import app.larmu.ui.resources.app_ring_justMeStop
import app.larmu.ui.resources.app_ring_justMeSnooze
import app.larmu.ui.resources.app_ring_justMe
import app.larmu.ui.resources.app_ring_heldStopped
import app.larmu.ui.resources.app_ring_heldOffline
import app.larmu.ui.resources.app_ring_heldOfflineAsSet
import app.larmu.ui.components.LarmuButton
import app.larmu.ui.components.ButtonKind
import app.larmu.shared.domain.ActionType
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.MemberActionGate
import app.larmu.ui.components.PillShape
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.format.longDateText
import app.larmu.ui.format.rememberTimeFormat
import app.larmu.ui.format.spokenTime
import app.larmu.ui.glass.glass
import app.larmu.ui.glass.rememberColor
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.app_ring_limited
import app.larmu.ui.resources.app_ring_longer
import app.larmu.ui.resources.app_ring_noMore
import app.larmu.ui.resources.app_ring_shorter
import app.larmu.ui.resources.app_ring_stop
import app.larmu.ui.resources.ring_generic
import app.larmu.ui.resources.ring_ringing
import app.larmu.ui.resources.test_name
import app.larmu.ui.text.resolve
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import kotlinx.coroutines.delay
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.minutes

/** One alarm ringing on this device as the ringing screen shows it (design/ring-ux D). */
@Immutable
data class RingItem(
    val occurrenceId: String,
    /** The planned wall time here (a snoozed ring keeps its alarm's time). */
    val time: LocalTime,
    /** Null on the lock screen and before the first unlock: only the generic name is shown (PRD 4 울림 화면 원칙). */
    val title: String?,
    val kind: Kind,
    val groupName: String? = null,
    /** This alarm's snooze length as set (5, 10 or 15): where the snooze starts. */
    val snoozeMinutes: Int,
    /** Own and remote snoozes so far (of [MemberActionGate.MAX_TOTAL_SNOOZES]). */
    val snoozesUsed: Int,
    val snoozeAllowed: Boolean,
    val dismissScope: ActionScope,
    val snoozeScope: ActionScope,
    /** This ring cycle's start and when it stops by itself (read by TalkBack on the time). */
    val startedAt: Instant,
    val ringUntil: Instant,
    /** No exact-alarm permission: the notification is all there is (limited mode). */
    val limited: Boolean = false,
    /** The planned date here, under the time; none, no date line. */
    val date: LocalDate? = null,
    /** When the occurrence closes (planned + 60 min): a snooze must end before it. None, no limit known. */
    val expiresAt: Instant? = null,
) {
    enum class Kind { PERSONAL, GROUP, TEST }

    val snoozesLeft: Int get() = (MemberActionGate.MAX_TOTAL_SNOOZES - snoozesUsed).coerceAtLeast(0)
    val canSnooze: Boolean get() = kind != Kind.TEST && snoozeAllowed && snoozesLeft > 0
}

/**
 * A group action just taken here (PRD 4·6.4 개정 10): the sound is off, the send waits until [until] for 나만. [type] and
 * [minutes] say what was done, [online] whether it can go now.
 */
@Immutable
data class RingHold(val ring: RingItem, val type: ActionType, val minutes: Int, val until: Instant, val online: Boolean)

/**
 * 울림 (design/ring-ux D, user decision 2026-12-02): the name small, the time in one heavy line, the date, on this hour's sky
 * softened as if blurred; a round 끄기 two thirds down; at the bottom one pill, N분 뒤 다시 (with −/+ when [snoozeSteps] is
 * given); the snoozes left under it only once one is used, 더 미룰 수 없어요 in its place when none is left. Nothing about
 * scope here: a group send is dealt with after the tap. Several ringing show one at a time with 이어서 {time} {name} on top
 * and the next takes its place. [locked]: the generic name and no group name. 울리는 중 is the window title for TalkBack
 * only, the auto-stop is read on the time (never every second). [notice]: one line over the pill for a moment. [held]: a
 * group action just taken — alone it takes the screen (the circle counts the seconds, the pill is 나만 끄기 / 나만 미루기,
 * [onJustMe]); with another still ringing it is a band over that one.
 */
@Composable
fun RingScreen(
    rings: List<RingItem>,
    locked: Boolean,
    onDismiss: (RingItem) -> Unit,
    onSnooze: (RingItem, Int) -> Unit,
    notice: String? = null,
    snoozeSteps: List<Int>? = null,
    onSnoozeMinutes: (RingItem, Int) -> Unit = { _, _ -> },
    held: RingHold? = null,
    onJustMe: () -> Unit = {},
    clock: Clock = Clock.System,
) {
    var now by remember { mutableStateOf(clock.now()) }
    LaunchedEffect(clock) {
        while (true) {
            now = clock.now()
            delay(1_000)
        }
    }
    val ring = rings.firstOrNull() ?: run {
        if (held != null) HeldScreen(held, locked, now, onJustMe)
        return
    }
    val next = rings.getOrNull(1)
    // This snooze only (PRD 3.1 개정 10): starts at the alarm's length each cycle, the setting is not changed. Only lengths
    // that end before the occurrence closes are offered; the choice steps down when time runs short.
    val fits = snoozeSteps?.filter { m -> ring.expiresAt == null || now + m.minutes < ring.expiresAt }
    var chosen by remember(ring.occurrenceId, ring.startedAt) { mutableStateOf(ring.snoozeMinutes) }
    val minutes = when {
        fits == null -> chosen
        chosen in fits -> chosen
        else -> fits.lastOrNull { it <= chosen } ?: fits.firstOrNull() ?: chosen
    }
    val canSnooze = ring.canSnooze && fits?.isEmpty() != true
    LaunchedEffect(ring.occurrenceId, minutes) { onSnoozeMinutes(ring, minutes) }
    val ringing = stringResource(Res.string.ring_ringing)
    val density = LocalDensity.current
    val bottom = WindowInsets.navigationBars.asPaddingValues(density).calculateBottomPadding()
    Box(Modifier.fillMaxSize().semantics { paneTitle = ringing }) {
        Spacer(Modifier.fillMaxSize().softSky())
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // A short window (the desktop's ring window on 1366×768 at 150 %, M10 review 2-3): the gaps shrink so 끄기 and the
            // pill stay in view without scrolling.
            val short = maxHeight < SHORT_BELOW
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).windowInsetsPadding(WindowInsets.statusBars)
                    .padding(start = 24.dp, end = 24.dp, top = if (short) 8.dp else 20.dp, bottom = bottom + if (short) 12.dp else 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (next != null || held != null) {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        held?.let { HeldBand(it, locked, now, onJustMe) }
                        next?.let { UpNext(it, locked) }
                    }
                    Spacer(Modifier.height(if (short) 12.dp else 28.dp))
                } else {
                    Spacer(Modifier.height(if (short) 12.dp else 56.dp))
                }
                TimeBlock(ring, locked, now)
                Spacer(Modifier.weight(1f).heightIn(min = if (short) 12.dp else 32.dp))
                StopCircle { onDismiss(ring) }
                Spacer(Modifier.weight(0.5f).heightIn(min = if (short) 8.dp else 24.dp))
                notice?.let { Note(it) }
                when {
                    ring.kind == RingItem.Kind.TEST -> Spacer(Modifier.height(64.dp))
                    canSnooze -> SnoozePill(ring, minutes, fits, onChange = { chosen = it }) { onSnooze(ring, minutes) }
                    else -> AppText(stringResource(Res.string.app_ring_noMore), Modifier.heightIn(min = 64.dp).padding(top = 20.dp),
                        style = LocalAppTypography.current.body.copy(fontWeight = FontWeight(500)), color = LocalLiveColors.current.ink2, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

/** Whole seconds left of a hold (the screen counts 5). */
private fun RingHold.secondsLeft(now: Instant): Int = (((until - now).inWholeMilliseconds + 999) / 1000).toInt().coerceIn(0, HOLD_SECONDS)

private const val HOLD_SECONDS = 5

/**
 * What a held action reaches, in one line. Offline always the 2-minute rule (“as set” when locked: no group before unlock);
 * locked, “as set”; the group by name when it is known, else consenting members without one.
 */
@Composable
private fun heldLine(held: RingHold, locked: Boolean, s: Int): String {
    val group = held.ring.groupName?.takeIf { it.isNotBlank() }
    val dismiss = held.type == ActionType.DISMISS
    return when {
        !held.online -> stringResource(if (locked) Res.string.app_ring_heldOfflineAsSet else Res.string.app_ring_heldOffline)
        locked -> LarmuText.app_ring_heldAsSet(s = s).resolve()
        group == null -> if (dismiss) LarmuText.app_ring_heldStopNoName(s = s).resolve() else LarmuText.app_ring_heldSnoozeNoName(s = s).resolve()
        dismiss -> LarmuText.app_ring_heldStop(s = s, group = group).resolve()
        else -> LarmuText.app_ring_heldSnooze(s = s, group = group).resolve()
    }
}

/**
 * A group action held with nothing else ringing: the same time block, the circle counting the seconds down, what was done and
 * what it reaches, and the pill as 나만 끄기 / 나만 미루기.
 */
@Composable
private fun HeldScreen(held: RingHold, locked: Boolean, now: Instant, onJustMe: () -> Unit) {
    val type = LocalAppTypography.current
    val c = LocalAppColors.current
    val s = held.secondsLeft(now)
    val title = if (held.type == ActionType.DISMISS) stringResource(Res.string.app_ring_heldStopped) else LarmuText.app_ring_heldSnoozed(min = held.minutes).resolve()
    val bottom = WindowInsets.navigationBars.asPaddingValues(LocalDensity.current).calculateBottomPadding()
    // The new pane title is what TalkBack says once on entry; the seconds below are read on focus only (no live region).
    Box(Modifier.fillMaxSize().semantics { paneTitle = title }) {
        Spacer(Modifier.fillMaxSize().softSky())
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val short = maxHeight < SHORT_BELOW
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).windowInsetsPadding(WindowInsets.statusBars)
                    .padding(start = 24.dp, end = 24.dp, top = if (short) 8.dp else 20.dp, bottom = bottom + if (short) 12.dp else 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(if (short) 12.dp else 56.dp))
                TimeBlock(held.ring, locked, now, autoStop = false)
                Spacer(Modifier.weight(1f).heightIn(min = if (short) 12.dp else 32.dp))
                val counting = LarmuText.app_ring_sendsIn(s = s).resolve()
                Box(Modifier.size(STOP).clearAndSetSemantics { contentDescription = counting }, contentAlignment = Alignment.Center) {
                    val track = c.dialTrack
                    val accent = c.accent
                    Canvas(Modifier.fillMaxSize()) {
                        val r = size.minDimension / 2f - 2.dp.toPx()
                        drawCircle(track, r, style = Stroke(1.5.dp.toPx()))
                        drawArc(accent, -90f, 360f * s / HOLD_SECONDS, false, Offset(center.x - r, center.y - r), Size(r * 2, r * 2),
                            style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
                    }
                    AppText("$s", style = type.titleXl.copy(fontSize = with(LocalDensity.current) { 40.dp.toSp() }, fontWeight = FontWeight(600)))
                }
                AppText(title, Modifier.padding(top = 16.dp).semantics { heading() }, style = type.body.copy(fontSize = 19.sp, fontWeight = FontWeight(650)), textAlign = TextAlign.Center)
                AppText(heldLine(held, locked, s), Modifier.padding(top = 6.dp).widthIn(max = 300.dp),
                    style = type.bodyS.copy(lineHeight = 1.45.em), color = LocalLiveColors.current.ink2, textAlign = TextAlign.Center)
                Spacer(Modifier.weight(0.5f).heightIn(min = 24.dp))
                val label = stringResource(if (held.type == ActionType.DISMISS) Res.string.app_ring_justMeStop else Res.string.app_ring_justMeSnooze)
                Box(
                    Modifier.widthIn(max = 330.dp).fillMaxWidth().heightIn(min = 64.dp).glass(Dimens.backdrop.snooze, PillShape, fill = rememberColor(c.glassStrong)).clip(PillShape)
                        .clickable(role = Role.Button, onClick = onJustMe).padding(horizontal = 20.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val size = with(LocalDensity.current) { if (18.sp.toDp() > 24.dp) 24.dp.toSp() else 18.sp }
                    AppText(label, style = type.body.copy(fontSize = size, fontWeight = FontWeight(650)), textAlign = TextAlign.Center)
                }
            }
        }
    }
}

/** A group action held while another rings: one band over that ring, what was done and 나만. */
@Composable
private fun HeldBand(held: RingHold, locked: Boolean, now: Instant, onJustMe: () -> Unit) {
    val type = LocalAppTypography.current
    val s = held.secondsLeft(now)
    val name = if (locked || held.ring.title == null) stringResource(Res.string.ring_generic) else held.ring.title
    val what = if (held.type == ActionType.DISMISS) LarmuText.app_ring_heldBannerStop(name = name).resolve() else LarmuText.app_ring_heldBannerSnooze(name = name).resolve()
    Row(
        Modifier.widthIn(max = 360.dp).fillMaxWidth().glass(Dimens.backdrop.glass, RoundedCornerShape(22.dp)).padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Said once when it appears (what was done does not change); the line with the seconds is its own node, read on focus
        // only — merged with the live one it would be read again every second.
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            AppText(what, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = type.bodyS.copy(fontWeight = FontWeight(600)))
            AppText(heldLine(held, locked, s), style = type.caption, color = LocalLiveColors.current.ink2)
        }
        LarmuButton(stringResource(Res.string.app_ring_justMe), onJustMe, kind = ButtonKind.GLASS)
    }
}

/**
 * This hour's sky (tokens s1–s4 and glow) as if blurred: the same vertical gradient with three wide, soft colour pools and no
 * stars, so the time and the buttons sit on a calm field. Gradients only: the same on devices without blur.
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

/** [a] tinted towards [b] by [b]'s alpha, opaque. */
private fun mix(a: Color, b: Color): Color {
    val t = b.alpha
    return Color(a.red + (b.red - a.red) * t, a.green + (b.green - a.green) * t, a.blue + (b.blue - a.blue) * t, 1f)
}

/** The next one that rings once this one is off: its time and name (the generic name when locked). */
@Composable
private fun UpNext(next: RingItem, locked: Boolean) {
    val name = if (locked || next.title == null) stringResource(Res.string.ring_generic) else next.title
    AppText(LarmuText.app_ring_upNext(time = rememberTimeFormat().text(next.time), name = name).resolve(), Modifier.widthIn(max = 330.dp),
        style = LocalAppTypography.current.bodyS.copy(fontWeight = FontWeight(600)), color = LocalLiveColors.current.ink2, textAlign = TextAlign.Center)
}

/**
 * The name small (the group's name under it when unlocked), the time in one heavy line in its own size in dp (200 % text
 * does not push it off: the words around it grow), the date, and the limited-mode line. TalkBack reads the time and, as its
 * state, the whole minutes before the ring stops by itself.
 */
@Composable
private fun TimeBlock(ring: RingItem, locked: Boolean, now: Instant, autoStop: Boolean = true) {
    val type = LocalAppTypography.current
    val live = LocalLiveColors.current
    val density = LocalDensity.current
    val name = when {
        ring.kind == RingItem.Kind.TEST -> stringResource(Res.string.test_name)
        locked || ring.title == null -> stringResource(Res.string.ring_generic)
        else -> ring.title
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        AppText(name, Modifier.widthIn(max = 330.dp).semantics { heading() }, style = type.body.copy(fontSize = 17.sp, fontWeight = FontWeight(600)), textAlign = TextAlign.Center)
        if (!locked && ring.kind == RingItem.Kind.GROUP) ring.groupName?.let {
            AppText(it, Modifier.widthIn(max = 330.dp), style = type.bodyS.copy(fontWeight = FontWeight(500)), color = live.ink2, textAlign = TextAlign.Center)
        }
        val parts = rememberTimeFormat().parts(ring.time)
        val spoken = spokenTime(ring.time)
        val minutesLeft = ((ring.ringUntil - now).inWholeSeconds.coerceAtLeast(0) + 59) / 60
        val stopsIn = LarmuText.ring_autoStop(time = LarmuText.common_min(n = minutesLeft.toInt())).resolve()
        val big = with(density) { 96.dp.toSp() }
        val small = with(density) { 26.dp.toSp() }
        // Once the ring is over (a held action) there is no auto-stop to read.
        Row(Modifier.padding(top = 2.dp).clearAndSetSemantics { contentDescription = spoken; if (autoStop) stateDescription = stopsIn }, verticalAlignment = Alignment.Bottom) {
            val ap: @Composable () -> Unit = {
                parts.ap?.let { AppText(it, Modifier.padding(start = 6.dp, end = 6.dp, bottom = 19.dp), style = type.titleS.copy(fontSize = small, fontWeight = FontWeight(650))) }
            }
            if (parts.apFirst) ap()
            AppText(parts.main, style = type.titleXl.copy(fontSize = big, fontWeight = FontWeight(700), letterSpacing = (-0.035).em, lineHeight = 1.05.em), maxLines = 1)
            if (!parts.apFirst) ap()
        }
        ring.date?.let { AppText(longDateText(it), style = type.body.copy(fontSize = 17.sp, fontWeight = FontWeight(500)), textAlign = TextAlign.Center) }
        if (ring.limited) {
            AppText(stringResource(Res.string.app_ring_limited), Modifier.padding(top = 10.dp).widthIn(max = 320.dp), style = type.bodyS, color = live.ink2, textAlign = TextAlign.Center)
        }
    }
}

/** The round 끄기: accent fill and a soft glow of the same colour (faint on a light sky), the word under it. A tap stops it. */
@Composable
private fun StopCircle(onClick: () -> Unit) {
    val c = LocalAppColors.current
    val label = stringResource(Res.string.app_ring_stop)
    val glow = if (c.accent.luminance() < 0.5f) 0.26f else 0.55f
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(STOP).drawBehind {
                val r = size.minDimension / 2f * 2.1f
                drawCircle(Brush.radialGradient(0f to c.accent.copy(alpha = glow), 0.5f to c.accent.copy(alpha = glow * 0.3f), 1f to c.accent.copy(alpha = 0f),
                    center = center, radius = r), r, center)
            }.clip(CircleShape).background(c.accent).clickable(role = Role.Button, onClick = onClick)
                .clearAndSetSemantics { contentDescription = label; role = Role.Button; onClick(label) { onClick(); true } },
            contentAlignment = Alignment.Center,
        ) {
            val ink = c.onAccent
            Canvas(Modifier.size(30.dp)) {
                val w = size.width
                val stroke = 3.5.dp.toPx()
                drawLine(ink, Offset(0f, 0f), Offset(w, w), stroke, StrokeCap.Round)
                drawLine(ink, Offset(w, 0f), Offset(0f, w), stroke, StrokeCap.Round)
            }
        }
        AppText(label, Modifier.padding(top = 14.dp).semantics { hideFromAccessibility() }, style = LocalAppTypography.current.body.copy(fontSize = 17.sp, fontWeight = FontWeight(650)))
    }
}

/**
 * The bottom pill: N분 뒤 다시, between − and + when [steps] are given (this snooze only), the snoozes left under it once
 * one is used. Its words keep to 24 dp so 200 % text stays on one line between the steppers.
 */
@Composable
private fun SnoozePill(ring: RingItem, minutes: Int, steps: List<Int>?, onChange: (Int) -> Unit, onClick: () -> Unit) {
    val c = LocalAppColors.current
    val type = LocalAppTypography.current
    val density = LocalDensity.current
    val label = LarmuText.app_ring_again(min = minutes).resolve()
    val left = ring.snoozesLeft
    val used = left < MemberActionGate.MAX_TOTAL_SNOOZES
    val a11y = if (used) LarmuText.app_ring_againA11y(min = minutes, n = left).resolve() else label
    val size = with(density) { if (18.sp.toDp() > 24.dp) 24.dp.toSp() else 18.sp }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            Modifier.widthIn(max = 330.dp).fillMaxWidth().heightIn(min = 64.dp).glass(Dimens.backdrop.snooze, PillShape, fill = rememberColor(c.glassStrong)).padding(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val i = steps?.indexOf(minutes) ?: -1
            if (steps != null) Step(plus = false, enabled = i > 0, now = label) { onChange(steps[i - 1]) }
            Box(
                Modifier.weight(1f).heightIn(min = 52.dp).clip(PillShape).clickable(role = Role.Button, onClick = onClick)
                    .clearAndSetSemantics { contentDescription = a11y; role = Role.Button; onClick(label) { onClick(); true } }.padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                AppText(label, style = type.body.copy(fontSize = size, fontWeight = FontWeight(650)), textAlign = TextAlign.Center)
            }
            if (steps != null) Step(plus = true, enabled = i in 0 until steps.lastIndex, now = label) { onChange(steps[i + 1]) }
        }
        if (used) AppText(LarmuText.app_ring_left(n = left).resolve(), Modifier.padding(top = 8.dp).semantics { hideFromAccessibility() }, style = type.caption, color = LocalLiveColors.current.ink2)
    }
}

/** − or + beside the snooze words: a faint disc of the ink colour; at either end disabled. */
@Composable
private fun Step(plus: Boolean, enabled: Boolean, now: String, onClick: () -> Unit) {
    val ink = LocalLiveColors.current.sky.ink
    val label = stringResource(if (plus) Res.string.app_ring_longer else Res.string.app_ring_shorter)
    Box(
        Modifier.size(52.dp).clip(CircleShape).background(ink.copy(alpha = 0.10f)).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = label; stateDescription = now; role = Role.Button
                if (enabled) onClick(label) { onClick(); true } else disabled()
            }.alpha(if (enabled) 1f else 0.35f),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(18.dp)) {
            val w = size.width
            drawLine(ink, Offset(0f, w / 2), Offset(w, w / 2), 2.dp.toPx(), StrokeCap.Round)
            if (plus) drawLine(ink, Offset(w / 2, 0f), Offset(w / 2, w), 2.dp.toPx(), StrokeCap.Round)
        }
    }
}

/** A notice over the pill for a moment (back blocked, which one still rings). */
@Composable
private fun Note(text: String) {
    AppText(text, Modifier.padding(bottom = 12.dp).widthIn(max = 330.dp).glass(Dimens.backdrop.glass, RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 8.dp)
        .semantics { liveRegion = LiveRegionMode.Polite },
        style = LocalAppTypography.current.caption.copy(lineHeight = 1.5.em), color = LocalLiveColors.current.ink2, textAlign = TextAlign.Center)
}

private val STOP: Dp = 108.dp

/** Below this height the ringing screen's gaps shrink (the desktop's ring window on a small screen). */
private val SHORT_BELOW: Dp = 560.dp
