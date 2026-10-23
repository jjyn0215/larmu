package app.larmu.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.larmu.ui.glass.glass
import app.larmu.ui.glass.rememberColor
import app.larmu.ui.icons.Icon
import app.larmu.ui.icons.LarmuIcon
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors

/** css `.btn-*`: primary (accent), glass, text (underlined), danger (outlined), danger solid (account deletion). */
enum class ButtonKind { PRIMARY, GLASS, TEXT, DANGER, DANGER_SOLID }

val PillShape = RoundedCornerShape(percent = 50)

/** css `.btn-sm` (row actions such as 해결), the default, and `.btn-lg` (56dp tall, a sheet's main action). */
enum class ButtonSize { SMALL, MEDIUM, LARGE }

/**
 * Pill button, at least 48×48, ripple + state layer, text wraps at large font sizes instead of being cut. [icon] is a
 * decorative leading icon; [label] replaces the text as the accessible name where the text alone is ambiguous (해결 →
 * “알림 해결”).
 */
@Composable
fun LarmuButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.PRIMARY,
    enabled: Boolean = true,
    size: ButtonSize = ButtonSize.MEDIUM,
    icon: LarmuIcon? = null,
    label: String? = null,
) {
    val c = LocalAppColors.current
    val surface = when (kind) {
        ButtonKind.PRIMARY -> Modifier.background(c.accent, PillShape)
        ButtonKind.GLASS -> Modifier.glass(Dimens.backdrop.button, PillShape)
        ButtonKind.TEXT -> Modifier
        ButtonKind.DANGER -> Modifier.border(1.dp, c.danger.copy(alpha = 0.55f), PillShape)
        ButtonKind.DANGER_SOLID -> Modifier.background(c.dangerSolid, PillShape)
    }
    val live = LocalLiveColors.current
    val ink = when (kind) {
        ButtonKind.PRIMARY -> rememberColor(c.onAccent)
        ButtonKind.GLASS, ButtonKind.TEXT -> live.ink
        ButtonKind.DANGER -> rememberColor(c.danger)
        ButtonKind.DANGER_SOLID -> rememberColor(c.onDanger)
    }
    val base = LocalAppTypography.current.button
    val style = when (size) {
        ButtonSize.SMALL -> base.copy(fontSize = LocalAppTypography.current.bodyS.fontSize)
        ButtonSize.MEDIUM -> base
        ButtonSize.LARGE -> base.copy(fontSize = base.fontSize * 1.0625f)
    }.let { if (kind == ButtonKind.TEXT) it.copy(textDecoration = TextDecoration.Underline) else it }
    Row(
        modifier
            .defaultMinSize(minWidth = Dimens.touch, minHeight = if (size == ButtonSize.LARGE) 56.dp else Dimens.touch)
            .alpha(if (enabled) 1f else 0.45f)
            .then(surface)
            .clip(PillShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier)
            .padding(horizontal = if (kind == ButtonKind.TEXT) 14.dp else if (size == ButtonSize.SMALL) 18.dp else 22.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, contentDescription = null, size = 20.dp, tint = ink)
        AppText(text, if (label != null) Modifier.clearAndSetSemantics { } else Modifier, style = style, color = ink, textAlign = TextAlign.Center)
    }
}

/** Dialog and snackbar actions (css `.dl-acts .btn-text`, `.toast .tact`): borderless, accent ink, 48dp tall. */
@Composable
internal fun ActionButton(text: String, onClick: () -> Unit, color: Color, weight: FontWeight, modifier: Modifier = Modifier, corner: Int = 12) {
    val shape = RoundedCornerShape(corner.dp)
    Box(
        modifier
            .defaultMinSize(minWidth = Dimens.touch, minHeight = Dimens.touch)
            .clip(shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        AppText(text, style = LocalAppTypography.current.button.copy(fontWeight = weight), color = rememberColor(color), textAlign = TextAlign.Center)
    }
}
