package app.larmu.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.larmu.shared.domain.ActionType
import app.larmu.ui.app.LocalOnlineGuard
import app.larmu.ui.app.LocalSnackbar
import app.larmu.ui.app.LocalWallClock
import app.larmu.ui.app.system
import app.larmu.ui.components.ButtonKind
import app.larmu.ui.components.ButtonSize
import app.larmu.ui.components.DialogAction
import app.larmu.ui.components.DialogText
import app.larmu.ui.components.LarmuBottomSheet
import app.larmu.ui.components.LarmuButton
import app.larmu.ui.components.LarmuDialog
import app.larmu.ui.components.LarmuSegmented
import app.larmu.ui.components.LarmuSwitch
import app.larmu.ui.components.SheetText
import app.larmu.ui.components.SheetTitle
import app.larmu.ui.components.SubBar
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.components.MetaText
import app.larmu.ui.components.MetaRow
import app.larmu.ui.editor.TimeZoneSheet
import app.larmu.ui.editor.utcOffsetText
import app.larmu.ui.format.rememberTimeFormat
import app.larmu.ui.format.zoneText
import app.larmu.ui.groups.GroupOrb
import app.larmu.ui.icons.Icon
import app.larmu.ui.icons.LarmuIcons
import app.larmu.ui.platform.AppPrefs
import app.larmu.ui.platform.GroupResult
import app.larmu.ui.platform.LarmuLinks
import app.larmu.ui.platform.LocalPlatformPorts
import app.larmu.ui.platform.RevocationIssue
import app.larmu.ui.platform.VolumeKeyAction
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.rev_refused
import app.larmu.ui.resources.a11y_back
import app.larmu.ui.resources.act_dismiss
import app.larmu.ui.resources.act_snooze
import app.larmu.ui.resources.app_editor_saveFailed
import app.larmu.ui.resources.app_legal_terms
import app.larmu.ui.resources.common_cancel
import app.larmu.ui.resources.common_startAccount
import app.larmu.ui.resources.data_title
import app.larmu.ui.resources.dev_this
import app.larmu.ui.resources.draft_whenOnline
import app.larmu.ui.contract.LarmuLanguages
import app.larmu.ui.text.joinedList
import app.larmu.ui.text.LanguageTags
import app.larmu.ui.resources.allStringResources
import app.larmu.ui.resources.logout_confirm
import app.larmu.ui.resources.logout_pendingTitle
import app.larmu.ui.resources.offline_write
import app.larmu.ui.resources.rev_consent
import app.larmu.ui.resources.rev_receive
import app.larmu.ui.resources.rev_sharing
import app.larmu.ui.resources.set_contact
import app.larmu.ui.resources.set_data
import app.larmu.ui.resources.set_defaultOff
import app.larmu.ui.resources.set_devRing
import app.larmu.ui.resources.set_devices
import app.larmu.ui.resources.set_display
import app.larmu.ui.resources.set_h12
import app.larmu.ui.resources.set_h24
import app.larmu.ui.resources.set_lang
import app.larmu.ui.resources.set_langNote
import app.larmu.ui.resources.set_loggedOut
import app.larmu.ui.resources.set_logout
import app.larmu.ui.resources.set_policy
import app.larmu.ui.resources.set_ready
import app.larmu.ui.resources.set_remote
import app.larmu.ui.resources.set_remoteNone
import app.larmu.ui.resources.set_revokeNote
import app.larmu.ui.resources.set_share
import app.larmu.ui.resources.set_support
import app.larmu.ui.resources.set_theme
import app.larmu.ui.resources.set_themeDark
import app.larmu.ui.resources.set_themeSky
import app.larmu.ui.resources.set_timeFmt
import app.larmu.ui.resources.set_title
import app.larmu.ui.resources.set_tz
import app.larmu.ui.resources.set_unsent
import app.larmu.ui.resources.set_unsentNote
import app.larmu.ui.resources.set_volDismiss
import app.larmu.ui.resources.set_volKeys
import app.larmu.ui.resources.ready_autostart
import app.larmu.ui.resources.ready_background
import app.larmu.ui.resources.app_desk_quit
import app.larmu.ui.resources.app_desk_secretsFile
import app.larmu.ui.resources.app_desk_update
import app.larmu.ui.resources.app_desk_updateHow
import app.larmu.ui.resources.set_volNone
import app.larmu.ui.resources.set_volSnooze
import app.larmu.ui.resources.set_week
import app.larmu.ui.resources.tg_notSharing
import app.larmu.ui.resources.tg_sharing
import app.larmu.ui.resources.week_help
import app.larmu.ui.text.UiText
import app.larmu.ui.text.load
import app.larmu.ui.text.resolve
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import app.larmu.ui.theme.ThemeMode
import app.larmu.ui.together.Card
import app.larmu.ui.together.Divider
import app.larmu.ui.together.GlassList
import app.larmu.ui.together.ListRow
import app.larmu.ui.together.Note
import app.larmu.ui.together.SignInPolicyLinks
import app.larmu.ui.together.rememberLinkOpener
import app.larmu.ui.together.shownLanguageTag
import app.larmu.ui.together.RadioList
import app.larmu.ui.together.RadioOption
import app.larmu.ui.together.SectionTitle
import app.larmu.ui.together.ShareSheet
import app.larmu.ui.resources.about_licenses
import kotlinx.coroutines.launch
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.rememberResourceEnvironment
import org.jetbrains.compose.resources.stringResource

