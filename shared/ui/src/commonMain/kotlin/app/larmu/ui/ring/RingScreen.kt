package app.larmu.ui.ring

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.MemberActionGate
import app.larmu.shared.domain.WeekdaySet
import app.larmu.ui.components.BadgeTone
import app.larmu.ui.components.ButtonKind
import app.larmu.ui.components.LarmuBadge
import app.larmu.ui.components.LarmuButton
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.format.daysText
import app.larmu.ui.format.rememberTimeFormat
import app.larmu.ui.format.spokenTime
import app.larmu.ui.glass.glass
import app.larmu.ui.glass.rememberColor
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.app_ring_limited
import app.larmu.ui.resources.badge_offline
import app.larmu.ui.resources.badge_personal
import app.larmu.ui.resources.badge_test
import app.larmu.ui.resources.filter_group
import app.larmu.ui.resources.ring_deviceOnly
import app.larmu.ui.resources.ring_dismiss
import app.larmu.ui.resources.ring_dismissAllSub
import app.larmu.ui.resources.ring_generic
import app.larmu.ui.resources.ring_groupNote
import app.larmu.ui.resources.ring_groupOffline
import app.larmu.ui.resources.ring_groupSnzLimit
import app.larmu.ui.resources.ring_offline
import app.larmu.ui.resources.ring_ringing
import app.larmu.ui.resources.ring_snoozeSpent
import app.larmu.ui.resources.ring_snoozeSpentShort
import app.larmu.ui.resources.ring_unlockForMore
import app.larmu.ui.resources.ring_whenOnline
import app.larmu.ui.resources.scope_device
import app.larmu.ui.resources.scope_group
import app.larmu.ui.resources.scope_self
import app.larmu.ui.resources.test_meta
import app.larmu.ui.resources.test_name
import app.larmu.ui.text.resolve
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import app.larmu.ui.theme.LocalReduceMotion
import app.larmu.ui.theme.Numeral
import kotlinx.coroutines.delay
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.stringResource
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** One alarm ringing on this device as the ringing screen shows it (A5, design/final `ring`). */
@Immutable
data class RingItem(
    val occurrenceId: String,
    /** The planned wall time here (a snoozed ring keeps its alarm's time). */
    val time: LocalTime,
    /** Null on the lock screen and before the first unlock: only the generic name is shown (PRD 4 울림 화면 원칙). */
    val title: String?,
    val kind: Kind,
    val groupName: String? = null,
    /** Repeat days for the meta line; null when they are not known here (before the first unlock). */
    val days: WeekdaySet? = null,
    val snoozeMinutes: Int,
    /** Own and remote snoozes so far (of [MemberActionGate.MAX_TOTAL_SNOOZES]). */
    val snoozesUsed: Int,
    val snoozeAllowed: Boolean,
    val dismissScope: ActionScope,
    val snoozeScope: ActionScope,
    /** This ring cycle's start: the orbit and the auto-stop countdown run from it. */
    val startedAt: Instant,
    val ringUntil: Instant,
    /** No exact-alarm permission: the notification is all there is (limited mode). */
    val limited: Boolean = false,
) {
    enum class Kind { PERSONAL, GROUP, TEST }
}

/**
 * 울림 (design/final `ring`·`ring-multi`, PRD 4 울림 화면 원칙): what rings, how long until it stops by itself, the snooze
 * (glass, with what is left) and the large dismiss (cream) each with its scope as set — never changed here — and always the
 * way out: 이 기기만 해제, plus 모두 해제 (이 기기만) when several ring. The first of [rings] is acted on; the others are
 * listed and take its place one by one. [locked]: the generic name only, details after unlock. [online] false: what still
 * works here and what waits for the group. Actions go to the platform; the screen closes when nothing rings any more.
 * [notice]: one line over the buttons for a moment (back does not close it, another alarm is still ringing).
 */
