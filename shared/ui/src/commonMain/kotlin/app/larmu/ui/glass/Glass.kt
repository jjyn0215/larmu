package app.larmu.ui.glass

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.larmu.ui.contract.LarmuTokens
import app.larmu.ui.platform.GlassCapability
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalLiveColors
import kotlin.math.ceil
import kotlin.math.roundToInt

/** When glass may blur (design/final 블러 없음 대체, ANDROID-CONVENTIONS 15). Pure, so both platforms and tests share it. */
object GlassPolicy {
    /** RenderEffect (backdrop blur) exists from Android 12. */
    const val MIN_BLUR_SDK = 31

    /** API 29–30, `ActivityManager.isLowRamDevice()` and battery saver fall back to the solid glass tokens. */
    fun blurAvailable(sdkInt: Int, lowRamDevice: Boolean, powerSaveMode: Boolean): Boolean =
        sdkInt >= MIN_BLUR_SDK && !lowRamDevice && !powerSaveMode

    /**
     * Render-effect radius whose Gaussian sigma is [sigmaPx]. CSS `blur(<length>)` is the standard deviation; Android hwui
     * and Skiko turn a blur radius r into sigma = 0.57735·r + 0.5, so the same tokens give the same softness as the web.
     */
    fun renderEffectRadius(sigmaPx: Float): Float = if (sigmaPx <= 0.5f) 0f else (sigmaPx - 0.5f) / 0.57735f
}

/** The theme's decision for this frame: whether glass blurs, and the platform effects (cached per radius/saturation). */
@Stable
class GlassState(val blur: Boolean, private val capability: GlassCapability?) {
    private val effects = mutableMapOf<Pair<Float, Float>, RenderEffect?>()

    fun effect(radiusPx: Float, saturation: Float): RenderEffect? =
        if (!blur || capability == null) null else effects.getOrPut(radiusPx to saturation) { capability.backdropEffect(radiusPx, saturation) }
}

val LocalGlass = staticCompositionLocalOf { GlassState(blur = false, capability = null) }

/**
 * What glass blurs: a layer recorded from a [backdropSource]. A glass surface must not sit inside the source it reads
 * (the sky for content, sky + content for overlays — see LarmuRoot), otherwise it would draw itself.
 */
@Stable
class Backdrop internal constructor(internal val layer: GraphicsLayer) {
    internal var origin by mutableStateOf(Offset.Zero)
}

@Composable
fun rememberBackdrop(): Backdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) { Backdrop(layer) }
}

/** Glass inside this subtree reads this backdrop. */
val LocalBackdrop = staticCompositionLocalOf<Backdrop?> { null }

/** Records what this node draws into [backdrop] (and still draws it). */
fun Modifier.backdropSource(backdrop: Backdrop): Modifier = this
    .onPlaced { backdrop.origin = it.positionInRoot() }
    .drawWithContent {
        backdrop.layer.record { this@drawWithContent.drawContent() }
        drawLayer(backdrop.layer)
    }

/** CSS box-shadow → Compose shadow: CSS blur is twice the Gaussian sigma. */
fun LarmuTokens.Shadow.toShadow(density: Float): Shadow =
    Shadow(radius = (GlassPolicy.renderEffectRadius(blur.value * density / 2f) / density).dp, color = color, offset = DpOffset(0.dp, y))

/**
 * A glass surface (css `.glass` family): blurred backdrop (when the theme allows) under the translucent [fill], the 1px
 * `inset 0 1px 0 glass-hi` highlight and a 1px [border]. Colours are read while drawing ([LiveColors] by default), so the
 * sky transition redraws the glass without recomposing it. With blur off the glass token is already the solid one.
 */
@Composable
fun Modifier.glass(
    style: LarmuTokens.BackdropStyle,
    shape: Shape,
    fill: ColorProducer = LocalLiveColors.current.glass,
    border: ColorProducer? = LocalLiveColors.current.line,
    highlight: ColorProducer? = LocalAppColors.current.glassHi.let { hi -> remember(hi) { ColorProducer { hi } } },
    shadow: Shadow? = null,
): Modifier {
    val withShadow = if (shadow != null) dropShadow(shape, shadow) else this
    return withShadow.then(GlassElement(style, shape, fill, border, highlight, LocalBackdrop.current, LocalGlass.current))
}

