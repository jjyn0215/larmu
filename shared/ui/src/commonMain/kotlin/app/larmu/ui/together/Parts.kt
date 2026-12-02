package app.larmu.ui.together

import androidx.compose.foundation.layout.Box
import app.larmu.ui.components.AdaptiveTrailing
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import app.larmu.ui.glass.glass
import app.larmu.ui.icons.Icon
import app.larmu.ui.icons.LarmuIcon
import app.larmu.ui.icons.LarmuIcons
import app.larmu.ui.theme.AppText
import app.larmu.ui.components.HelpButton
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors

/** css `.card.glass` (18 padding, card radius). */
@Composable
internal fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(Dimens.radiusCard)
    Column(modifier.fillMaxWidth().glass(Dimens.backdrop.glass, shape).padding(18.dp), content = content)
}

/** css `.list.glass`: rows divided by a line. */
@Composable
internal fun GlassList(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(Dimens.radiusCard)
    Column(modifier.fillMaxWidth().glass(Dimens.backdrop.glass, shape).clip(shape), content = content)
}

@Composable
internal fun Divider() = Spacer(Modifier.fillMaxWidth().height(1.dp).background(LocalAppColors.current.line))

/** css `.card h3`. */
@Composable
internal fun CardTitle(text: String) {
    AppText(text, Modifier.padding(bottom = 8.dp).semantics { heading() }, style = LocalAppTypography.current.body.copy(fontWeight = FontWeight(650)))
}

/** css `ul.rules`: small bulleted lines in ink-2. */
@Composable
internal fun Rules(lines: List<String>) {
    val type = LocalAppTypography.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        lines.forEach { line ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppText("•", style = type.label, color = LocalLiveColors.current.ink2)
                AppText(line, Modifier.weight(1f), style = type.label.copy(fontWeight = FontWeight(400), lineHeight = 1.6.em), color = LocalLiveColors.current.ink2)
            }
        }
    }
}

/** css `.note.glass`: an icon, a bold lead and, on its own line, the text (either may be empty; no joining dot). */
@Composable
internal fun Note(icon: LarmuIcon, bold: String, text: String, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(20.dp)
    val type = LocalAppTypography.current
    Row(modifier.fillMaxWidth().glass(Dimens.backdrop.glass, shape).padding(horizontal = 16.dp, vertical = 14.dp).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, contentDescription = null, size = 20.dp)
        Column(Modifier.weight(1f)) {
            if (bold.isNotBlank()) AppText(bold.trim(), style = type.label.copy(fontWeight = FontWeight(650), lineHeight = 1.5.em))
            if (text.isNotBlank()) AppText(text.trim(), style = type.label.copy(fontWeight = FontWeight(400), lineHeight = 1.5.em), color = LocalLiveColors.current.ink2)
        }
    }
}

/** css `.row` / `.row-btn`: leading content, two lines, trailing content; clickable when [onClick] is set. */
@Composable
internal fun ListRow(
    title: String,
    sub: String? = null,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    minHeight: Dp = 64.dp,
    leading: (@Composable RowScope.() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val type = LocalAppTypography.current
    Row(
        modifier.fillMaxWidth().heightIn(min = minHeight).then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(start = 18.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        leading?.invoke(this)
        val texts: @Composable () -> Unit = {
            Column {
                AppText(title, style = type.body.copy(fontWeight = FontWeight(550)))
                if (sub != null) AppText(sub, style = type.caption.copy(fontWeight = FontWeight(400)), color = LocalLiveColors.current.ink2)
            }
        }
        if (trailing == null) Box(Modifier.weight(1f)) { texts() }
        // A long trailing control (a role, a button) goes under the texts rather than squeezing them (i18n S2).
        else AdaptiveTrailing(Modifier.weight(1f), gap = 14.dp, content = texts) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) { trailing() }
        }
        if (onClick != null && trailing == null) Icon(LarmuIcons.chev, contentDescription = null, size = 20.dp)
    }
}

/** css `.section-h h2`. */
@Composable
internal fun SectionTitle(title: String, note: String? = null, modifier: Modifier = Modifier, help: List<String> = emptyList()) {
    Row(modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = if (help.isEmpty()) 12.dp else 0.dp), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        AppText(title, Modifier.weight(1f).semantics { heading() }, style = LocalAppTypography.current.body.copy(fontWeight = FontWeight(650)))
        if (note != null) AppText(note, style = LocalAppTypography.current.caption.copy(fontWeight = FontWeight(400)), color = LocalLiveColors.current.ink2)
        if (help.isNotEmpty()) HelpButton(title, help) // copy-diet 4: the rules behind the title, not printed under it
    }
}

/** One choice of a [RadioList]: [leading] (an orb) before the two lines. */
internal class RadioOption(val id: String, val title: String, val sub: String?, val leading: (@Composable () -> Unit)? = null)

/** css `.radio-row` in a `.list.glass` radiogroup: a dot, optional leading content, two lines. */
@Composable
internal fun RadioList(options: List<RadioOption>, selected: String?, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    val c = LocalAppColors.current
    val type = LocalAppTypography.current
    val shape = RoundedCornerShape(Dimens.radiusCard)
    Column(modifier.fillMaxWidth().glass(Dimens.backdrop.glass, shape).clip(shape).selectableGroup()) {
        options.forEachIndexed { i, o ->
            if (i > 0) Divider()
            val on = o.id == selected
            Row(
                Modifier.fillMaxWidth().heightIn(min = 64.dp).selectable(on, role = Role.RadioButton) { onSelect(o.id) }.padding(start = 18.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                androidx.compose.foundation.layout.Box(Modifier.size(20.dp).border(2.dp, if (on) c.accent else c.lineStrong, CircleShape), contentAlignment = Alignment.Center) {
                    if (on) androidx.compose.foundation.layout.Box(Modifier.size(10.dp).background(c.accent, CircleShape))
                }
                o.leading?.invoke()
                Column(Modifier.weight(1f)) {
                    AppText(o.title, style = type.body.copy(fontWeight = FontWeight(550)))
                    if (o.sub != null) AppText(o.sub, style = type.caption.copy(fontWeight = FontWeight(400)), color = LocalLiveColors.current.ink2)
                }
            }
        }
    }
}
