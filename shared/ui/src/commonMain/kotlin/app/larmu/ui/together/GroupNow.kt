package app.larmu.ui.together

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.larmu.shared.domain.MemberStatus
import app.larmu.shared.domain.ResponseVisibility
import app.larmu.ui.app.LocalWallClock
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.format.dayText
import app.larmu.ui.format.rememberTimeFormat
import app.larmu.ui.groups.GroupOrb
import app.larmu.ui.icons.Icon
import app.larmu.ui.icons.LarmuIcons
import app.larmu.ui.platform.GroupOccurrence
import app.larmu.ui.platform.GroupView
import app.larmu.ui.platform.MemberResponse
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.common_meTag
import app.larmu.ui.resources.grp_hiddenSub
import app.larmu.ui.resources.grp_noPublic
import app.larmu.ui.resources.grp_notProof
import app.larmu.ui.resources.grp_now
import app.larmu.ui.resources.grp_onlyMe
import app.larmu.ui.resources.grp_publicOnly
import app.larmu.ui.resources.resp_applied
import app.larmu.ui.resources.resp_dismiss
import app.larmu.ui.resources.resp_expired
import app.larmu.ui.resources.resp_missed
import app.larmu.ui.resources.resp_none
import app.larmu.ui.resources.resp_ringing
import app.larmu.ui.resources.resp_self
import app.larmu.ui.resources.resp_snoozed
import app.larmu.ui.text.resolve
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.stringResource

/**
 * 지금 회차 응답 (design `group` occ card, web `GroupStatus`, FR-012/D4): today's occurrences with the rows the server sends —
 * mine (나만 보여요 while I do not share) and those of members who share — and only how many others there are. “업데이트” is
 * the newest shown response, so private activity never moves it. A dismiss is not proof of waking (grp.notProof).
 */
@Composable
internal fun GroupNow(view: GroupView, occurrences: List<GroupOccurrence>, modifier: Modifier = Modifier) {
    if (occurrences.isEmpty()) return
    Column(modifier) {
        SectionTitle(stringResource(Res.string.grp_now), stringResource(Res.string.grp_publicOnly))
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            occurrences.forEach { OccurrenceCard(view, it) }
        }
    }
}

@Composable
private fun OccurrenceCard(view: GroupView, occ: GroupOccurrence) {
    val type = LocalAppTypography.current
    val live = LocalLiveColors.current
    val wall = LocalWallClock.current.value
    val format = rememberTimeFormat()
    val local = occ.plannedAt.toLocalDateTime(wall.zone)
    val me = view.members.firstOrNull { it.me }?.userId
    // D4 on this side too: a row of someone else that is not shared is never drawn.
    val rows = occ.responses.filter { it.visible || it.userId == me }.sortedBy { it.userId != me }
    Card {
        FlowRow(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            AppText(occ.title + " · " + LarmuText.grp_occOf(day = dayText(local.date, wall.date), time = format.text(local.time)).resolve(),
                style = type.bodyS.copy(fontWeight = FontWeight(650)))
            val updated = occ.publicUpdatedAt?.let { LarmuText.grp_updated(time = format.text(it.toLocalDateTime(wall.zone).time)).resolve() }
            AppText(updated ?: stringResource(Res.string.grp_noPublic), style = type.caption, color = live.ink2)
        }
        rows.forEach { ResponseRow(view, it, mine = it.userId == me) }
        if (occ.hiddenCount > 0) {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 6.dp).semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(36.dp).background(LocalAppColors.current.chip, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(LarmuIcons.lock, contentDescription = null, size = 18.dp)
                }
                Column(Modifier.weight(1f)) {
                    AppText(LarmuText.grp_hidden(n = occ.hiddenCount).resolve(), style = type.bodyS)
                    AppText(stringResource(Res.string.grp_hiddenSub), style = type.caption, color = live.ink2)
                }
            }
        }
        AppText(stringResource(Res.string.grp_notProof), Modifier.padding(top = 8.dp), style = type.caption, color = live.ink2)
    }
}

/** css `.resp`: orb with the initial, name and role (나만 보여요 for my unshared row), and the status with when and how. */
@Composable
private fun ResponseRow(view: GroupView, m: MemberResponse, mine: Boolean) {
    val type = LocalAppTypography.current
    val live = LocalLiveColors.current
    val wall = LocalWallClock.current.value
    val format = rememberTimeFormat()
    val role = view.members.firstOrNull { it.userId == m.userId }?.role?.let { stringResource(it.label) }.orEmpty()
    val at = m.respondedAt?.let { format.text(it.toLocalDateTime(wall.zone).time) }
    val how = stringResource(if (m.source == ResponseVisibility.Source.GROUP_APPLIED) Res.string.resp_applied else Res.string.resp_self)
    val (status, detail) = when (m.status) {
        MemberStatus.RINGING -> stringResource(Res.string.resp_ringing) to at?.let { LarmuText.resp_since(time = it).resolve() }
        MemberStatus.SNOOZED -> stringResource(Res.string.resp_snoozed) to (if (at != null) "$at · $how" else how)
        MemberStatus.DISMISSED -> stringResource(Res.string.resp_dismiss) to (if (at != null) "$at · $how" else how)
        MemberStatus.MISSED -> stringResource(Res.string.resp_missed) to null
        MemberStatus.EXPIRED -> stringResource(Res.string.resp_expired) to null
        MemberStatus.SCHEDULED, null -> stringResource(Res.string.resp_none) to null
    }
    val meTag = stringResource(Res.string.common_meTag)
    val onlyMe = stringResource(Res.string.grp_onlyMe)
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 6.dp).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        GroupOrb(view.group.color, view.group.id, 36.dp, text = m.displayName.trim().take(1))
        Column(Modifier.weight(1f)) {
            AppText(m.displayName + if (mine) " $meTag" else "", style = type.bodyS)
            AppText(role + if (mine && !m.visible) " · $onlyMe" else "", style = type.caption, color = live.ink2)
        }
        Column(horizontalAlignment = Alignment.End) {
            AppText(status, style = type.bodyS.copy(fontWeight = FontWeight(600)), textAlign = TextAlign.End)
            if (detail != null) AppText(detail, style = type.caption, color = live.ink2, textAlign = TextAlign.End)
        }
    }
}
