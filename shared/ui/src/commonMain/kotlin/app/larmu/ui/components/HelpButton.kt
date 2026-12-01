package app.larmu.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.icons.LarmuIcons
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.common_close
import app.larmu.ui.text.resolve
import org.jetbrains.compose.resources.stringResource

/**
 * 도움말 (design/copy-diet 4 “도움말로 이동”): the explanations a screen used to print under its controls, opened only when
 * wanted — an info button (48dp, read as “{title} 도움말”) next to a section's title, and a dialog with [title] and [lines].
 */
@Composable
fun HelpButton(title: String, lines: List<String>, modifier: Modifier = Modifier, content: (@Composable () -> Unit)? = null) {
    var open by rememberSaveable { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    GlassIconButton(LarmuIcons.info, LarmuText.app_help_a11y(name = title).resolve(), { open = true }, modifier.focusRequester(focus), glass = false)
    LarmuDialog(
        visible = open,
        onDismissRequest = { open = false },
        title = title,
        confirm = DialogAction(stringResource(Res.string.common_close), { open = false }),
        text = { Column { content?.invoke(); lines.forEach { DialogText(it) } } },
        returnFocusTo = focus,
    )
}
