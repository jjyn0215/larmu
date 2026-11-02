package app.larmu.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import app.larmu.ui.glass.rememberColor
import app.larmu.ui.theme.LocalAppColors
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.larmu.shared.protocol.GroupRole
import app.larmu.ui.app.LocalOnlineGuard
import app.larmu.ui.app.LocalSnackbar
import app.larmu.ui.components.ApplyStatus
import app.larmu.ui.components.ApplyStatusIcon
import app.larmu.ui.components.ButtonKind
import app.larmu.ui.components.ButtonSize
import app.larmu.ui.components.LarmuBottomSheet
import app.larmu.ui.components.LarmuButton
import app.larmu.ui.components.SheetActions
import app.larmu.ui.components.SheetTitle
import app.larmu.ui.components.SubBar
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.groups.GroupOrb
import app.larmu.ui.icons.Icon
import app.larmu.ui.icons.LarmuIcons
import app.larmu.ui.platform.GroupMember
import app.larmu.ui.platform.GroupResult
import app.larmu.ui.platform.GroupSummary
import app.larmu.ui.platform.LocalPlatformPorts
import app.larmu.ui.platform.RightsResult
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.a11y_back
import app.larmu.ui.resources.common_cancel
import app.larmu.ui.resources.common_ok
import app.larmu.ui.resources.del_archive
import app.larmu.ui.resources.del_archiveCanPick
import app.larmu.ui.resources.del_change
import app.larmu.ui.resources.del_doneToast
import app.larmu.ui.resources.del_exportFirst
import app.larmu.ui.resources.del_failed
import app.larmu.ui.resources.del_failedBody
import app.larmu.ui.resources.del_heroSub
import app.larmu.ui.resources.del_heroTitle
import app.larmu.ui.resources.del_noBlock
import app.larmu.ui.resources.del_ownedGroups
import app.larmu.ui.resources.del_pick
import app.larmu.ui.resources.del_reauthGo
import app.larmu.ui.resources.del_s1
import app.larmu.ui.resources.del_s1Sub
import app.larmu.ui.resources.del_s2
import app.larmu.ui.resources.del_s2Sub
import app.larmu.ui.resources.del_s3
import app.larmu.ui.resources.del_s3Sub
import app.larmu.ui.resources.del_s4
import app.larmu.ui.resources.del_s4Sub
import app.larmu.ui.resources.del_split
import app.larmu.ui.resources.del_splitB
import app.larmu.ui.resources.del_statusTitle
import app.larmu.ui.resources.del_title
import app.larmu.ui.resources.del_webToo
import app.larmu.ui.resources.del_what1
import app.larmu.ui.resources.del_what2
import app.larmu.ui.resources.del_what3
import app.larmu.ui.resources.del_what4
import app.larmu.ui.resources.own_autoTag
import app.larmu.ui.resources.own_notAvailable
import app.larmu.ui.resources.own_pickLabel
import app.larmu.ui.text.UiText
import app.larmu.ui.text.load
import app.larmu.ui.text.resolve
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import app.larmu.ui.together.Card
import app.larmu.ui.together.Divider
import app.larmu.ui.together.GlassList
import app.larmu.ui.together.ListRow
import app.larmu.ui.together.Note
import app.larmu.ui.together.RadioList
import app.larmu.ui.together.RadioOption
import app.larmu.ui.together.Rules
import app.larmu.ui.together.SectionTitle
import app.larmu.ui.together.label
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.rememberResourceEnvironment
import org.jetbrains.compose.resources.stringResource

/** Where the deletion stands on this screen (the status token lives only here: `del.webToo`). */
enum class DeleteStep { INTRO, FAILED, STATUS }

/** An owned group's hand-over as shown: who would get it ([to], picked or the automatic one) and who could be picked. */
private data class Handover(val group: GroupSummary, val to: GroupMember?, val picked: Boolean, val candidates: List<GroupMember>)

/**
 * 계정 삭제 (design/final `delete`, A8, D1, D8): what it does (what1–4), the groups I own and who gets each — the automatic
 * successor named, or one I pick, or archived when nobody can (it never blocks) — 먼저 내보내기, then a Google re-auth and the
 * request: every successor shown is sent explicitly, after checking they are still members (web W5). Then the four steps
 * (received · access revoked · server data within 7 days · offline devices when they connect); the progress shows on this
 * screen only — an account being deleted cannot sign in, on the web either (`del.webToo`). [onDone]: back to 오늘 signed out.
 */