/**
 * 계정·설정 (design/final `settings`, A8): the account (or how to start one), 언어와 표시 (language, week start, 12/24, the
 * new alarms' zone, theme — none changes when alarms ring), 기기와 울림 (devices, readiness, what the volume keys do while
 * ringing), my responses shared per group and what others may do to my alarms (signed in), revocations not sent yet,
 * 내 데이터, who runs it, 로그아웃. The region format follows the system here (`set.langNote`).
 */
@Composable
fun SettingsScreen(
    readinessIssues: Int,
    onBack: () -> Unit,
    onStartAccount: () -> Unit,
    onDevices: () -> Unit,
    onReadiness: () -> Unit,
    onData: () -> Unit,
    onAlarm: (String) -> Unit,
    onLicenses: () -> Unit = {},
    onSignedOut: (UiText) -> Unit,
) {
    val ports = LocalPlatformPorts.current
    val prefs = ports.settings.prefs.collectAsStateWithLifecycle().value
    val account = ports.account.account.collectAsStateWithLifecycle().value
    val groups = ports.groups.groups.collectAsStateWithLifecycle().value.orEmpty()
    val alarms = ports.alarms.alarms.collectAsStateWithLifecycle().value.orEmpty()
    val devices = ports.devices.devices.collectAsStateWithLifecycle().value
    val issues = ports.pending.revocations.collectAsStateWithLifecycle().value
    LifecycleResumeEffect(ports.pending, ports.devices) {
        ports.pending.refresh()
        ports.devices.refresh()
        onPauseOrDispose { }
    }
    val type = LocalAppTypography.current
    val live = LocalLiveColors.current
    val wall = LocalWallClock.current.value
    val format = rememberTimeFormat()
    val guard = LocalOnlineGuard.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val resources = rememberResourceEnvironment()
    val openLink = rememberLinkOpener()
    val language = shownLanguageTag()
    var sheet by rememberSaveable { mutableStateOf<String?>(null) } // "lang" · "week" · "tz" · "share:<groupId>"
    var logout by rememberSaveable { mutableStateOf<Pair<Long, Long>?>(null) }
    val update: ((AppPrefs) -> AppPrefs) -> Unit = ports.settings::updatePrefs
    val bottom = WindowInsets.navigationBars.asPaddingValues(LocalDensity.current).calculateBottomPadding()
    Column(Modifier.fillMaxSize()) {
        SubBar(stringResource(Res.string.set_title), onBack = onBack, navIcon = LarmuIcons.back, navLabel = stringResource(Res.string.a11y_back))
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = Dimens.gutter, end = Dimens.gutter, bottom = bottom + 32.dp)) {
            if (account != null) {
                GlassList(Modifier.padding(top = 8.dp)) {
                    ListRow(account.displayName, account.maskedEmail, leading = { GroupOrb(0, account.accountId, 44.dp, text = account.initial) })
                }
            } else {
                LarmuButton(stringResource(Res.string.common_startAccount), onStartAccount, Modifier.padding(top = 8.dp).fillMaxWidth()) // copy-diet: the action alone
                SignInPolicyLinks(Modifier.padding(top = 8.dp))
            }

            SectionTitle(stringResource(Res.string.set_display), modifier = Modifier.padding(top = Dimens.section), help = listOf(stringResource(Res.string.set_langNote)))
            GlassList {
                ListRow(stringResource(Res.string.set_lang), languageName(shownLanguage(prefs.language)), onClick = { sheet = "lang" },
                    leading = { Icon(LarmuIcons.globe, contentDescription = null, size = 22.dp) })
                Divider()
                val first = ports.localeFormat.system.firstDayOfWeek()
                ListRow(stringResource(Res.string.set_week), if (prefs.weekStart == null) LarmuText.week_auto(day = ports.localeFormat.weekdayLong(first)).resolve()
                    else ports.localeFormat.weekdayLong(prefs.weekStart), onClick = { sheet = "week" }, leading = { Icon(LarmuIcons.calendar, contentDescription = null, size = 22.dp) })
                Divider()
                val h24 = format.h24
                SegRow(LarmuIcons.clock, stringResource(Res.string.set_timeFmt), format.text(LocalTime(19, 30)), // one example (copy-diet 3 B)
                    listOf(stringResource(Res.string.set_h24), stringResource(Res.string.set_h12)), if (h24) 0 else 1) { i -> update { it.copy(h24 = i == 0) } }
                Divider()
                val zone = prefs.defaultZone ?: wall.zone.id
                ListRow(stringResource(Res.string.set_tz), zoneText(zone) + " (" + utcOffsetText(zone, wall.now) + ")", onClick = { sheet = "tz" }, // city (UTC); the ID is in the sheet
                    leading = { Icon(LarmuIcons.tz, contentDescription = null, size = 22.dp) })
                Divider()
                val dark = (prefs.theme ?: ThemeMode.FOLLOW_SKY) == ThemeMode.ALWAYS_DARK
                SegRow(LarmuIcons.moon, stringResource(Res.string.set_theme), null,
                    listOf(stringResource(Res.string.set_themeSky), stringResource(Res.string.set_themeDark)), if (dark) 1 else 0) { i ->
                    update { it.copy(theme = if (i == 1) ThemeMode.ALWAYS_DARK else ThemeMode.FOLLOW_SKY) }
                }
            }

            SectionTitle(stringResource(Res.string.set_devRing), modifier = Modifier.padding(top = Dimens.section))
            GlassList {
                val sub = if (devices?.signedIn == true) LarmuText.dev_count(n = devices.active, max = devices.limit).resolve() else stringResource(Res.string.dev_this)
                ListRow(stringResource(Res.string.set_devices), sub, onClick = onDevices, leading = { Icon(LarmuIcons.phone, contentDescription = null, size = 22.dp) })
                Divider()
                ListRow(stringResource(Res.string.set_ready), if (readinessIssues > 0) LarmuText.ready_stripIssue(n = readinessIssues).resolve() else null,
                    onClick = onReadiness, leading = { Icon(LarmuIcons.shield, contentDescription = null, size = 22.dp) })
                // What the volume keys do while ringing is a phone's (M10 review 2-9: a PC has none to press on the ring).
                if (ports.settings.desktop == null) {
                    Divider()
                    Column(Modifier.padding(start = 18.dp, end = 16.dp, top = 12.dp, bottom = 14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            Icon(LarmuIcons.volume, contentDescription = null, size = 22.dp)
                            AppText(stringResource(Res.string.set_volKeys), style = type.body.copy(fontWeight = FontWeight(550)))
                        }
                        val label = stringResource(Res.string.set_volKeys)
                        LarmuSegmented(listOf(stringResource(Res.string.set_volNone), stringResource(Res.string.set_volSnooze), stringResource(Res.string.set_volDismiss)),
                            prefs.volumeKeys.ordinal, { i -> update { it.copy(volumeKeys = VolumeKeyAction.entries[i]) } },
                            Modifier.padding(top = 10.dp).widthIn(max = 240.dp).fillMaxWidth().semantics { contentDescription = label })
                    }
                }
            }

            ports.settings.desktop?.let { desk -> DesktopSection(desk) }

            if (account != null && groups.isNotEmpty()) {
                SectionTitle(stringResource(Res.string.set_share), stringResource(Res.string.set_defaultOff), Modifier.padding(top = Dimens.section))
                GlassList {
                    groups.forEachIndexed { i, g ->
                        if (i > 0) Divider()
                        ListRow(g.name, stringResource(if (g.shareResponse) Res.string.tg_sharing else Res.string.tg_notSharing),
                            leading = { GroupOrb(g.color, g.id, 32.dp) },
                            trailing = {
                                LarmuSwitch(g.shareResponse, { on ->
                                    if (on) { if (guard.requireOnline()) sheet = "share:${g.id}" }
                                    else scope.launch { share(ports, g.id, false)?.let { snackbar.show(it.load(resources)) } }
                                }, contentDescription = LarmuText.set_shareIn(name = g.name).resolve())
                            })
                    }
                }
                SectionTitle(stringResource(Res.string.set_remote), stringResource(Res.string.set_defaultOff), Modifier.padding(top = Dimens.section))
                val allowed = alarms.filter { it.remoteAllowed.isNotEmpty() }
                GlassList {
                    if (allowed.isEmpty()) ListRow(stringResource(Res.string.set_remoteNone),
                        leading = { Icon(LarmuIcons.shield, contentDescription = null, size = 22.dp) })
                    val dismiss = stringResource(Res.string.act_dismiss)
                    val snooze = stringResource(Res.string.act_snooze)
                    allowed.forEachIndexed { i, a ->
                        if (i > 0) Divider()
                        val what = listOfNotNull(dismiss.takeIf { ActionType.DISMISS in a.remoteAllowed }, snooze.takeIf { ActionType.SNOOZE in a.remoteAllowed })
                        ListRow(a.title, joinedList(what), onClick = { onAlarm(a.id) }, leading = { Icon(LarmuIcons.users, contentDescription = null, size = 22.dp) })
                    }
                }
                Hint(stringResource(Res.string.set_revokeNote))
            }

            if (issues.isNotEmpty()) {
                SectionTitle(stringResource(Res.string.set_unsent), modifier = Modifier.padding(top = Dimens.section))
                GlassList {
                    issues.forEachIndexed { i, issue ->
                        if (i > 0) Divider()
                        ListRow(stringResource(issue.kind.label), issueTarget(issue, alarms, groups, devices) + "\n" + issueState(issue), // what, then where it stands
                            leading = { Icon(if (issue.refused != null) LarmuIcons.alert else LarmuIcons.sync, contentDescription = null, size = 22.dp) })
                    }
                }
                Hint(stringResource(Res.string.set_unsentNote))
            }

            SectionTitle(stringResource(Res.string.set_data), modifier = Modifier.padding(top = Dimens.section))
            GlassList {
                ListRow(stringResource(Res.string.data_title), onClick = onData, leading = { Icon(LarmuIcons.eye, contentDescription = null, size = 22.dp) })
            }

            SectionTitle(stringResource(Res.string.set_support), modifier = Modifier.padding(top = Dimens.section))
            GlassList {
                // The policies on the web and a mail to the operator (docs/legal); the address shows, for when no mail app opens.
                ListRow(stringResource(Res.string.set_contact), LarmuLinks.CONTACT_EMAIL, onClick = { openLink(LarmuLinks.CONTACT) },
                    leading = { Icon(LarmuIcons.send, contentDescription = null, size = 22.dp) })
                Divider()
                ListRow(stringResource(Res.string.app_legal_terms), onClick = { openLink(LarmuLinks.terms(language)) },
                    leading = { Icon(LarmuIcons.link, contentDescription = null, size = 22.dp) })
                Divider()
                ListRow(stringResource(Res.string.set_policy), onClick = { openLink(LarmuLinks.privacy(language)) },
                    leading = { Icon(LarmuIcons.link, contentDescription = null, size = 22.dp) })
                Divider()
                ListRow(stringResource(Res.string.about_licenses), onClick = onLicenses, leading = { Icon(LarmuIcons.link, contentDescription = null, size = 22.dp) })
            }

            if (account != null) {
                LarmuButton(stringResource(Res.string.set_logout), {
                    scope.launch {
                        val check = ports.pending.logoutCheck()
                        if (check.drafts > 0 || check.revocations > 0) logout = check.drafts to check.revocations
                        else signOut(ports, onSignedOut, snackbar, resources)
                    }
                }, Modifier.padding(top = Dimens.section).align(Alignment.CenterHorizontally), kind = ButtonKind.GLASS, icon = LarmuIcons.logout)
            }
            val version = ports.settings.appVersion
            MetaRow(Modifier.fillMaxWidth().padding(top = Dimens.section), center = true) {
                MetaText("Larmu")
                if (version.isNotEmpty()) MetaText(LarmuText.set_versionN(v = version).resolve())
            }
        }
    }

    LanguageSheet(sheet == "lang", shownLanguage(prefs.language), { tag -> sheet = null; update { it.copy(language = tag) } }) { sheet = null }
    WeekSheet(sheet == "week", prefs.weekStart, { day -> sheet = null; update { it.copy(weekStart = day) } }) { sheet = null }
    TimeZoneSheet(sheet == "tz", prefs.defaultZone ?: wall.zone.id, wall.zone.id, wall.now, { id -> sheet = null; update { it.copy(defaultZone = id.takeIf { z -> z != wall.zone.id }) } }) { sheet = null }
    val sharing = sheet?.removePrefix("share:")?.takeIf { sheet?.startsWith("share:") == true }
    val sharingGroup = groups.firstOrNull { it.id == sharing }
    ShareSheet(sharingGroup != null, sharingGroup?.name.orEmpty(), onYes = {
        val id = sharingGroup?.id ?: return@ShareSheet
        sheet = null
        scope.launch { share(ports, id, true)?.let { snackbar.show(it.load(resources)) } }
    }, onClose = { sheet = null })
    val pending = logout
    LarmuDialog(
        visible = pending != null,
        onDismissRequest = { logout = null },
        title = stringResource(Res.string.logout_pendingTitle),
        text = {
            val (drafts, revokes) = pending ?: (0L to 0L)
            DialogText(when {
                drafts > 0 && revokes > 0 -> LarmuText.logout_pendingBody(revokes = revokes.toInt(), drafts = drafts.toInt())
                revokes > 0 -> LarmuText.logout_pendingRevokes(revokes = revokes.toInt())
                else -> LarmuText.logout_pendingDrafts(drafts = drafts.toInt())
            }.resolve())
        },
        confirm = DialogAction(stringResource(if ((pending?.first ?: 0) > 0) Res.string.logout_confirm else Res.string.set_logout), {
            logout = null
            scope.launch { signOut(ports, onSignedOut, snackbar, resources) }
        }, destructive = true),
        dismiss = DialogAction(stringResource(Res.string.common_cancel), { logout = null }),
    )
}

