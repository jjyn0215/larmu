package app.larmu.ui.result

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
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
import app.larmu.ui.app.LocalWallClock
import app.larmu.ui.components.ButtonKind
import app.larmu.ui.components.ButtonSize
import app.larmu.ui.components.ClockDial
import app.larmu.ui.components.SunMarks
import app.larmu.ui.components.LarmuButton
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.format.dayText
import app.larmu.ui.format.daysText
import app.larmu.ui.format.rememberTimeFormat
import app.larmu.ui.glass.glass
import app.larmu.ui.glass.rememberColor
import app.larmu.ui.icons.Icon
import app.larmu.ui.icons.LarmuIcons
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.AlarmSync
import app.larmu.ui.platform.ReadinessIssue
import app.larmu.ui.platform.ReadinessState
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.alarm_default
import app.larmu.ui.resources.res_addName
import app.larmu.ui.resources.app_res_failed
import app.larmu.ui.resources.common_later
import app.larmu.ui.resources.common_ok
import app.larmu.ui.resources.consent_casRejected
import app.larmu.ui.resources.consent_provisional
import app.larmu.ui.resources.res_checkReady
import app.larmu.ui.resources.res_groupJoinOff
import app.larmu.ui.resources.res_noNext
import app.larmu.ui.resources.res_risk
import app.larmu.ui.resources.res_test
import app.larmu.ui.resources.res_thisDevice
import app.larmu.ui.text.resolve
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration.Companion.hours
import kotlinx.datetime.TimeZone
import org.jetbrains.compose.resources.stringResource

/**
 * 저장 결과 (design/final `result`, “예약했어요” is a schedule, not a ring): the dial with a check, a risk note when
 * readiness could keep it from ringing on time, “{days} {time} 알람을 예약했어요” / “{time}으로 바꿨어요”, the next ring,
 * where it rings, the name chip (opens the editor, A3 이관 1), then 울림 준비 확인하기 after the first save or with a risk,
 * else 확인, and the 1-minute test. The editor (A3) opens it after a save with [Navigator.resetTo].
 *
 * [item] null = the alarm is gone (deleted meanwhile): [onGone] returns to 오늘 like the design.
 */
