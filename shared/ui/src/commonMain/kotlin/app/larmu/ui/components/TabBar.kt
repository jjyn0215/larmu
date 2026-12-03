package app.larmu.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.larmu.ui.glass.glass
import app.larmu.ui.glass.rememberColor
import app.larmu.ui.glass.toShadow
import app.larmu.ui.icons.Icon
import app.larmu.ui.icons.LarmuIcon
import app.larmu.ui.nav.TabPreview
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalReduceMotion
import app.larmu.ui.theme.LocalSky
import app.larmu.ui.theme.Motion
import kotlin.math.roundToInt

data class TabItem(val icon: LarmuIcon, val label: String)

/**
 * Floating glass pill tab bar (ANDROID-CONVENTIONS 5, css `.tabbar`): above the gesture/3-button navigation bar plus
 * 10dp, a sliding indicator (tab spring + squash), 56dp tabs with icon and label (`Role.Tab`, selected state). Shown on tab
 * roots only: it is part of their screen, so it comes and goes with that screen on the screen change's own fades
 * ([Motion.screenFadeIn] / [Motion.screenFadeOut]; 2026-12-01 사용자 결정 — it used to slide 28 dp on a clock of its own).
 * [fab] (every tab root, 2026-11-29) sits at its end and follows the same rule. The pill keeps the FAB's place (68 dp and the
 * 10 dp gap), so its width never changes.
 *
 * [arriving]: it comes in with a back gesture's commit — the bar of the screen under, there as the one above fades (design: it
 * is part of that screen's preview). It is in place at once and shows by how far that screen has gone ([arriving], 0..1, read
 * while drawing) instead of coming in on a clock of its own (S24+ 2026-12-01: the bottom stayed empty after the screen had landed).
 * [preview]: a back gesture between tab roots — the indicator goes with it.
 */
@Composable
fun BoxScope.FloatingTabBar(
    visible: Boolean,
    tabs: List<TabItem>,
    selected: Int,
    onSelect: (Int) -> Unit,
    arriving: (() -> Float)? = null,
    preview: TabPreview? = null,
    fab: (@Composable BoxScope.() -> Unit)? = null,
) {
    val reduce = LocalReduceMotion.current
    // How it comes in is decided when it does (the commit is over while an entrance of its own would still run).
    val withBack = remember(visible) { visible && arriving != null }
    val shown = Modifier.arriving(arriving)
    val enter = if (withBack) EnterTransition.None else Motion.screenFadeIn(reduce)
    val exit = Motion.screenFadeOut(reduce)
    val fade = rememberShown(visible, atOnce = withBack)
    val pill = rememberShown(visible, atOnce = withBack)
    AnimatedVisibility(fade, Modifier.align(Alignment.BottomCenter).fillMaxWidth().then(shown), enter = enter, exit = exit) {
        BottomFade(Modifier)
    }
    // At the bottom of the fade, not at its top (emulator 2026-10-29: the bar floated ~70dp up with the inset).
    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = navigationBottom() + 10.dp)) {
        AnimatedVisibility(pill, Modifier.fillMaxWidth().align(Alignment.Center).then(shown), enter = enter, exit = exit) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TabPill(tabs, selected, onSelect, preview, Modifier.weight(1f))
                if (fab != null) Spacer(Modifier.width(FAB_PLACE))
            }
        }
        fab?.invoke(this)
    }
}

/**
 * What comes in with a back gesture's commit outside the screens (the tab bar, the FAB): in place, showing by how far the
 * screen above has gone ([by]; null: it is simply there). Read while drawing — the commit's own frames, no clock of its own.
 */
private fun Modifier.arriving(by: (() -> Float)?): Modifier = if (by == null) this else graphicsLayer { alpha = by().coerceIn(0f, 1f) }

/**
 * [visible] as a transition state. [atOnce] (it comes in by `arriving`): in place now, whatever was left of its own fade —
 * also when it was still on its way out (a change undone at once, played backwards by the host: review 2026-12-01). Turned
 * back mid-fade, a visibility springs from where it was on a clock of its own (dipping first) and trailed its screen.
 */
@Composable
private fun rememberShown(visible: Boolean, atOnce: Boolean): MutableTransitionState<Boolean> {
    val held = remember { arrayOf(MutableTransitionState(visible)) }
    if (atOnce && visible && !(held[0].isIdle && held[0].currentState)) held[0] = MutableTransitionState(true)
    held[0].targetState = visible
    return held[0]
}

/** The FAB's size. */
private val FAB_SIZE = 68.dp

/** The FAB and the gap before it, kept at the pill's end. */
private val FAB_PLACE = FAB_SIZE + 10.dp

@Composable
private fun navigationBottom() = WindowInsets.navigationBars.asPaddingValues(LocalDensity.current).calculateBottomPadding()

/** css `.tabbar::before`: the sky's bottom colour rising behind the bar so content scrolling under it stays readable. */
@Composable
private fun BottomFade(modifier: Modifier) {
    val sky = LocalSky.current.colors
    Box(
        modifier.fillMaxWidth().height(150.dp + navigationBottom()).drawBehind {
            val s4 = sky.value.s4
            drawRect(Brush.verticalGradient(0f to s4.copy(alpha = 0f), 0.62f to s4.copy(alpha = 0.88f), 1f to s4.copy(alpha = 0.88f)))
        },
    )
}

