package app.larmu.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.larmu.ui.theme.AppColors
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography

/** Badge dot (css `.badge.b-*`): group, warning, applied, failure, off (hollow ring), or plain ink. */
enum class BadgeTone { INK, GROUP, WARN, OK, DANGER, OFF }

private fun BadgeTone.color(c: AppColors): Color = when (this) {
    BadgeTone.INK -> c.ink
    BadgeTone.GROUP -> c.group
    BadgeTone.WARN -> c.warn
    BadgeTone.OK -> c.ok
    BadgeTone.DANGER -> c.danger
    BadgeTone.OFF -> c.ink3
}

/**
 * Badge (css `.badge`): chip-coloured pill with an optional dot ([tone]) or [icon] (14dp), caption text that wraps rather
 * than truncating. Colour never carries the meaning alone: the text says it.
 */
@Composable
fun LarmuBadge(text: String, modifier: Modifier = Modifier, tone: BadgeTone? = null, icon: (@Composable () -> Unit)? = null) {
    val c = LocalAppColors.current
    Row(
        modifier.semantics(mergeDescendants = true) {}.background(c.chip, PillShape).padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            icon != null -> Box(Modifier.size(14.dp), contentAlignment = Alignment.Center) { icon() }
            tone != null -> {
                val color = tone.color(c)
                Canvas(Modifier.size(7.dp)) {
                    if (tone == BadgeTone.OFF) drawCircle(color, radius = size.minDimension / 2f - 0.75.dp.toPx(), style = Stroke(1.5.dp.toPx()))
                    else drawCircle(color)
                }
            }
        }
        AppText(text, Modifier.weight(1f, fill = false), style = LocalAppTypography.current.caption, color = c.ink)
    }
}