private suspend fun share(ports: app.larmu.ui.platform.PlatformPorts, groupId: String, on: Boolean): UiText? =
    when (ports.groups.setSharing(groupId, on)) {
        is GroupResult.Ok -> null
        GroupResult.NeedsConnection -> UiText.of(Res.string.offline_write)
        else -> UiText.of(Res.string.app_editor_saveFailed)
    }

private suspend fun signOut(ports: app.larmu.ui.platform.PlatformPorts, onSignedOut: (UiText) -> Unit, snackbar: app.larmu.ui.components.LarmuSnackbarState,
                            resources: org.jetbrains.compose.resources.ResourceEnvironment) {
    if (ports.account.signOut()) onSignedOut(UiText.of(Res.string.set_loggedOut))
    else snackbar.show(UiText.of(Res.string.app_editor_saveFailed).load(resources))
}

/** css `.row` with a segmented control at its end (시간 형식 · 테마). */
@Composable
private fun SegRow(icon: app.larmu.ui.icons.LarmuIcon, title: String, sub: String?, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val type = LocalAppTypography.current
    Column(Modifier.padding(start = 18.dp, end = 16.dp, top = 12.dp, bottom = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(icon, contentDescription = null, size = 22.dp)
            Column(Modifier.weight(1f)) {
                AppText(title, style = type.body.copy(fontWeight = FontWeight(550)))
                if (sub != null) AppText(sub, style = type.caption.copy(fontWeight = FontWeight(400)), color = LocalLiveColors.current.ink2)
            }
        }
        // css `.row .seg { max-width: 240px }`.
        LarmuSegmented(options, selected, onSelect, Modifier.padding(top = 10.dp).widthIn(max = 240.dp).fillMaxWidth().semantics { contentDescription = title })
    }
}

