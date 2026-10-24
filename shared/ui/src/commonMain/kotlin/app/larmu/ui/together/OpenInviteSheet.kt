package app.larmu.ui.together

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.larmu.ui.components.ButtonKind
import app.larmu.ui.components.ButtonSize
import app.larmu.ui.components.LarmuBottomSheet
import app.larmu.ui.components.LarmuButton
import app.larmu.ui.components.LarmuTextField
import app.larmu.ui.components.SheetActions
import app.larmu.ui.components.SheetText
import app.larmu.ui.components.SheetTitle
import app.larmu.ui.glass.rememberColor
import app.larmu.ui.nav.InviteTokens
import app.larmu.ui.platform.InviteRules
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.common_cancel
import app.larmu.ui.resources.inv_badLink
import app.larmu.ui.resources.inv_link
import app.larmu.ui.resources.inv_linkPh
import app.larmu.ui.resources.inv_open
import app.larmu.ui.resources.inv_pasteBody
import app.larmu.ui.resources.wl_invite
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import org.jetbrains.compose.resources.stringResource

/**
 * 초대 링크로 열기 (첫 시작 `wl.invite`, 함께): a link that came some other way than a tap — pasted here, it opens the same
 * 초대 screen ([onOpen] with the [InviteTokens] reference). The field is not saved: the token stays in memory only.
 */
@Composable
fun OpenInviteSheet(visible: Boolean, onClose: () -> Unit, onOpen: (String) -> Unit) {
    val title = stringResource(Res.string.wl_invite)
    var text by remember(visible) { mutableStateOf("") }
    var bad by remember(visible) { mutableStateOf(false) }
    LarmuBottomSheet(visible, onClose, title) {
        SheetTitle(title)
        SheetText(stringResource(Res.string.inv_pasteBody))
        LarmuTextField(text, { text = it; bad = false }, stringResource(Res.string.inv_link), Modifier.fillMaxWidth(), placeholder = stringResource(Res.string.inv_linkPh),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
        if (bad) {
            AppText(stringResource(Res.string.inv_badLink), Modifier.padding(start = 4.dp, top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                style = LocalAppTypography.current.label, color = rememberColor(LocalAppColors.current.danger))
        }
        SheetActions {
            LarmuButton(stringResource(Res.string.inv_open), {
                val token = InviteRules.token(text.trim())
                if (token == null) bad = true else onOpen(InviteTokens.hold(token))
            }, Modifier.fillMaxWidth(), size = ButtonSize.LARGE, enabled = text.isNotBlank())
            LarmuButton(stringResource(Res.string.common_cancel), onClose, Modifier.fillMaxWidth(), kind = ButtonKind.TEXT)
        }
    }
}