@Composable
fun RingScreen(
    rings: List<RingItem>,
    locked: Boolean,
    online: Boolean,
    onDismiss: (RingItem) -> Unit,
    onSnooze: (RingItem) -> Unit,
    onDismissHere: (RingItem) -> Unit,
    onDismissAllHere: () -> Unit,
    notice: String? = null,
    clock: Clock = Clock.System,
) {
    val ring = rings.firstOrNull() ?: return
    val others = rings.drop(1)
    val type = LocalAppTypography.current
    val live = LocalLiveColors.current
    val big = LocalDensity.current.fontScale >= 1.5f
    var now by remember { mutableStateOf(clock.now()) }
    LaunchedEffect(clock) {
        while (true) {
            now = clock.now()
            delay(1_000)
        }
    }
    val ringing = stringResource(Res.string.ring_ringing)
    val bottom = WindowInsets.navigationBars.asPaddingValues(LocalDensity.current).calculateBottomPadding()
    BoxWithConstraints(Modifier.fillMaxSize().semantics { paneTitle = ringing }) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).windowInsetsPadding(WindowInsets.statusBars)
                .padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = bottom + 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            TopBadges(ring, locked, online)
            RingDial(ring, now, if (big) 184.dp else 292.dp, Modifier.padding(top = if (big) 10.dp else 18.dp), big)
            val name = when {
                ring.kind == RingItem.Kind.TEST -> stringResource(Res.string.test_name)
                locked || ring.title == null -> stringResource(Res.string.ring_generic)
                else -> ring.title
            }
            AppText(name, Modifier.padding(top = 18.dp, bottom = 4.dp).semantics { heading() }, style = type.titleM.copy(fontWeight = FontWeight(600)), textAlign = TextAlign.Center)
            AppText(meta(ring, locked), style = type.bodyS, color = live.ink2, textAlign = TextAlign.Center)
            if (others.isNotEmpty()) Others(others, locked)
            val note = note(ring, locked, online)
            if (!big) note?.let { Note(it, Modifier.padding(top = 12.dp)) }
            Spacer(Modifier.weight(1f))
            Column(Modifier.padding(top = 18.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                notice?.let { Note(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                if (ring.kind != RingItem.Kind.TEST) SnoozeButton(ring, locked, online) { onSnooze(ring) }
                DismissButton(ring, locked, online) { onDismiss(ring) }
                if (ring.kind != RingItem.Kind.TEST) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (others.isNotEmpty()) DismissAllButton(1 + others.size, onDismissAllHere)
                        LarmuButton(stringResource(Res.string.ring_deviceOnly), { onDismissHere(ring) }, kind = ButtonKind.TEXT)
                    }
                }
                val left = (ring.ringUntil - now).coerceAtLeast(kotlin.time.Duration.ZERO).inWholeSeconds
                AppText(LarmuText.ring_autoStop(time = "${left / 60}:${(left % 60).toString().padStart(2, '0')}").resolve(), Modifier.padding(top = 4.dp),
                    style = type.caption, color = live.ink2, textAlign = TextAlign.Center)
            }
            if (big) note?.let { Note(it, Modifier.padding(top = 16.dp)) }
        }
    }
}

/** css `.ring-top`: 울리는 중, then personal · group · test unless locked, and offline. */
@Composable
private fun TopBadges(ring: RingItem, locked: Boolean, online: Boolean) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LarmuBadge(stringResource(Res.string.ring_ringing), tone = BadgeTone.WARN)
        if (!locked) when (ring.kind) {
            RingItem.Kind.GROUP -> LarmuBadge(
                ring.groupName?.takeIf { it.isNotBlank() }?.let { LarmuText.badge_groupOf(name = it).resolve() } ?: stringResource(Res.string.filter_group), // names come with I1
                tone = BadgeTone.GROUP,
            )
            RingItem.Kind.TEST -> LarmuBadge(stringResource(Res.string.badge_test))
            RingItem.Kind.PERSONAL -> LarmuBadge(stringResource(Res.string.badge_personal))
        }
        if (!online) LarmuBadge(stringResource(Res.string.badge_offline), tone = BadgeTone.WARN)
    }
}

/**
 * css `.ring-dial`: the day's track, a halo breathing out, and the sun going once round in the ten minutes before the ring
 * stops by itself (the orbit is that progress, so it never jumps when the screen is reopened); the time stacked inside.
 */