@Composable
fun DeleteAccountScreen(onBack: () -> Unit, onExportFirst: () -> Unit, onDone: (UiText) -> Unit) {
    val ports = LocalPlatformPorts.current
    val guard = LocalOnlineGuard.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val resources = rememberResourceEnvironment()
    val type = LocalAppTypography.current
    val live = LocalLiveColors.current
    var step by rememberSaveable { mutableStateOf(DeleteStep.INTRO) }
    var reauth by rememberSaveable { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf<String?>(null) }
    val picks = remember { mutableStateMapOf<String, String>() }
    val owned = ports.groups.groups.collectAsStateWithLifecycle().value.orEmpty().filter { it.role == GroupRole.OWNER && !it.archived }
    var handovers by remember { mutableStateOf<List<Handover>>(emptyList()) }
    var reads by remember { mutableStateOf(0) }
    LaunchedEffect(owned.map { it.id }, reads) { handovers = owned.map { handover(ports, it, picks[it.id]) } }
    val bottom = WindowInsets.navigationBars.asPaddingValues(LocalDensity.current).calculateBottomPadding()
    // The request is in: back is 확인 (the account is gone from this device; there is nothing to go back to).
    ports.back.Handler(enabled = step == DeleteStep.STATUS) { onDone(UiText.of(Res.string.del_doneToast)) }
    if (step == DeleteStep.STATUS) {
        Column(Modifier.fillMaxSize()) {
            AppText(stringResource(Res.string.del_statusTitle), Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(start = Dimens.gutter, end = Dimens.gutter, top = 20.dp, bottom = 8.dp)
                .semantics { heading() }, style = type.titleM)
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = Dimens.gutter, end = Dimens.gutter, bottom = bottom + 32.dp)) {
                GlassList(Modifier.padding(top = 8.dp)) {
                    listOf(Triple(ApplyStatus.APPLIED, Res.string.del_s1, Res.string.del_s1Sub), Triple(ApplyStatus.APPLIED, Res.string.del_s2, Res.string.del_s2Sub),
                        Triple(ApplyStatus.SAVED, Res.string.del_s3, Res.string.del_s3Sub), Triple(ApplyStatus.QUEUED, Res.string.del_s4, Res.string.del_s4Sub)).forEachIndexed { i, (s, t, sub) ->
                        if (i > 0) Divider()
                        ListRow(stringResource(t), stringResource(sub), leading = { ApplyStatusIcon(s, label = null) })
                    }
                }
                Note(LarmuIcons.info, stringResource(Res.string.del_splitB), stringResource(Res.string.del_split), Modifier.padding(top = Dimens.section))
                AppText(stringResource(Res.string.del_webToo), Modifier.padding(start = 4.dp, end = 4.dp, top = 10.dp), style = type.label.copy(fontWeight = FontWeight(400)), color = live.ink2)
                LarmuButton(stringResource(Res.string.common_ok), { onDone(UiText.of(Res.string.del_doneToast)) }, Modifier.padding(top = Dimens.section).fillMaxWidth(), size = ButtonSize.LARGE)
            }
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        SubBar(stringResource(Res.string.del_title), onBack = onBack, navIcon = LarmuIcons.back, navLabel = stringResource(Res.string.a11y_back))
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = Dimens.gutter, end = Dimens.gutter, bottom = bottom + 32.dp)) {
            if (step == DeleteStep.FAILED) Note(LarmuIcons.wifiOff, stringResource(Res.string.del_failed) + " · ", stringResource(Res.string.del_failedBody), Modifier.padding(top = 8.dp))
            Column(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                // css `.big-ic.danger`: a 72dp chip circle, the icon in the danger colour.
                Box(Modifier.size(72.dp).background(LocalAppColors.current.chip, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(LarmuIcons.trash, contentDescription = null, size = 32.dp, tint = rememberColor(LocalAppColors.current.danger))
                }
                AppText(stringResource(Res.string.del_heroTitle), Modifier.padding(top = 10.dp).semantics { heading() }, style = type.titleM, textAlign = TextAlign.Center)
                AppText(stringResource(Res.string.del_heroSub), style = type.bodyS, color = live.ink2, textAlign = TextAlign.Center)
            }
            Card(Modifier.padding(top = Dimens.section)) {
                Rules(listOf(Res.string.del_what1, Res.string.del_what2, Res.string.del_what3, Res.string.del_what4).map { stringResource(it) })
            }
            if (handovers.isNotEmpty()) {
                SectionTitle(stringResource(Res.string.del_ownedGroups), modifier = Modifier.padding(top = Dimens.section))
                GlassList {
                    handovers.forEachIndexed { i, h ->
                        if (i > 0) Divider()
                        val sub = when {
                            h.to != null && h.picked -> LarmuText.del_toPicked(name = h.to.displayName).resolve()
                            h.to != null -> LarmuText.del_toSuccessor(name = h.to.displayName).resolve()
                            h.candidates.isNotEmpty() -> stringResource(Res.string.del_archiveCanPick)
                            else -> stringResource(Res.string.del_archive)
                        }
                        ListRow(h.group.name, sub, leading = { GroupOrb(h.group.color, h.group.id, 32.dp) }, trailing = {
                            if (h.candidates.isNotEmpty()) LarmuButton(stringResource(if (h.picked) Res.string.del_change else Res.string.del_pick), { picking = h.group.id },
                                kind = ButtonKind.GLASS, size = ButtonSize.SMALL, label = LarmuText.del_pickA11y(name = h.group.name).resolve())
                        })
                    }
                }
                AppText(stringResource(Res.string.del_noBlock), Modifier.padding(start = 4.dp, end = 4.dp, top = 10.dp), style = type.label.copy(fontWeight = FontWeight(400)), color = live.ink2)
            }
            LarmuButton(stringResource(Res.string.del_exportFirst), onExportFirst, Modifier.padding(top = Dimens.section).fillMaxWidth(), kind = ButtonKind.GLASS,
                size = ButtonSize.LARGE, icon = LarmuIcons.download)
            LarmuButton(stringResource(Res.string.del_reauthGo), { if (guard.requireOnline()) reauth = true }, Modifier.padding(top = 10.dp).fillMaxWidth(),
                kind = ButtonKind.DANGER_SOLID, size = ButtonSize.LARGE) // design `del-go`: btn-danger-solid
        }
    }
    val pickingGroup = handovers.firstOrNull { it.group.id == picking }
    PickSheet(pickingGroup, onPick = { id -> picks[pickingGroup!!.group.id] = id; picking = null; reads++ }, onClose = { picking = null })
    ReauthSheet(reauth, export = false, onClose = { reauth = false }) {
        reauth = false
        scope.launch {
            // Web W5: the successors shown are sent explicitly, each checked to be a member right before the request.
            val now = owned.map { handover(ports, it, picks[it.id]) }
            if (now.map { it.to?.userId } != handovers.map { it.to?.userId }) {
                handovers = now
                snackbar.show(UiText.of(Res.string.own_notAvailable).load(resources))
                return@launch
            }
            step = when (ports.rights.requestDeletion(now.mapNotNull { h -> h.to?.let { h.group.id to it.userId } }.toMap())) {
                RightsResult.Done -> DeleteStep.STATUS
                RightsResult.NeedsReauth -> { reauth = true; DeleteStep.INTRO }
                else -> DeleteStep.FAILED
            }
        }
    }
}