@Composable
private fun Hint(text: String) {
    AppText(text, Modifier.padding(start = 4.dp, end = 4.dp, top = 10.dp), style = LocalAppTypography.current.label.copy(fontWeight = FontWeight(400)),
        color = LocalLiveColors.current.ink2)
}

/** The language the screens show: the chosen one, else the system's when the app has it, else English (`lang.note`). */
private fun shownLanguage(chosen: String?): String = LanguageTags.resolve(chosen ?: Locale.current.toLanguageTag()) ?: "en"

/**
 * `lang.native.<id>`: the native name, then its name in the language shown (languages.json lists them, strings.mjs checks).
 * The pseudo-locale of drafts builds has no such string: its own name.
 */
@Composable
private fun languageName(id: String): String =
    Res.allStringResources["lang_native_" + id.replace('-', '_')]?.let { stringResource(it) } ?: LarmuLanguages.byId(id)?.native ?: id

/** design `SH.lang`: the app's languages (languages.json, shipped), and what happens to others. */
@Composable
private fun LanguageSheet(visible: Boolean, current: String, onPick: (String) -> Unit, onClose: () -> Unit) {
    val title = stringResource(Res.string.set_lang)
    LarmuBottomSheet(visible, onClose, title) {
        SheetTitle(title)
        RadioList(AppPrefs.LANGUAGES.map { RadioOption(it, languageName(it), null) }, current, onPick)
    }
}

