package app.larmu.ui.together

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.larmu.ui.app.LocalOnlineGuard
import app.larmu.ui.app.LocalSnackbar
import app.larmu.ui.components.ButtonSize
import app.larmu.ui.components.DialogAction
import app.larmu.ui.components.DialogText
import app.larmu.ui.components.LarmuButton
import app.larmu.ui.components.LarmuDialog
import app.larmu.ui.components.LarmuTextField
import app.larmu.ui.components.SubBar
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.contract.LarmuTokens
import app.larmu.ui.groups.Orb
import app.larmu.ui.icons.Icon
import app.larmu.ui.icons.LarmuIcons
import app.larmu.ui.platform.GroupResult
import app.larmu.ui.platform.GroupSummary
import app.larmu.ui.platform.LocalPlatformPorts
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.a11y_close
import app.larmu.ui.resources.app_editor_saveFailed
import app.larmu.ui.resources.common_ok
import app.larmu.ui.resources.gn_color
import app.larmu.ui.resources.gn_create
import app.larmu.ui.resources.gn_display
import app.larmu.ui.resources.gn_displayHint
import app.larmu.ui.resources.gn_name
import app.larmu.ui.resources.gn_namePh
import app.larmu.ui.resources.gn_rule1
import app.larmu.ui.resources.gn_rule2
import app.larmu.ui.resources.gn_rule3
import app.larmu.ui.resources.gn_rule4
import app.larmu.ui.resources.gn_startsWith
import app.larmu.ui.resources.gn_title
import app.larmu.ui.resources.lim_grpBody
import app.larmu.ui.resources.lim_grpTitle
import app.larmu.ui.resources.offline_write
import app.larmu.ui.text.UiText
import app.larmu.ui.text.load
import app.larmu.ui.text.resolve
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.rememberResourceEnvironment
import org.jetbrains.compose.resources.stringResource

/**
 * 그룹 만들기 (design/final `group-new`, A6): the name (30), the orb colour (stored 0..5, D2), my display name — the account's
 * one name, so changing it changes it in every group (D3) — and what a new group starts with (I am Owner; sharing,
 * participation and remote consent all off). Making it is online only; the fields stay when it cannot. [onCreated]: the
 * group was made (the shell opens it with the invite link sheet).
 */
@Composable
fun GroupNewScreen(onClose: () -> Unit, onCreated: (GroupSummary) -> Unit) {
    val ports = LocalPlatformPorts.current
    val guard = LocalOnlineGuard.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val resources = rememberResourceEnvironment()
    val type = LocalAppTypography.current
    val account = ports.account.account.collectAsStateWithLifecycle().value
    var name by rememberSaveable { mutableStateOf("") }
    var color by rememberSaveable { mutableStateOf(0) }
    var display by rememberSaveable { mutableStateOf(account?.displayName.orEmpty()) }
    var limit by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val bottom = WindowInsets.ime.union(WindowInsets.navigationBars).asPaddingValues(LocalDensity.current).calculateBottomPadding()
    val title = stringResource(Res.string.gn_title)
    Column(Modifier.fillMaxSize()) {
        SubBar(title, onBack = onClose, navIcon = LarmuIcons.close, navLabel = stringResource(Res.string.a11y_close))
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = Dimens.gutter, end = Dimens.gutter, bottom = bottom + 32.dp)) {
            Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Orb(LarmuTokens.Orb.palette[color], 92.dp)
                AppText(name.trim().ifEmpty { title }, Modifier.padding(top = 14.dp).semantics { heading() }, style = type.titleM, textAlign = TextAlign.Center)
            }
            LarmuTextField(name, { name = it }, stringResource(Res.string.gn_name), Modifier.padding(top = Dimens.section), placeholder = stringResource(Res.string.gn_namePh), maxLength = 30)
            val colorLabel = stringResource(Res.string.gn_color)
            AppText(colorLabel, Modifier.padding(top = Dimens.section, start = 4.dp, bottom = 8.dp), style = type.label)
            FlowRow(Modifier.semantics { contentDescription = colorLabel }.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LarmuTokens.Orb.palette.forEachIndexed { i, o ->
                    val on = i == color
                    val label = LarmuText.gn_colorN(n = i + 1).resolve()
                    Box(
                        Modifier.size(Dimens.touch).border(2.dp, if (on) LocalAppColors.current.accent else androidx.compose.ui.graphics.Color.Transparent, CircleShape)
                            .selectable(on, role = Role.RadioButton) { color = i }.semantics { contentDescription = label },
                        contentAlignment = Alignment.Center,
                    ) { Orb(o, 40.dp) }
                }
            }
            LarmuTextField(display, { display = it }, stringResource(Res.string.gn_display), Modifier.padding(top = Dimens.section), maxLength = 20)
            AppText(stringResource(Res.string.gn_displayHint), Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp), style = type.label, color = app.larmu.ui.theme.LocalLiveColors.current.ink2)
            Card(Modifier.padding(top = Dimens.section)) {
                CardTitle(stringResource(Res.string.gn_startsWith))
                Rules(listOf(Res.string.gn_rule1, Res.string.gn_rule2, Res.string.gn_rule3, Res.string.gn_rule4).map { stringResource(it) })
            }
            LarmuButton(stringResource(Res.string.gn_create), {
                if (busy || name.isBlank() || !guard.requireOnline()) return@LarmuButton
                busy = true
                scope.launch {
                    val shown = display.trim().ifEmpty { account?.displayName.orEmpty() }
                    when (val r = ports.groups.create(name.trim(), color, shown)) {
                        is GroupResult.Ok -> onCreated(r.value)
                        GroupResult.GroupLimit -> limit = true
                        GroupResult.NeedsConnection -> snackbar.show(UiText.of(Res.string.offline_write).load(resources))
                        else -> snackbar.show(UiText.of(Res.string.app_editor_saveFailed).load(resources))
                    }
                    busy = false
                }
            }, Modifier.padding(top = Dimens.section).fillMaxWidth(), size = ButtonSize.LARGE, enabled = name.isNotBlank() && !busy)
        }
    }
    LarmuDialog(
        visible = limit,
        onDismissRequest = { limit = false },
        title = stringResource(Res.string.lim_grpTitle),
        icon = { Icon(LarmuIcons.alert, contentDescription = null) },
        text = { DialogText(stringResource(Res.string.lim_grpBody)) },
        confirm = DialogAction(stringResource(Res.string.common_ok), { limit = false }),
    )
}
