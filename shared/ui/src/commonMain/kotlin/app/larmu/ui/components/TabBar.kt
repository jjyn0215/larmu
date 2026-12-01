package app.larmu.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.larmu.ui.glass.glass
import app.larmu.ui.glass.rememberColor
import app.larmu.ui.glass.toShadow
import app.larmu.ui.icons.Icon
import app.larmu.ui.icons.LarmuIcon
import app.larmu.ui.nav.MORPH_IN_DELAY_MILLIS
import app.larmu.ui.nav.MORPH_OUT_MILLIS
import app.larmu.ui.nav.ShareWay
import app.larmu.ui.nav.TabPreview
import app.larmu.ui.nav.sharedNavBounds
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import app.larmu.ui.theme.LocalReduceMotion
import app.larmu.ui.theme.LocalSky
import app.larmu.ui.theme.Motion
import kotlin.math.roundToInt

data class TabItem(val icon: LarmuIcon, val label: String)

/**
 * Floating glass pill tab bar (ANDROID-CONVENTIONS 5, css `.tabbar`): above the gesture/3-button navigation bar plus
 * 10dp, a sliding indicator (tab spring + squash), 56dp tabs with icon and label (`Role.Tab`, selected state). Shown on tab
 * roots only; it slides in from 28dp below and leaves the same way. [fab] (every tab root, 2026-11-29) sits at its end
 * but is not part of it: drawn after the bar, outside its visibility, so it stays composed while the bar comes and goes —
 * its own pop plays each time it comes back, and its morph into the new alarm's dial runs to the end. The pill keeps the
 * FAB's place (68 dp and the 10 dp gap), so its width never changes.
 *
 * [arriving]: it comes in with a back gesture's commit — the bar of the screen under, there as the one above fades (design: it
 * is part of that screen's preview). It is in place at once and shows by how far that screen has gone ([arriving], 0..1, read
 * while drawing) instead of sliding in 120 ms later (S24+ 2026-12-01: the bottom stayed empty after the screen had landed).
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
    val density = LocalDensity.current
    val navMillis = Motion.springMillis(Motion.springs.nav)
    // How it comes in is decided when it does (the commit is over while an entrance of its own would still run).
    val withBack = remember(visible) { visible && arriving != null }
    val shown = Modifier.arriving(arriving)
    val enter = when {
        withBack -> EnterTransition.None
        reduce -> fadeIn(tween(Motion.REDUCED_FADE_MILLIS))
        else -> fadeIn(tween(navMillis, 120, Motion.springEasing(Motion.springs.nav))) +
            slideInVertically(tween(navMillis, 120, Motion.springEasing(Motion.springs.nav))) { with(density) { 28.dp.roundToPx() } }
    }
    val exit = if (reduce) fadeOut(tween(Motion.REDUCED_FADE_MILLIS)) else fadeOut(tween(200, easing = Motion.accelerate)) +
        slideOutVertically(tween(200, easing = Motion.accelerate)) { with(density) { 28.dp.roundToPx() } }
    AnimatedVisibility(visible, Modifier.align(Alignment.BottomCenter).fillMaxWidth().then(shown), enter = enter, exit = exit) {
        BottomFade(Modifier)
    }
    // At the bottom of the fade, not at its top (emulator 2026-10-29: the bar floated ~70dp up with the inset).
    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = navigationBottom() + 10.dp)) {
        AnimatedVisibility(visible, Modifier.fillMaxWidth().align(Alignment.Center).then(shown), enter = enter, exit = exit) {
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

/** The FAB's size; its surface is drawn at this size and scaled to what the FAB is laid out at while it becomes the dial. */
private val FAB_SIZE = 68.dp

/** The FAB and the gap before it, kept at the pill's end. */
private val FAB_PLACE = FAB_SIZE + 10.dp