/** design `SH.week`: the region's default, Sunday, Monday or Saturday. */
@Composable
private fun WeekSheet(visible: Boolean, current: DayOfWeek?, onPick: (DayOfWeek?) -> Unit, onClose: () -> Unit) {
    val ports = LocalPlatformPorts.current
    val title = stringResource(Res.string.set_week)
    LarmuBottomSheet(visible, onClose, title) {
        SheetTitle(title)
        val regionDay = ports.localeFormat.system.firstDayOfWeek() // the region's own, whatever is set here
        val days = listOf(DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.SATURDAY)
        RadioList(listOf(RadioOption("auto", LarmuText.week_auto(day = ports.localeFormat.weekdayLong(regionDay)).resolve(), null)) +
            days.map { RadioOption(it.name, ports.localeFormat.weekdayLong(it), null) }, current?.name ?: "auto", { id -> onPick(if (id == "auto") null else DayOfWeek.valueOf(id)) })
        SheetText(stringResource(Res.string.week_help), Modifier.padding(top = 12.dp))
    }
}

private val RevocationIssue.Kind.label: StringResource get() = when (this) {
    RevocationIssue.Kind.CONSENT -> Res.string.rev_consent
    RevocationIssue.Kind.RECEIVE -> Res.string.rev_receive
    RevocationIssue.Kind.SHARING -> Res.string.rev_sharing
}

