package app.larmu.ui.result

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.unit.sp
import app.larmu.ui.components.ApplyStatus
import app.larmu.ui.components.ApplyStatusLine
import app.larmu.ui.components.ButtonSize
import app.larmu.ui.components.LarmuButton
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.format.rememberTimeFormat
import app.larmu.ui.glass.rememberColor
import app.larmu.ui.icons.Icon
import app.larmu.ui.icons.LarmuIcons
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.common_ok
import app.larmu.ui.resources.draft_rejectedShort
import app.larmu.ui.resources.draft_resFoot
import app.larmu.ui.resources.draft_resNewSub
import app.larmu.ui.resources.draft_resNewSubRejected
import app.larmu.ui.resources.draft_resNotShared
import app.larmu.ui.resources.draft_whenOnline
import app.larmu.ui.text.resolve
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.stringResource

/**
 * An offline group schedule change (design/final `draftResult`): not a schedule but “보내기 대기” — the confirmed one keeps
 * ringing ([confirmedTime] at [confirmedRevision]; a new alarm does not ring before it is created), members have not got
 * it, it sends when online. [rejected]: the resend was refused (e.g. no admin role any more); the draft is kept. The
 * shared draft rules are [app.larmu.shared.domain.DraftPolicy]; saving such drafts (group editor, outbox) is A6/I3.
 */
@Composable
fun DraftResultScreen(isNew: Boolean, rejected: Boolean, draftTime: LocalTime, confirmedTime: LocalTime?, confirmedRevision: Long?, onDone: () -> Unit) {
    val type = LocalAppTypography.current
    val live = LocalLiveColors.current
    val c = LocalAppColors.current
    val format = rememberTimeFormat()
    val bottom = WindowInsets.navigationBars.asPaddingValues(LocalDensity.current).calculateBottomPadding()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).windowInsetsPadding(WindowInsets.statusBars)
                .padding(start = Dimens.gutter, end = Dimens.gutter, top = 40.dp, bottom = bottom + 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(196.dp), contentAlignment = Alignment.Center) {
                    // css `.big-ic.draft-ic`: 120dp, the warning colour.
                    Box(Modifier.size(120.dp).background(c.chip, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(LarmuIcons.wifiOff, contentDescription = null, size = 32.dp, tint = rememberColor(if (rejected) c.danger else c.warn))
                    }
                }
                val time = format.text(draftTime)
                val title = when {
                    isNew && rejected -> LarmuText.draft_resNewRejected(time = MARK)
                    isNew -> LarmuText.draft_resNew(time = MARK)
                    rejected -> LarmuText.draft_resRejected(time = MARK)
                    else -> LarmuText.draft_res(time = MARK)
                }.resolve()
                val (pre, post) = title.split(MARK).let { it.first() to it.drop(1).joinToString(MARK) }
                BasicText(
                    buildAnnotatedString {
                        append(pre)
                        withStyle(SpanStyle(fontWeight = FontWeight(650), color = c.accentInk)) { append(time) }
                        append(post)
                    },
                    Modifier.padding(top = 26.dp, bottom = 10.dp).semantics { heading() },
                    style = type.titleXl.copy(fontSize = titleSize(), lineHeight = 1.3.em, letterSpacing = (-0.02).em, textAlign = TextAlign.Center),
                    color = live.ink,
                )
                val keep = when {
                    isNew -> stringResource(if (rejected) Res.string.draft_resNewSubRejected else Res.string.draft_resNewSub)
                    confirmedTime != null && confirmedRevision != null -> (if (rejected) LarmuText.draft_resKeepRejected(time = format.text(confirmedTime), rev = confirmedRevision)
                        else LarmuText.draft_resKeep(time = format.text(confirmedTime), rev = confirmedRevision)).resolve()
                    else -> null
                }
                keep?.let { Sub(it) }
                Sub(stringResource(Res.string.draft_resNotShared))
                Box(Modifier.padding(top = 12.dp).background(c.chip, CircleShape).padding(horizontal = 14.dp, vertical = 8.dp)) {
                    ApplyStatusLine(if (rejected) ApplyStatus.FAILED else ApplyStatus.QUEUED, detail = stringResource(if (rejected) Res.string.draft_rejectedShort else Res.string.draft_whenOnline))
                }
            }
            Column(Modifier.fillMaxWidth().padding(top = 28.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                LarmuButton(stringResource(Res.string.common_ok), onDone, Modifier.fillMaxWidth(), size = ButtonSize.LARGE)
                if (!rejected) AppText(stringResource(Res.string.draft_resFoot), Modifier.padding(top = 8.dp), style = type.caption, color = live.ink2, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun titleSize() = with(LocalDensity.current) { if (28.sp.toDp() > 44.dp) 44.dp.toSp() else 28.sp }

@Composable
private fun Sub(text: String) {
    AppText(text, Modifier.padding(vertical = 2.dp), style = LocalAppTypography.current.bodyS, color = LocalLiveColors.current.ink2, textAlign = TextAlign.Center)
}

private const val MARK = "\u0000"
