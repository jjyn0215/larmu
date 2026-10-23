package app.larmu.ui.start

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import app.larmu.ui.app.LocalWallClock
import app.larmu.ui.components.BigTime
import app.larmu.ui.components.ButtonKind
import app.larmu.ui.components.ButtonSize
import app.larmu.ui.components.Dial24
import app.larmu.ui.components.LarmuButton
import app.larmu.ui.components.LarmuLogo
import app.larmu.ui.format.rememberTimeFormat
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.appName
import app.larmu.ui.resources.wl_account
import app.larmu.ui.resources.wl_dialSub
import app.larmu.ui.resources.wl_fine
import app.larmu.ui.resources.wl_invite
import app.larmu.ui.resources.wl_lead
import app.larmu.ui.resources.wl_start
import app.larmu.ui.resources.wl_title1
import app.larmu.ui.resources.wl_title2
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import app.larmu.ui.theme.Numeral
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.stringResource

/**
 * 첫 시작 (design/final `welcome`, PRD 4 첫 시작): no age question for the local path — 바로 알람 만들기 comes first;
 * the account and group path (16+ self-check, A6) and invite links are the other ways in. No header, no tab bar.
 */
@Composable
fun WelcomeScreen(onStart: () -> Unit, onAccount: () -> Unit, onInvite: () -> Unit) {
    val type = LocalAppTypography.current
    val live = LocalLiveColors.current
    val wall = LocalWallClock.current.value
    val big = LocalDensity.current.fontScale >= 1.5f
    val format = rememberTimeFormat()
    val bottom = WindowInsets.navigationBars.asPaddingValues(LocalDensity.current).calculateBottomPadding()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Column(
            // At least the screen's height, so the actions sit at the bottom (css `.acts { margin-top: auto }`) and still scroll at 200%.
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).windowInsetsPadding(WindowInsets.statusBars)
                .padding(start = Dimens.gutter, end = Dimens.gutter, top = 28.dp, bottom = bottom + 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    LarmuLogo(28.dp)
                    AppText(stringResource(Res.string.appName), style = type.body.copy(fontWeight = FontWeight(650), letterSpacing = 0.02.em), color = live.ink2)
                }
                Dial24(wall.minuteOfDay, 7 * 60, showArc = true, h24 = format.h24, size = 232.dp, modifier = Modifier.padding(top = 28.dp)) {
                    BigTime(LocalTime(7, 0), Numeral.DIAL_MD, format = format)
                    if (!big) AppText(stringResource(Res.string.wl_dialSub), style = type.bodyS, color = live.ink2, textAlign = TextAlign.Center)
                }
                val title1 = stringResource(Res.string.wl_title1)
                val title2 = stringResource(Res.string.wl_title2)
                BasicText(
                    buildAnnotatedString {
                        append(title1)
                        append("\n")
                        withStyle(SpanStyle(fontWeight = FontWeight(650))) { append(title2) }
                    },
                    Modifier.padding(top = 26.dp, bottom = 10.dp).semantics { heading() },
                    style = type.titleXl.copy(textAlign = TextAlign.Center),
                    color = live.ink,
                )
                AppText(stringResource(Res.string.wl_lead), Modifier.widthIn(max = 320.dp), color = live.ink2, textAlign = TextAlign.Center)
            }
            Column(Modifier.fillMaxWidth().padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                LarmuButton(stringResource(Res.string.wl_start), onStart, Modifier.fillMaxWidth(), size = ButtonSize.LARGE)
                LarmuButton(stringResource(Res.string.wl_account), onAccount, Modifier.fillMaxWidth(), kind = ButtonKind.GLASS, size = ButtonSize.LARGE)
                LarmuButton(stringResource(Res.string.wl_invite), onInvite, kind = ButtonKind.TEXT)
                AppText(stringResource(Res.string.wl_fine), Modifier.padding(top = 4.dp), style = type.caption.copy(fontWeight = FontWeight(400)), color = live.ink2, textAlign = TextAlign.Center)
            }
        }
    }
}