@Composable
private fun issueTarget(issue: RevocationIssue, alarms: List<app.larmu.ui.platform.AlarmItem>, groups: List<app.larmu.ui.platform.GroupSummary>,
                        devices: app.larmu.ui.platform.DeviceOverview?): String = when (issue.kind) {
    RevocationIssue.Kind.CONSENT -> alarms.firstOrNull { it.id == issue.target }?.title
    RevocationIssue.Kind.SHARING -> groups.firstOrNull { it.id == issue.target }?.name
    RevocationIssue.Kind.RECEIVE -> devices?.devices?.firstOrNull { it.id == issue.target }?.let { if (it.current) stringResource(Res.string.dev_this) else it.name }
} ?: "—"

/**
 * s1-verification 10 item 4: no answer (offline, timeout) is not an error — 연결되면 보내요; a refusal is, with what to do;
 * anything else is being sent again.
 */
@Composable
private fun issueState(issue: RevocationIssue): String = when {
    issue.refused != null -> stringResource(Res.string.rev_refused) // the HTTP code is the diagnostics', not the user's
    issue.status == null -> stringResource(Res.string.draft_whenOnline)
    else -> LarmuText.rev_retrying(n = issue.attempts.toInt()).resolve()
}

/**
 * The desktop app's switches (M10 L10): a newer version and how to get it (plan §6.1, only while there is one), ring with the
 * window closed, start at login, where the sign-in is kept without a keyring, and quit.
 */