@Composable
private fun TabPill(tabs: List<TabItem>, selected: Int, onSelect: (Int) -> Unit, preview: TabPreview?, modifier: Modifier) {
    val c = LocalAppColors.current
    val reduce = LocalReduceMotion.current
    val type = LocalAppTypography.current
    val density = LocalDensity.current
    // The indicator: on the tab spring to the selected tab; while a back gesture between tab roots drags, with the finger
    // towards the tab it leads to (the screens' own share of the way), then on the spring from there — to that tab if it
    // commits, back if not (S24+ 2026-12-01: it stood still through the gesture). Read while placing.
    val at = remember { Animatable(selected.toFloat()) }
    LaunchedEffect(selected, preview, reduce) {
        when {
            preview != null && !reduce -> snapshotFlow { preview.fraction() }.collect { f -> at.snapTo(selected + (preview.toward - selected) * f.coerceIn(0f, 1f)) }
            reduce -> at.snapTo(selected.toFloat())
            else -> at.animateTo(selected.toFloat(), Motion.spring(Motion.springs.tab))
        }
    }
    // The indicator squashes as it lands on another tab (motion.js: scale 1.14 × .9 at 35 %, 440 ms) — not as the bar comes
    // in with its screen (2026-12-01: nothing moves on its own as a screen comes in).
    val squash = remember { Animatable(1f) }
    val landed = remember { intArrayOf(selected) }
    LaunchedEffect(selected) {
        if (landed[0] == selected) return@LaunchedEffect
        landed[0] = selected
        if (!reduce) { squash.snapTo(0f); squash.animateTo(1f, tween(440)) }
    }
    // Its own tokens, not the segmented control's (2026-12-03 실기기: light seg-on is white on the white bar, so the selected
    // tab did not show): a light accent tint under the selected tab and a weaker ink on the others (check-tokens: AA on the bar).
    // All four (bar, tab-on, both inks) are the theme's, not the sky's animated ink (review M1): a theme change turns them in
    // the same frame, so the selected label never sits on the new tab-on in the old ink (DAWN→DAY: light ink on a light pill).
    val onInk = rememberColor(c.ink)
    val offInk = rememberColor(c.tabInk)
    val labelSize = with(density) { if (12.sp.toDp() > 17.dp) 17.dp.toSp() else 12.sp } // min(.75rem, 17px)
    Layout(
        content = {
            Box(
                Modifier.graphicsLayer {
                    val t = squash.value
                    val k = if (t < 0.35f) t / 0.35f else (1f - t) / 0.65f
                    scaleX = 1f + 0.14f * k; scaleY = 1f - 0.1f * k
                }.background(c.tabOn, PillShape),
            )
            tabs.forEachIndexed { i, tab ->
                val on = i == selected
                Column(
                    Modifier.clip(PillShape).selectable(selected = on, role = Role.Tab) { onSelect(i) }.padding(horizontal = 2.dp, vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                ) {
                    val ink = if (on) onInk else offInk
                    Icon(tab.icon, contentDescription = null, size = 22.dp, tint = ink)
                    AppText(tab.label, style = type.label.copy(fontSize = labelSize, fontWeight = FontWeight(600), lineHeight = 1.15.em), color = ink, textAlign = TextAlign.Center)
                }
            }
        },
        modifier = modifier
            .glass(Dimens.backdrop.tabbar, PillShape, fill = rememberColor(c.bar), shadow = c.shadowFloat.toShadow(density.density))
            .selectableGroup()
            .semantics { isTraversalGroup = true }
            .padding(6.dp),
    ) { measurables, constraints ->
        val n = tabs.size.coerceAtLeast(1)
        val width = constraints.maxWidth
        val item = width / n
        val minH = 56.dp.roundToPx()
        val height = maxOf(minH, measurables.drop(1).maxOfOrNull { it.maxIntrinsicHeight(item) } ?: minH)
        val items = measurables.drop(1).map { it.measure(Constraints.fixed(item, height)) }
        val indicator = measurables.first().measure(Constraints.fixed(item, height))
        layout(width, height) {
            indicator.placeRelative((item * at.value).roundToInt(), 0)
            items.forEachIndexed { i, p -> p.placeRelative(i * item, 0) }
        }
    }
}

/**
 * Add button (css `.fab`): 68dp accent circle, + icon, named by [label]. Like the tab bar it belongs to the tab roots and
 * follows the bar's rule (2026-12-01 사용자 결정): pressed, it neither moves, grows, turns nor becomes anything — it goes with
 * the screen it is on, on the screen change's fade, and comes back with it the same way. [arriving] (a back gesture's commit:
 * it belongs to the screen under) it is there at once and shows with the commit like the bar. Reduced motion: the crossfade.
 */
@Composable
fun Fab(
    label: String,
    onClick: () -> Unit,
    icon: LarmuIcon,
    visible: Boolean = true,
    arriving: (() -> Float)? = null,
    modifier: Modifier = Modifier,
) {
    val c = LocalAppColors.current
    val reduce = LocalReduceMotion.current
    val withBack = remember(visible) { visible && arriving != null }
    AnimatedVisibility(
        rememberShown(visible, atOnce = withBack),
        modifier.arriving(arriving),
        enter = if (withBack) EnterTransition.None else Motion.screenFadeIn(reduce),
        exit = Motion.screenFadeOut(reduce),
    ) {
        Box(
            Modifier.size(FAB_SIZE)
                .dropShadow(CircleShape, Shadow(radius = 24.dp, color = Color.Black.copy(alpha = 0.22f), offset = DpOffset(0.dp, 10.dp)))
                .background(c.accent, CircleShape)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, size = 28.dp, tint = rememberColor(c.onAccent))
        }
    }
}
