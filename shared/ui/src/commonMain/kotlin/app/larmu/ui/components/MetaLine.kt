package app.larmu.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.larmu.ui.icons.Icon
import app.larmu.ui.icons.LarmuIcon
import app.larmu.ui.icons.LarmuIcons
import app.larmu.ui.glass.rememberColor
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors

/**
 * 보조 줄 (design/copy-diet 2, the badge replacement): plain secondary words under a name, in reading order, wrapping at
 * large font sizes. No face behind them and no dot between them — the gap (and a leading icon) keeps the pieces apart.
 */
@Composable
fun MetaRow(modifier: Modifier = Modifier, center: Boolean = false, content: @Composable () -> Unit) {
    FlowRow(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(12.dp, if (center) Alignment.CenterHorizontally else Alignment.Start),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) { content() }
}

/** One piece of a [MetaRow]: a decorative [icon] leads the words; [color] defaults to the secondary ink. */
@Composable
fun MetaText(text: String, modifier: Modifier = Modifier, icon: LarmuIcon? = null, color: ColorProducer = LocalLiveColors.current.ink2, iconTint: ColorProducer = color) {
    // No merging of its own: the icon is decoration, and a row that merges (a card, a history line) reads these words in order.
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        icon?.let { Icon(it, contentDescription = null, size = 14.dp, tint = iconTint) }
        AppText(text, Modifier.weight(1f, fill = false), style = LocalAppTypography.current.caption.copy(fontWeight = FontWeight(500)), color = color)
    }
}

/**
 * 상태 열 (design/copy-diet 2): an exception only — failure, waiting to send, conflict, not confirmed — as the apply-state
 * icon (decorative) and a short plain word, so colour is never the only signal. States the switch or the context already
 * say are not drawn at all.
 */
@Composable
fun StateText(text: String, status: ApplyStatus?, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        // Not an apply state (a conflict, a consent the server refused): the warning sign in the warning colour.
        if (status != null) ApplyStatusIcon(status, size = 16.dp, label = null)
        else Icon(LarmuIcons.alert, contentDescription = null, size = 16.dp, tint = rememberColor(LocalAppColors.current.warn))
        AppText(text, Modifier.weight(1f, fill = false), style = LocalAppTypography.current.caption.copy(fontWeight = FontWeight(550)))
    }
}