/** A fixed token as a draw-time colour (remembered, so the glass element stays equal across recompositions). */
@Composable
fun rememberColor(color: Color): ColorProducer = remember(color) { ColorProducer { color } }

private data class GlassElement(
    val style: LarmuTokens.BackdropStyle, val shape: Shape, val fill: ColorProducer, val border: ColorProducer?, val highlight: ColorProducer?,
    val backdrop: Backdrop?, val glass: GlassState,
) : ModifierNodeElement<GlassNode>() {
    override fun create() = GlassNode(this)
    override fun update(node: GlassNode) { node.element = this; node.invalidateDraw() }
    override fun InspectorInfo.inspectableProperties() { name = "glass" }
}

private class GlassNode(element: GlassElement) : Modifier.Node(), DrawModifierNode, GlobalPositionAwareModifierNode {
    private var blurLayer: GraphicsLayer? = null
    private var position = Offset.Zero
    private var highlightCache: Triple<Size, LayoutDirection, Path>? = null
    /** What the blur layer was last recorded for: re-record only when one of these changes (P5 review M4). */
    private var recorded: List<Any?>? = null
    var element: GlassElement = element
        set(value) {
            if (value.shape != field.shape) highlightCache = null
            if (value.backdrop != field.backdrop || value.style != field.style) recorded = null
            field = value
        }

    override fun onAttach() { blurLayer = requireGraphicsContext().createGraphicsLayer() }

    override fun onDetach() {
        blurLayer?.let { requireGraphicsContext().releaseGraphicsLayer(it) }
        blurLayer = null
        recorded = null
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        val p = coordinates.positionInRoot()
        if (p != position) { position = p; invalidateDraw() }
    }

    override fun ContentDrawScope.draw() {
        val e = element
        val outline = e.shape.createOutline(size, layoutDirection, this)
        val source = e.backdrop
        val sigma = e.style.blur.toPx()
        val effect = if (source != null && sigma > 0f) e.glass.effect(GlassPolicy.renderEffectRadius(sigma), e.style.saturation) else null
        val layer = blurLayer
        if (effect != null && layer != null && source != null) {
            // Record the backdrop under this surface plus 3σ around it, so the blur near the edges has real pixels. The
            // recording references the source layer (a RenderNode on Android), so a changing sky needs no re-record.
            val pad = ceil(sigma * 3f)
            val offset = position - source.origin
            val key = listOf(size, offset, effect, pad, source.layer.size)
            if (key != recorded) {
                layer.renderEffect = effect
                layer.record(IntSize((size.width + 2 * pad).roundToInt(), (size.height + 2 * pad).roundToInt())) {
                    translate(pad - offset.x, pad - offset.y) { drawLayer(source.layer) }
                }
                recorded = key
            }
            clipPath(outline.asPath()) { translate(-pad, -pad) { drawLayer(layer) } }
        }
        drawOutline(outline, e.fill())
        e.highlight?.let { color -> drawPath(highlightPath(outline), color()) }
        e.border?.let { color -> drawOutline(outline, color(), style = Stroke(1.dp.toPx())) }
        drawContent()
    }

    /** `inset 0 1px 0`: the shape minus itself moved 1px down, a hairline that follows the top corners. */
    private fun ContentDrawScope.highlightPath(outline: Outline): Path {
        highlightCache?.let { (s, d, p) -> if (s == size && d == layoutDirection) return p }
        val shape = outline.asPath()
        val moved = Path().apply { addPath(shape, Offset(0f, 1.dp.toPx())) }
        val path = Path().apply { op(shape, moved, PathOperation.Difference) }
        highlightCache = Triple(size, layoutDirection, path)
        return path
    }
}

private fun Outline.asPath(): Path = when (this) {
    is Outline.Generic -> path
    is Outline.Rectangle -> Path().apply { addRect(rect) }
    is Outline.Rounded -> Path().apply { addRoundRect(roundRect) }
}