@Composable
fun ResultScreen(
    item: AlarmItem?,
    loaded: Boolean,
    updated: Boolean,
    first: Boolean,
    readiness: Map<ReadinessIssue, ReadinessState>,
    signedIn: Boolean,
    onCheckReadiness: () -> Unit,
    onDone: () -> Unit,
    onEditName: () -> Unit,
    onTest: () -> Unit,
    onGone: () -> Unit,
) {
    if (item == null) {
        LaunchedEffect(loaded) { if (loaded) onGone() }
        return
    }
    val type = LocalAppTypography.current
    val live = LocalLiveColors.current
    val c = LocalAppColors.current
    val wall = LocalWallClock.current.value
    val format = rememberTimeFormat()
    // design `completeSave` risk: exact, notifications, full screen, volume, DND (battery optimization is a recommendation). A
    // notice (the desktop's SLEEP: nothing to fix) is never a risk, as after an edit (LarmuApp.afterEdit).
    val risk = readiness.any { (check, state) -> check != ReadinessIssue.BATTERY_OPTIMIZATION && !check.notice && state != ReadinessState.OK }
    // A2 review M1: the OS refused the reservation — saved, but not scheduled; never “예약했어요”.
    val failed = item.next?.failed == true || item.sync == AlarmSync.FAILED
    val next = item.next?.takeUnless { failed }
    val local = next?.at?.toLocalDateTime(wall.zone)
    val bottom = WindowInsets.navigationBars.asPaddingValues(LocalDensity.current).calculateBottomPadding()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).windowInsetsPadding(WindowInsets.statusBars)
                .padding(start = Dimens.gutter, end = Dimens.gutter, top = 40.dp, bottom = bottom + 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val target = local?.let { it.hour * 60 + it.minute } ?: (item.time.hour * 60 + item.time.minute)
                // The same 12-hour face as the editor, in this device's time; the sun and the moon of the alarm's place on the
                // ring's day there. The arc only for a ring within the face's 12 hours.
                val day = remember(item.zoneId, next?.at, wall.now) {
                    val zone = runCatching { TimeZone.of(item.zoneId) }.getOrDefault(wall.zone)
                    (next?.at ?: wall.now).toLocalDateTime(zone).date
                }
                val sun = remember(item.zoneId, day, wall.zone) { SunMarks.of(day, item.zoneId, wall.zone) }
                val arc = next != null && item.enabled && next.at - wall.now < 12.hours
                ClockDial(wall.minuteOfDay, target, h24 = format.h24, size = 196.dp, modifier = Modifier.padding(top = 8.dp), showArc = arc, sun = sun) {
                    if (failed) {
                        Box(Modifier.size(52.dp).background(c.chip, CircleShape), contentAlignment = Alignment.Center) {
                            Icon(LarmuIcons.alert, contentDescription = null, size = 26.dp, tint = rememberColor(c.warn))
                        }
                    } else {
                        // css `.res-mark`: box-shadow 0 0 0 6px arc-b 18%, 0 0 24px arc-b 45%.
                        Box(
                            Modifier.size(52.dp).drawBehind {
                                val r = size.minDimension / 2
                                drawCircle(Brush.radialGradient(listOf(c.arcB.copy(alpha = 0.45f), Color.Transparent), center, r + 24.dp.toPx()), r + 24.dp.toPx())
                                drawCircle(c.arcB.copy(alpha = 0.18f), r + 6.dp.toPx())
                            }.background(c.accent, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(LarmuIcons.check, contentDescription = null, size = 26.dp, tint = rememberColor(c.onAccent))
                        }
                    }
                }
                // A4 (design `result`): a re-consent the server refused, or one still waiting for it. When this screen shows the
                // refusal the shell does not also say it in a snackbar (이관 2).
                if (item.consentRejected) Note(stringResource(Res.string.consent_casRejected), Modifier.padding(top = 16.dp))
                if (item.consentProvisional) Note(stringResource(Res.string.consent_provisional), Modifier.padding(top = 16.dp))
                if (failed) Note(stringResource(Res.string.app_res_failed), Modifier.padding(top = 16.dp))
                else if (risk) Note(stringResource(Res.string.res_risk), Modifier.padding(top = 16.dp))
                val time = format.text(item.time)
                val title = when {
                    updated -> LarmuText.res_updated(time = MARK).resolve()
                    failed -> LarmuText.app_res_saved(days = daysText(item.weekdays), time = MARK).resolve()
                    else -> LarmuText.res_created(days = daysText(item.weekdays), time = MARK).resolve()
                }
                val (pre, post) = title.split(MARK).let { it.first() to it.drop(1).joinToString(MARK) }
                BasicText(
                    buildAnnotatedString {
                        append(pre)
                        withStyle(SpanStyle(fontWeight = FontWeight(650), color = c.accentInk)) { append(time) }
                        append(post)
                    },
                    Modifier.padding(top = 26.dp, bottom = 10.dp).semantics { heading() },
                    style = type.titleXl.copy(fontSize = resTitleSize(), lineHeight = 1.3.em, letterSpacing = (-0.02).em, textAlign = TextAlign.Center),
                    color = live.ink,
                )
                if (!failed) {
                    val nextLine = if (next != null && local != null) {
                        LarmuText.res_nextRing(day = dayText(local.date, wall.date), time = format.text(local.time)).resolve()
                    } else stringResource(Res.string.res_noNext)
                    Sub(nextLine)
                    Sub(
                        when {
                            item.group != null && !item.participating -> stringResource(Res.string.res_groupJoinOff)
                            !signedIn || item.devices <= 1 -> stringResource(Res.string.res_thisDevice)
                            else -> LarmuText.res_myDevices(n = item.devices).resolve()
                        },
                    )
                }
                if (item.group == null) {
                    // Personal alarms rename through the editor's save path (A3 이관 1: CAS, drafts); group alarms are A6's.
                    FlowRow(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.Center) {
                        // Saved without a name it carries the default one: 이름 붙이기 (design `res.addName`).
                        val unnamed = item.title == stringResource(Res.string.alarm_default)
                        NameChip(if (unnamed) stringResource(Res.string.res_addName) else item.title, onEditName) // the pen says it edits (copy-diet: no “이름 ·”)
                    }
                }
            }
            Column(Modifier.fillMaxWidth().padding(top = 28.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (first || risk || failed) {
                    LarmuButton(stringResource(Res.string.res_checkReady), onCheckReadiness, Modifier.fillMaxWidth(), size = ButtonSize.LARGE)
                    LarmuButton(stringResource(Res.string.common_later), onDone, kind = ButtonKind.TEXT)
                } else {
                    LarmuButton(stringResource(Res.string.common_ok), onDone, Modifier.fillMaxWidth(), size = ButtonSize.LARGE)
                }
                LarmuButton(stringResource(Res.string.res_test), onTest, Modifier.padding(top = 8.dp), kind = ButtonKind.TEXT, size = ButtonSize.SMALL)
            }
        }
    }
}

/** css `.res-title`: min(1.75rem, 44px), so 200% font grows it less. */
@Composable
private fun resTitleSize() = with(LocalDensity.current) { if (28.sp.toDp() > 44.dp) 44.dp.toSp() else 28.sp }

@Composable
private fun Sub(text: String) {
    AppText(text, Modifier.padding(vertical = 2.dp), style = LocalAppTypography.current.bodyS, color = LocalLiveColors.current.ink2, textAlign = TextAlign.Center)
}

/** css `.note.glass`: a muted explanation box. */
@Composable
private fun Note(text: String, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(20.dp)
    AppText(
        text,
        modifier.fillMaxWidth().glass(Dimens.backdrop.glass, shape).padding(horizontal = 16.dp, vertical = 14.dp),
        style = LocalAppTypography.current.label.copy(fontWeight = FontWeight(400), lineHeight = 1.5.em),
        color = LocalLiveColors.current.ink2,
        textAlign = TextAlign.Start,
    )
}

/** css `.chip`: pill on glass with a pen, 48dp tall. */
@Composable
private fun NameChip(text: String, onClick: () -> Unit) {
    val live = LocalLiveColors.current
    Row(
        Modifier.heightIn(min = Dimens.touch).clip(CircleShape).background(LocalAppColors.current.glass, CircleShape)
            .border(1.dp, LocalAppColors.current.line, CircleShape).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 18.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(LarmuIcons.edit, contentDescription = null, size = 18.dp)
        AppText(text, style = LocalAppTypography.current.bodyS.copy(fontWeight = FontWeight(500)), color = live.ink)
    }
}

private const val MARK = "\u0000"