@Composable
private fun RingDial(ring: RingItem, now: Instant, size: Dp, modifier: Modifier, big: Boolean) {
    val c = LocalAppColors.current
    val live = LocalLiveColors.current
    val reduce = LocalReduceMotion.current
    val total = (ring.ringUntil - ring.startedAt).inWholeMilliseconds.coerceAtLeast(1)
    val progress = ((now - ring.startedAt).inWholeMilliseconds.toFloat() / total).coerceIn(0f, 1f)
    val halo = if (reduce) null else rememberInfiniteTransition(label = "halo").animateFloat(0f, 1f, infiniteRepeatable(tween(3_200, easing = LinearEasing), RepeatMode.Restart), label = "halo")
    val format = rememberTimeFormat()
    val parts = format.parts(ring.time)
    val spoken = spokenTime(ring.time)
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val r = this.size.minDimension / 2f * (140f / 146f)
            drawCircle(c.dialTrack, r, style = Stroke(1.dp.toPx()))
            halo?.value?.let { t -> drawCircle(c.arcB.copy(alpha = 0.29f * (1f - t)), r * (1f + 0.18f * t) - 6.dp.toPx(), style = Stroke(1.dp.toPx())) }
            val angle = 2 * PI * progress - PI / 2
            val sun = Offset(center.x + r * cos(angle).toFloat(), center.y + r * sin(angle).toFloat())
            drawCircle(c.arcB.copy(alpha = 0.35f), 9.dp.toPx(), sun)
            drawCircle(live.sky.ink, 5.dp.toPx(), sun)
        }
        // RTL keeps hour above minute (css `[dir=rtl] .ring-time { direction: ltr }`).
        Column(Modifier.clearAndSetSemantics { contentDescription = spoken }, horizontalAlignment = Alignment.CenterHorizontally) {
            val style = LocalAppTypography.current.numeral(Numeral.RING).let { if (big) it.copy(fontSize = 68.sp) else it }.copy(lineHeight = 0.98.em)
            parts.ap?.let { AppText(it, Modifier.padding(bottom = 2.dp), style = LocalAppTypography.current.label.copy(fontWeight = FontWeight(600), letterSpacing = 0.06.em), color = live.ink2) }
            val (h, m) = parts.main.split(':').let { it.first() to it.last() }
            AppText(h.padStart(2, '0'), style = style)
            AppText(m, style = style, color = live.ink2)
        }
    }
}

/** css `.ring-meta`: days · snoozes used, the test's hint, or “unlock for details”. */
@Composable
private fun meta(ring: RingItem, locked: Boolean): String = when {
    ring.kind == RingItem.Kind.TEST -> stringResource(Res.string.test_meta)
    locked || ring.days == null -> stringResource(Res.string.ring_unlockForMore)
    else -> daysText(ring.days) + " · " + LarmuText.ring_snzUsed(n = ring.snoozesUsed).resolve()
}

/** css `.ring-others`: the other alarms ringing now. */
@Composable
private fun Others(others: List<RingItem>, locked: Boolean) {
    val type = LocalAppTypography.current
    val format = rememberTimeFormat()
    val shape = RoundedCornerShape(20.dp)
    Column(Modifier.padding(top = 12.dp).widthIn(max = 340.dp).fillMaxWidth().glass(Dimens.backdrop.glass, shape).padding(horizontal = 14.dp, vertical = 10.dp)) {
        AppText(LarmuText.ring_alsoRinging(n = others.size).resolve(), style = type.caption.copy(fontWeight = FontWeight(600)), color = LocalLiveColors.current.ink2)
        val generic = stringResource(Res.string.ring_generic)
        others.forEach { o ->
            Row(Modifier.padding(top = 4.dp).semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                AppText(format.text(o.time), style = type.titleS.copy(fontWeight = FontWeight(300)))
                AppText(if (locked || o.title == null) generic else o.title, style = type.bodyS)
            }
        }
    }
}

/** css `.ring-note`: a group scope (who it reaches, the remote snooze limit), offline, or limited mode. */
@Composable
private fun note(ring: RingItem, locked: Boolean, online: Boolean): String? {
    if (ring.limited) return stringResource(Res.string.app_ring_limited)
    if (locked) return null
    val group = ring.kind == RingItem.Kind.GROUP && (ring.dismissScope == ActionScope.CONSENTED_GROUP || ring.snoozeScope == ActionScope.CONSENTED_GROUP)
    if (group) {
        val first = stringResource(if (online) Res.string.ring_groupNote else Res.string.ring_groupOffline)
        return if (ring.snoozeScope == ActionScope.CONSENTED_GROUP) first + " " + stringResource(Res.string.ring_groupSnzLimit) else first
    }
    return if (!online) stringResource(Res.string.ring_offline) else null
}

@Composable
private fun Note(text: String, modifier: Modifier) {
    AppText(text, modifier.widthIn(max = 340.dp).glass(Dimens.backdrop.glass, RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 8.dp),
        style = LocalAppTypography.current.caption.copy(lineHeight = 1.5.em), color = LocalLiveColors.current.ink2, textAlign = TextAlign.Center)
}

@Composable
private fun scopeText(scope: ActionScope, online: Boolean): String {
    val label = stringResource(if (scope == ActionScope.CONSENTED_GROUP) Res.string.scope_group else Res.string.scope_self)
    return if (scope == ActionScope.CONSENTED_GROUP && !online) label + " · " + stringResource(Res.string.ring_whenOnline) else label
}

