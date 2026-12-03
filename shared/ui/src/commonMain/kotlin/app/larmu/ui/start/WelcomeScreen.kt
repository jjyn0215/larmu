package app.larmu.ui.start

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.larmu.ui.together.SignInPolicyLinks
import app.larmu.ui.components.ButtonKind
import app.larmu.ui.components.ButtonSize
import app.larmu.ui.components.LarmuButton
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.app_wl_tagline
import app.larmu.ui.resources.wl_account
import app.larmu.ui.resources.wl_invite
import app.larmu.ui.resources.wl_start
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import app.larmu.ui.theme.LocalReduceMotion
import app.larmu.ui.theme.isLight
import org.jetbrains.compose.resources.stringResource

/**
 * 첫 시작 (PRD 4 첫 시작, design/welcome): a landing-page hero — the wordmark `Larmu.` as wide as the screen and one short line —
 * over the three ways in. 알람 만들기 needs no account (no age question on the local path); the account path (16+ self-check, A6)
 * and invite links are the others. No header, no tab bar, no dial.
 *
 * The hero's entrance ([WelcomeMotion]) is the one in-screen entrance the app keeps (user, 2026-12-02; design/final README
 * otherwise has none): played once, the actions never wait for it, and with reduce motion it is shown at rest.
 */
@Composable
fun WelcomeScreen(onStart: () -> Unit, onAccount: () -> Unit, onInvite: () -> Unit) {
    val type = LocalAppTypography.current
    val live = LocalLiveColors.current
    val reduce = LocalReduceMotion.current
    val bottom = WindowInsets.navigationBars.asPaddingValues(LocalDensity.current).calculateBottomPadding()
    // Once per first start: rotating or coming back to this screen shows it at rest.
    var played by rememberSaveable { mutableStateOf(false) }
    val clock = remember { Animatable(if (reduce || played) WelcomeMotion.END else 0f) }
    LaunchedEffect(Unit) {
        // Leaving or rotating mid-entrance counts as played too: it is never shown twice.
        try {
            if (clock.value < WelcomeMotion.END) clock.animateTo(WelcomeMotion.END, tween(WelcomeMotion.END.toInt(), easing = LinearEasing))
        } finally {
            played = true
        }
    }
    val t = { if (reduce) WelcomeMotion.END else clock.value }
    // Landscape: the cutout and side navigation bars are kept clear, so the width the wordmark fills is what is visible.
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout.union(WindowInsets.navigationBars).only(WindowInsetsSides.Horizontal))) {
        val heroWidth = (maxWidth - Dimens.gutter * 2).coerceAtLeast(1.dp)
        Column(
            // At least the screen's height, so the actions sit at the bottom and the hero in the middle of what is left; scrolls at 200%.
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).windowInsetsPadding(WindowInsets.statusBars)
                .padding(start = Dimens.gutter, end = Dimens.gutter, top = 28.dp, bottom = bottom + 24.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Spacer(Modifier)
            Column(Modifier.fillMaxWidth().padding(vertical = 24.dp)) {
                Wordmark(t, heroWidth)
                AppText(
                    stringResource(Res.string.app_wl_tagline),
                    Modifier.padding(top = 14.dp, start = 4.dp).graphicsLayer {
                        val p = WelcomeMotion.tagline(t())
                        alpha = p
                        translationY = (1f - p) * 14.dp.toPx()
                    },
                    // One line at 360dp in both languages; when it must wrap (200%, narrow), balanced lines instead of a lone last word.
                    style = type.titleS.copy(fontWeight = FontWeight(500), lineBreak = LineBreak.Heading),
                    color = live.ink2,
                )
            }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                LarmuButton(stringResource(Res.string.wl_start), onStart, Modifier.fillMaxWidth(), size = ButtonSize.LARGE)
                LarmuButton(stringResource(Res.string.wl_account), onAccount, Modifier.fillMaxWidth(), kind = ButtonKind.GLASS, size = ButtonSize.LARGE)
                LarmuButton(stringResource(Res.string.wl_invite), onInvite, kind = ButtonKind.TEXT)
                SignInPolicyLinks()
            }
        }
    }
}