/** css `vt-fab-out` (its spin-out). */
private const val FAB_OUT_MILLIS = 160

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
    val live = LocalLiveColors.current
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
    // The indicator squashes as it lands (motion.js: scale 1.14 × .9 at 35 %, 440 ms).
    val squash = remember { Animatable(0f) }
    LaunchedEffect(selected) { if (!reduce) { squash.snapTo(0f); squash.animateTo(1f, tween(440)) } }
    val labelSize = with(density) { if (12.sp.toDp() > 17.dp) 17.dp.toSp() else 12.sp } // min(.75rem, 17px)
    Layout(
        content = {
            Box(
                Modifier.graphicsLayer {
                    val t = squash.value
                    val k = if (t < 0.35f) t / 0.35f else (1f - t) / 0.65f
                    scaleX = 1f + 0.14f * k; scaleY = 1f - 0.1f * k
                }.background(c.segOn, PillShape),
            )
            tabs.forEachIndexed { i, tab ->
                val on = i == selected
                Column(
                    Modifier.clip(PillShape).selectable(selected = on, role = Role.Tab) { onSelect(i) }.padding(horizontal = 2.dp, vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                ) {
                    val ink = if (on) live.ink else live.ink2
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
 * Add button (css `.fab`): 68dp accent circle, + icon, named by [label]. It pops in (scale .4, -90° → upright, pop spring,
 * 140 ms late) whenever it comes back and spins out when it goes (scale .4, 90°, fade: 160 ms on (.4,0,1,1), css
 * `vt-fab-out`), gone with that — unless it is [morphing] into the new alarm's dial ([sharedKey], design `data-vt-dial`). It is
 * only ever the side that leaves ([ShareWay.OUT]): coming back it pops in as itself — or, [arriving] (a back gesture's commit:
 * it belongs to the screen under), it is there at once and shows with the commit like the bar. Reduced motion: fades.
 *
 * Becoming the dial (2026-12-01, differs from the prototype's View Transition — design/final README 모션 스펙 note): only its
 * surface grows. The circle (and its shadow) fills the morphing bounds and fades in 200 ms; the + keeps its size at their
 * centre and is gone in 80 ms, before the dial's own content starts to show. Scaled with the bounds as one picture, the +
 * grew to four times its size over the dial's time (S24+: a large + flashing for some frames).
 */
@Composable
fun Fab(
    label: String,
    onClick: () -> Unit,
    icon: LarmuIcon,
    visible: Boolean = true,
    sharedKey: Any? = null,
    morphing: Boolean = false,
    arriving: (() -> Float)? = null,
    modifier: Modifier = Modifier,
) {
    val c = LocalAppColors.current
    val reduce = LocalReduceMotion.current
    val popMillis = Motion.springMillis(Motion.springs.pop)
    val pop = tween<Float>(popMillis, 140, Motion.springEasing(Motion.springs.pop))
    val out = tween<Float>(FAB_OUT_MILLIS, easing = Motion.accelerate)
    val withBack = remember(visible) { visible && arriving != null }
    AnimatedVisibility(
        visible,
        modifier.arriving(arriving),
        enter = when {
            withBack -> EnterTransition.None
            reduce -> fadeIn(tween(Motion.REDUCED_FADE_MILLIS))
            else -> scaleIn(pop, initialScale = 0.4f) + fadeIn(pop)
        },
        exit = when {
            reduce -> fadeOut(tween(Motion.REDUCED_FADE_MILLIS))
            // Matched, the shared bounds draw it above the screens with their own fade (this one does not reach there).
            morphing -> fadeOut(tween(MORPH_OUT_MILLIS, easing = LinearEasing))
            else -> scaleOut(out, targetScale = 0.4f) + fadeOut(out)
        },
    ) {
        // Out with the scale and the fade (review round 2: on the pop's timing it kept the FAB composed, invisible and
        // tappable, for ~550 ms after they ended).
        val spin = transition.animateFloat(label = "fab spin", transitionSpec = {
            when {
                reduce || withBack -> snap()
                targetState == EnterExitState.PostExit -> out
                else -> pop
            }
        }) { state ->
            when (state) { EnterExitState.PreEnter -> if (withBack) 0f else -90f; EnterExitState.Visible -> 0f; EnterExitState.PostExit -> if (morphing) 0f else 90f }
        }
        Box(
            Modifier
                .then(if (sharedKey != null) Modifier.sharedNavBounds(sharedKey, this@AnimatedVisibility, ShareWay.OUT, remeasure = true) else Modifier)
                .size(FAB_SIZE)
                .graphicsLayer { rotationZ = spin.value },
        ) {
            // The surface, drawn at the FAB's own size and scaled to what the FAB is laid out at: the morphing bounds.
            Box(
                Modifier.matchParentSize().scaledFrom(FAB_SIZE)
                    .dropShadow(CircleShape, Shadow(radius = 24.dp, color = Color.Black.copy(alpha = 0.22f), offset = DpOffset(0.dp, 10.dp)))
                    .background(c.accent, CircleShape),
            )
            Box(
                Modifier.matchParentSize().clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label },
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, size = 28.dp, tint = rememberColor(c.onAccent),
                    modifier = Modifier.animateEnterExit(enter = EnterTransition.None,
                        exit = if (morphing && !reduce) fadeOut(tween(FAB_ICON_OUT_MILLIS, easing = LinearEasing)) else ExitTransition.None))
            }
        }
    }
}

/** The + is gone before the dial's content starts to come (its fade begins [MORPH_IN_DELAY_MILLIS] in). */
internal const val FAB_ICON_OUT_MILLIS = MORPH_IN_DELAY_MILLIS

/**
 * Lays its content out at [natural] (a square) and draws it scaled to the size it is given: a picture of itself that
 * fills whatever its parent has become. At [natural] it is itself.
 */
private fun Modifier.scaledFrom(natural: Dp): Modifier = layout { measurable, constraints ->
    val own = natural.roundToPx()
    val placeable = measurable.measure(Constraints.fixed(own, own))
    val width = if (constraints.hasBoundedWidth) constraints.maxWidth else own
    val height = if (constraints.hasBoundedHeight) constraints.maxHeight else own
    layout(width, height) {
        placeable.placeWithLayer(0, 0) {
            transformOrigin = TransformOrigin(0f, 0f)
            scaleX = width / own.toFloat()
            scaleY = height / own.toFloat()
        }
    }
}