@Composable
private fun DesktopSection(desk: app.larmu.ui.platform.DesktopSettings) {
    val keep = desk.keepRunning.collectAsStateWithLifecycle().value
    val auto = desk.autostart.collectAsStateWithLifecycle().value
    val newVersion = desk.newVersion.collectAsStateWithLifecycle().value
    val background = stringResource(Res.string.ready_background)
    val autostart = stringResource(Res.string.ready_autostart)
    GlassList(Modifier.padding(top = 12.dp)) {
        if (newVersion != null) {
            ListRow(stringResource(Res.string.app_desk_update), sub = stringResource(Res.string.app_desk_updateHow),
                leading = { Icon(LarmuIcons.download, contentDescription = null, size = 22.dp) })
            Divider()
        }
        ListRow(background, leading = { Icon(LarmuIcons.alarm, contentDescription = null, size = 22.dp) },
            trailing = { LarmuSwitch(keep, { desk.setKeepRunning(it) }, contentDescription = background) })
        if (desk.autostartAvailable) {
            Divider()
            ListRow(autostart, leading = { Icon(LarmuIcons.sunrise, contentDescription = null, size = 22.dp) },
                trailing = { LarmuSwitch(auto, { desk.setAutostart(it) }, contentDescription = autostart) })
        }
        if (desk.secretsInFile) {
            Divider()
            ListRow(stringResource(Res.string.app_desk_secretsFile), leading = { Icon(LarmuIcons.lock, contentDescription = null, size = 22.dp) })
        }
        Divider()
        ListRow(stringResource(Res.string.app_desk_quit), onClick = { desk.quit() }, leading = { Icon(LarmuIcons.logout, contentDescription = null, size = 22.dp) })
    }
}