/** Who gets [g] now: the picked member while still there, else the server's automatic successor, else nobody (archived). */
private suspend fun handover(ports: app.larmu.ui.platform.PlatformPorts, g: GroupSummary, picked: String?): Handover {
    val members = (ports.groups.group(g.id) as? GroupResult.Ok)?.value?.members.orEmpty().filter { !it.me }
    val chosen = picked?.let { id -> members.firstOrNull { it.userId == id } }
    val auto = (ports.groups.successor(g.id) as? GroupResult.Ok)?.value?.let { id -> members.firstOrNull { it.userId == id } }
    return Handover(g, chosen ?: auto, chosen != null, members)
}

/** design `SH.transfer` purpose delete: the new Owner for one group (the automatic one marked). */
@Composable
private fun PickSheet(h: Handover?, onPick: (String) -> Unit, onClose: () -> Unit) {
    val title = stringResource(Res.string.own_pickLabel)
    LarmuBottomSheet(h != null, onClose, title) {
        val shown = h ?: return@LarmuBottomSheet
        var pick by rememberSaveable(shown.group.id) { mutableStateOf(shown.to?.userId) }
        val autoTag = stringResource(Res.string.own_autoTag)
        SheetTitle(shown.group.name + " · " + title)
        RadioList(shown.candidates.map { m ->
            RadioOption(m.userId, m.displayName, stringResource(m.role.label) + if (m.userId == shown.to?.userId && !shown.picked) " · $autoTag" else "") {
                GroupOrb(shown.group.color, shown.group.id, 32.dp, text = m.initial)
            }
        }, pick, { pick = it })
        SheetActions {
            LarmuButton(stringResource(Res.string.common_ok), { pick?.let(onPick) }, Modifier.fillMaxWidth(), size = ButtonSize.LARGE, enabled = pick != null)
            LarmuButton(stringResource(Res.string.common_cancel), onClose, Modifier.fillMaxWidth(), kind = ButtonKind.TEXT)
        }
    }
}
