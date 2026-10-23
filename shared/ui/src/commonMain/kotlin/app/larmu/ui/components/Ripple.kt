package app.larmu.ui.components

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material.ripple.createRippleModifierNode
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.launch

/**
 * Press feedback (ANDROID-CONVENTIONS 3): ripple from the touch point plus a state layer, no size change. [color] is the
 * `--ripple` token (its alpha is the pressed layer). Reduced motion keeps only the state layer colour, no spread.
 * Components clip to their shape before `clickable`, so both stay inside pills and cards.
 */
fun larmuIndication(color: Color, reduceMotion: Boolean): IndicationNodeFactory =
    if (reduceMotion) StateLayerIndication(color) else LarmuRipple(color)

private data class LarmuRipple(val color: Color) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode {
        val alpha = RippleAlpha(draggedAlpha = color.alpha, focusedAlpha = color.alpha, hoveredAlpha = color.alpha / 2f, pressedAlpha = color.alpha)
        return createRippleModifierNode(interactionSource, bounded = true, radius = Dp.Unspecified, color = ColorProducer { color.copy(alpha = 1f) }) { alpha }
    }
}

private data class StateLayerIndication(val color: Color) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = StateLayerNode(interactionSource, color)
}

private class StateLayerNode(private val source: InteractionSource, private val color: Color) : Modifier.Node(), DrawModifierNode {
    private val pressed = mutableSetOf<PressInteraction.Press>()
    private val hovered = mutableSetOf<HoverInteraction.Enter>()
    private val focused = mutableSetOf<FocusInteraction.Focus>()

    override fun onAttach() {
        coroutineScope.launch {
            source.interactions.collect { i ->
                when (i) {
                    is PressInteraction.Press -> pressed += i
                    is PressInteraction.Release -> pressed -= i.press
                    is PressInteraction.Cancel -> pressed -= i.press
                    is HoverInteraction.Enter -> hovered += i
                    is HoverInteraction.Exit -> hovered -= i.enter
                    is FocusInteraction.Focus -> focused += i
                    is FocusInteraction.Unfocus -> focused -= i.focus
                }
                invalidateDraw()
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val alpha = when {
            pressed.isNotEmpty() || focused.isNotEmpty() -> color.alpha
            hovered.isNotEmpty() -> color.alpha / 2f
            else -> 0f
        }
        if (alpha > 0f) drawRect(color.copy(alpha = alpha))
    }
}