/**
 * `Larmu.` drawn as wide as [width] allows, never wider than [WelcomeMotion.MAX_HEIGHT] tall: sized from the width, so 200% text
 * neither cuts nor wraps it (one line, scaled down). Every letter is there from the first frame, faint and a little low, and
 * settles in turn; the full stop then forms in peach. Always left to right (a wordmark). Read as the heading “Larmu”.
 */
@Composable
private fun Wordmark(t: () -> Float, width: Dp) {
    val type = LocalAppTypography.current
    val c = LocalAppColors.current
    val live = LocalLiveColors.current
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val family = type.numeralFamily // the Latin wordmark stays Pretendard in a CJK language
    val style = remember(width, family, density, measurer) {
        val base = TextStyle(fontFamily = family, fontWeight = FontWeight(700), letterSpacing = (-0.055).em, fontSize = 100.sp, textDirection = TextDirection.Ltr)
        val wide = measurer.measure(WelcomeMotion.WORD, base).size.width.toFloat().coerceAtLeast(1f)
        val target = with(density) { width.toPx() } / wide
        val capped = with(density) { (WelcomeMotion.MAX_HEIGHT.toPx() / (100.sp.toPx())) }
        base.copy(fontSize = 100.sp * (minOf(target, capped) * 0.98f).coerceAtLeast(0.01f))
    }
    val whole = remember(style, measurer) { measurer.measure(WelcomeMotion.WORD, style) }
    val glyphs = remember(style, measurer) { WelcomeMotion.WORD.map { measurer.measure(it.toString(), style) } }
    val dot = if (c.isLight) c.accentInk else c.accent
    val size = with(density) { whole.size.width.toDp() to whole.size.height.toDp() }
    Canvas(Modifier.size(size.first, size.second).semantics { heading(); text = AnnotatedString("Larmu") }) {
        val now = t()
        val rise = this.size.height * WelcomeMotion.RISE
        glyphs.forEachIndexed { i, glyph ->
            val x = whole.getBoundingBox(i).left
            if (i == glyphs.lastIndex) {
                val p = WelcomeMotion.stop(now)
                if (p <= 0f) return@forEachIndexed
                val box = whole.getBoundingBox(i)
                // The full stop's dot sits on the baseline: scale it about its own centre.
                val cy = whole.firstBaseline - box.width * 0.32f
                val pivot = Offset(box.left + box.width * 0.42f, cy)
                scale(p, p, pivot) {
                    drawText(glyph, color = dot, topLeft = Offset(x, 0f), alpha = minOf(1f, p * 2f))
                }
            } else {
                val p = WelcomeMotion.letter(now, i)
                drawText(glyph, color = live.ink(), topLeft = Offset(x, (1f - p) * rise), alpha = WelcomeMotion.letterAlpha(p))
            }
        }
    }
}

/** The hero's entrance, in milliseconds from the first frame; every part is at rest by [END]. */
internal object WelcomeMotion {
    const val WORD = "Larmu."
    val MAX_HEIGHT = 128.dp
    const val END = 900f
    /** How far below its place a letter starts, in line heights (no mask: it is visible from the first frame). */
    const val RISE = 0.16f
    /** A letter's opacity before it moves: the wordmark reads from the first frame. */
    private const val FAINT = 0.35f
    private const val LETTER_GAP = 50f
    private const val LETTER = 520f
    private const val STOP_AT = 450f
    private const val STOP = 380f
    private const val TAGLINE_AT = 250f
    private const val TAGLINE = 450f
    /** M3 emphasized decelerate. */
    private val settle: Easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    /** A little past full size and back, for the full stop. */
    private val form: Easing = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)

    private fun phase(now: Float, at: Float, length: Float) = ((now - at) / length).coerceIn(0f, 1f)

    fun letter(now: Float, i: Int): Float = settle.transform(phase(now, i * LETTER_GAP, LETTER))
    fun letterAlpha(p: Float): Float = FAINT + (1f - FAINT) * p
    fun stop(now: Float): Float = phase(now, STOP_AT, STOP).let { if (it == 0f) 0f else form.transform(it) }
    fun tagline(now: Float): Float = settle.transform(phase(now, TAGLINE_AT, TAGLINE))
}