/** css `.rbtn-snooze`: glass, 스누즈 {min}분 and “{scope} · 남은 {n}회” with a dot per snooze; spent = disabled. */
@Composable
private fun SnoozeButton(ring: RingItem, locked: Boolean, online: Boolean, onClick: () -> Unit) {
    val c = LocalAppColors.current
    val type = LocalAppTypography.current
    val left = (MemberActionGate.MAX_TOTAL_SNOOZES - ring.snoozesUsed).coerceAtLeast(0)
    val can = ring.snoozeAllowed && left > 0
    val scope = if (locked) "" else scopeText(ring.snoozeScope, online)
    val label = when {
        left == 0 -> stringResource(Res.string.ring_snoozeSpent)
        scope.isEmpty() -> LarmuText.ring_snoozeA11yLocked(min = ring.snoozeMinutes, n = left).resolve() // A5 review L1: no ", ,"
        else -> LarmuText.ring_snoozeA11y(min = ring.snoozeMinutes, scope = scope, n = left).resolve()
    }
    val shape = RoundedCornerShape(40.dp)
    Column(
        Modifier.fillMaxWidth().heightIn(min = 76.dp).glass(Dimens.backdrop.snooze, shape, fill = rememberColor(c.glassStrong)).clip(shape)
            .clickable(enabled = can, role = Role.Button, onClick = onClick)
            .clearAndSetSemantics { contentDescription = label; role = Role.Button; if (!can) disabled() }
            .alpha(if (can) 1f else 0.5f)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        AppText(if (left > 0) LarmuText.ring_snooze(min = ring.snoozeMinutes).resolve() else stringResource(Res.string.ring_snoozeSpentShort),
            style = type.body.copy(fontSize = 20.sp, fontWeight = FontWeight(650), letterSpacing = (-0.01).em))
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppText((if (scope.isEmpty()) "" else "$scope · ") + LarmuText.ring_left(n = left).resolve(), style = type.caption.copy(fontWeight = FontWeight(500)), color = LocalLiveColors.current.ink2)
            Row(Modifier.padding(start = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                repeat(MemberActionGate.MAX_TOTAL_SNOOZES) { i ->
                    Box(Modifier.size(6.dp).background(c.ink2.copy(alpha = if (i < ring.snoozesUsed) 0.28f else 0.9f), CircleShape))
                }
            }
        }
    }
}

/** css `.rbtn-dismiss`: the large cream button, 해제 and its scope (the test: this device only). */
@Composable
private fun DismissButton(ring: RingItem, locked: Boolean, online: Boolean, onClick: () -> Unit) {
    val c = LocalAppColors.current
    val type = LocalAppTypography.current
    val scope = when {
        ring.kind == RingItem.Kind.TEST -> stringResource(Res.string.scope_device)
        locked -> null
        else -> scopeText(ring.dismissScope, online)
    }
    val dismiss = stringResource(Res.string.ring_dismiss)
    val shape = RoundedCornerShape(40.dp)
    Column(
        Modifier.fillMaxWidth().heightIn(min = 100.dp).clip(shape).background(c.dismiss).clickable(role = Role.Button, onClick = onClick)
            .clearAndSetSemantics { contentDescription = if (scope != null) "$dismiss, $scope" else dismiss; role = Role.Button }
            .padding(horizontal = 20.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        val l1 = with(LocalDensity.current) { if (26.sp.toDp() > 40.dp) 40.dp.toSp() else 26.sp }
        AppText(dismiss, style = type.body.copy(fontSize = l1, fontWeight = FontWeight(650), letterSpacing = (-0.01).em), color = rememberColor(c.onDismiss))
        scope?.let { AppText(it, style = type.caption.copy(fontWeight = FontWeight(500)), color = rememberColor(c.onDismiss2)) }
    }
}

/** css `.ring-all`: every ring here ends on this device only, nothing goes to a group. */
@Composable
private fun DismissAllButton(n: Int, onClick: () -> Unit) {
    val type = LocalAppTypography.current
    val shape = RoundedCornerShape(28.dp)
    Column(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).glass(Dimens.backdrop.button, shape).clip(shape).clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {}.padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        AppText(LarmuText.ring_dismissAll(n = n).resolve(), style = type.bodyS.copy(fontWeight = FontWeight(600)), textAlign = TextAlign.Center)
        AppText(stringResource(Res.string.ring_dismissAllSub), style = type.caption.copy(fontSize = 11.sp, fontWeight = FontWeight(500)), color = LocalLiveColors.current.ink2)
    }
}
