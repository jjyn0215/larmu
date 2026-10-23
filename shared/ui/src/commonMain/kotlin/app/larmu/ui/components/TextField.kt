package app.larmu.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.larmu.ui.glass.glass
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors

/**
 * Text field (css `.field` + `label.lbl`): the label above, a 52dp glass field with an 18dp corner and a strong line,
 * the placeholder in ink-3. The field is named by [label] for TalkBack; [maxLength] code units at most (user input is
 * kept as typed, never formatted).
 */
@Composable
fun LarmuTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    enabled: Boolean = true,
    maxLength: Int? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
) {
    val c = LocalAppColors.current
    val type = LocalAppTypography.current
    val live = LocalLiveColors.current
    val shape = RoundedCornerShape(Dimens.radiusField)
    Column(modifier.fillMaxWidth()) {
        AppText(label, Modifier.padding(start = 4.dp, bottom = 8.dp).clearAndSetSemantics { }, style = type.label.copy(fontWeight = FontWeight(600)), color = live.ink2)
        BasicTextField(
            value = value,
            onValueChange = { text -> onValueChange(if (maxLength != null) text.take(maxLength) else text) },
            modifier = Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.6f).semantics { contentDescription = label },
            enabled = enabled,
            singleLine = true,
            textStyle = type.body.copy(color = live.sky.ink),
            cursorBrush = SolidColor(c.accent),
            keyboardOptions = keyboardOptions,
            decorationBox = { inner ->
                Box(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp).glass(Dimens.backdrop.glass, shape).border(1.dp, c.lineStrong, shape)
                        .padding(horizontal = 18.dp, vertical = 8.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (value.isEmpty() && placeholder != null) AppText(placeholder, Modifier.clearAndSetSemantics { }, color = live.ink3)
                    inner()
                }
            },
        )
    }
}
