package app.larmu.ui.platform

import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.DraftContent
import app.larmu.shared.protocol.GroupRole
import kotlin.time.Duration.Companion.hours
import app.larmu.shared.domain.ScheduleRule
import kotlinx.datetime.Clock
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.toJavaLocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import app.larmu.ui.text.LanguageTags

/**
 * Fake ports for the desktop Compose UI tests (test source set only since M10 L5: the desktop app has real ports, and
 * checkDesktopBoundary proves none of these is packaged). Nothing here schedules or rings.
 */
class PreviewPorts(
    override val engine: EnginePort = PreviewEngine(),
    override val alarms: AlarmsPort = PreviewAlarms(),
    override val participation: ParticipationPort = PreviewParticipation(alarms as? PreviewAlarms),
    override val groups: GroupsPort = PreviewGroups(),
    override val schedules: GroupSchedulePort = PreviewSchedules(alarms = alarms as? PreviewAlarms),
    override val history: HistoryPort = PreviewHistory(),
    override val devices: DevicesPort = PreviewDevices(),
    override val rights: RightsPort = PreviewRights(),
    override val pending: PendingPort = PreviewPending(),
    override val permissions: PermissionPort = PreviewPermissions(),
    override val auth: AuthPort = object : AuthPort {
        override suspend fun signInWithGoogle(): AuthResult = AuthResult.Cancelled
    },
    override val share: SharePort = object : SharePort {
        override fun shareText(text: String) = Unit
    },
    override val files: FileSavePort = object : FileSavePort {
        override suspend fun save(suggestedName: String, mimeType: String, bytes: ByteArray) = false
    },
    override val back: BackPort = object : BackPort {
        @Composable override fun Handler(enabled: Boolean, onBack: () -> Unit) = Unit
    },
    override val glass: GlassCapability = object : GlassCapability {
        override fun blurAvailable() = false
    },
    override val haptics: Haptics = object : Haptics {
        override fun perform(kind: HapticKind) = Unit
    },
    override val localeFormat: LocaleFormat = PreviewLocaleFormat(),
    override val connectivity: ConnectivityPort = object : ConnectivityPort {
        override val online = MutableStateFlow(true)
    },
    override val account: AccountPort = object : AccountPort {
        override val account = MutableStateFlow<AccountSummary?>(null)
    },
    override val settings: AppSettingsPort = PreviewSettings(),
    override val conflicts: ConflictPort = ConflictPort.None,
    /** The desktop's AWT browser and mail app (DesktopLinkPort without xdg-open, so a test never starts one); tests pass one that records. */
    override val links: LinkPort = DesktopLinkPort(DesktopLinkPort.newScope(), xdgOpen = { null }),
) : PlatformPorts

/**
 * Alarms kept in memory. The switch flips [AlarmItem.enabled]; the next ring after switching on comes from [nextWhenOn]
 * (the engine's job on a device), switching off clears it. [refreshes] counts [refresh] calls.
 */
class PreviewAlarms(initial: List<AlarmItem>? = emptyList(), private val nextWhenOn: (AlarmItem) -> NextRing? = { it.next }) : AlarmsPort {
    val state = MutableStateFlow(initial)
    override val alarms: StateFlow<List<AlarmItem>?> = state
    var refreshes = 0
        private set

    /** What the editor saved, by alarm ID (the editable side the list does not carry). */
    val edits = mutableMapOf<String, AlarmEdit>()
    val saved = mutableListOf<AlarmEdit>()
    private var nextId = 1

    override suspend fun editable(alarmId: String): AlarmEdit? = edits[alarmId] ?: state.value?.firstOrNull { it.id == alarmId && it.group == null }?.let {
        AlarmEdit(it.id, it.title, ScheduleRule(it.time, it.weekdays, it.zoneId, LocalDate(2026, 10, 1), enabled = it.enabled))
    }

    /** Saved as is; the next ring is [nextOf] (a device engine plans it). */
    var nextOf: (AlarmEdit) -> NextRing? = { null }

    override suspend fun savePersonal(edit: AlarmEdit): AlarmItem? {
        saved += edit
        val id = edit.alarmId ?: "00000000-0000-4000-8000-${(nextId++).toString().padStart(12, '0')}"
        edits[id] = edit.copy(alarmId = id)
        val item = AlarmItem(id, edit.title, edit.rule.localTime, edit.rule.weekdays, edit.rule.zoneId, edit.rule.enabled,
            next = if (edit.rule.enabled) nextOf(edit) else null)
        val list = state.value.orEmpty()
        state.value = if (list.any { it.id == id }) list.map { if (it.id == id) item else it } else list + item
        return item
    }

    override suspend fun delete(alarmId: String): Boolean {
        val list = state.value ?: return false
        if (list.none { it.id == alarmId }) return false
        state.value = list.filterNot { it.id == alarmId }
        edits -= alarmId
        return true
    }

    override fun refresh() { refreshes++ }

    override suspend fun setEnabled(alarmId: String, enabled: Boolean): AlarmItem? {
        val list = state.value ?: return null
        val index = list.indexOfFirst { it.id == alarmId }.takeIf { it >= 0 } ?: return null
        val updated = list[index].let { it.copy(enabled = enabled, next = if (enabled) nextWhenOn(it) else null) }
        state.value = list.toMutableList().also { it[index] = updated }
        return updated
    }
}

/**
 * java.time with the JVM default locale (what Compose MP strings follow on desktop). Desktop has no CLDR skeletons in
 * JDK 17, so the two date styles use the patterns Android's skeletons give for ko and en; M10 revisits this.
 */
class PreviewLocaleFormat(private val h24: Boolean = true, private val firstDay: DayOfWeek = DayOfWeek.SUNDAY) : LocaleFormat {
    override fun is24Hour() = h24
    override fun firstDayOfWeek() = firstDay

    override fun formatDate(date: LocalDate, style: DateStyle): String {
        val locale = Locale.getDefault()
        val (long, short) = DATE_PATTERNS.getValue(LanguageTags.resolve(locale.toLanguageTag(), DATE_PATTERNS.keys) ?: "en")
        val pattern = when (style) {
            DateStyle.WEEKDAY_LONG -> long
            DateStyle.WEEKDAY_SHORT -> short
        }
        return DateTimeFormatter.ofPattern(pattern, locale).format(date.toJavaLocalDate())
    }

    companion object {
        /** The desktop app's table ([DesktopLocaleFormat.DATE_PATTERNS]): previews and tests format as the app does. */
        val DATE_PATTERNS: Map<String, Pair<String, String>> get() = DesktopLocaleFormat.DATE_PATTERNS
    }

    override fun weekdayShort(day: DayOfWeek): String = java.time.DayOfWeek.of(day.isoDayNumber).getDisplayName(TextStyle.SHORT, Locale.getDefault())

    override fun weekdayLong(day: DayOfWeek): String = java.time.DayOfWeek.of(day.isoDayNumber).getDisplayName(TextStyle.FULL, Locale.getDefault())

    override fun zoneName(zoneId: String): String = zoneId.substringAfterLast('/').replace('_', ' ')

    override fun countryName(code: String): String =
        runCatching { Locale.Builder().setRegion(code).build().getDisplayCountry(Locale.getDefault()) }.getOrNull()?.ifBlank { null } ?: code
}

/**
 * No engine on desktop until M10: readiness is whatever [states] says (all fine by default), a test ring is only
 * recorded ([testRings]) and [ended] plays back a finished one; [answers] keeps what was answered.
 */
class PreviewEngine(
    var states: Map<ReadinessIssue, ReadinessState> = ReadinessIssue.PHONE.associateWith { ReadinessState.OK },
    private val clock: Clock = Clock.System,
) : EnginePort {
    val testRings = mutableListOf<Boolean>()
    var ended: EndedTestRing? = null
    val answers = mutableListOf<Pair<String, Boolean?>>()

    override fun requestReschedule() = Unit

    /** What a test ring comes to for the time it would ring at (scheduled by default). */
    var testResult: (Instant) -> TestRingStart = { TestRingStart.Scheduled(it) }

    override suspend fun startTestRing(withSound: Boolean): TestRingStart {
        testRings += withSound
        val now = clock.now()
        return testResult(Instant.fromEpochSeconds((now.epochSeconds + 60 + 59) / 60 * 60))
    }

    /** The alarms a test was asked to ring like (the save result's test), in order. */
    val testRingsLike = mutableListOf<String>()

    override suspend fun startTestRing(alarmId: String): TestRingStart {
        testRingsLike += alarmId
        return startTestRing(withSound = true)
    }

    override fun readiness(): Map<ReadinessIssue, ReadinessState> = states

    override suspend fun endedTestRing(): EndedTestRing? = ended

    companion object {
        /** Android's six checks: [issues] OFF (battery: CHECK), the rest OK. */
        fun withIssues(issues: Set<ReadinessIssue>, clock: Clock = Clock.System) = PreviewEngine(ReadinessIssue.PHONE.associateWith {
            when {
                it !in issues -> ReadinessState.OK
                it == ReadinessIssue.BATTERY_OPTIMIZATION -> ReadinessState.CHECK
                else -> ReadinessState.OFF
            }
        }, clock)
    }

    override fun answerTestRing(id: String, heard: Boolean?) {
        answers += id to heard
        if (ended?.id == id) ended = null
    }
}

/** Records which fixes were opened; with [available] false nothing can be opened (an OEM without the screen). */
class PreviewPermissions(var available: Boolean = true) : PermissionPort {
    val opened = mutableListOf<ReadinessIssue>()

    override fun openFix(check: ReadinessIssue): Boolean {
        if (available) opened += check
        return available
    }
}

/** In memory; [onboarded] true by default (previews show 오늘 itself), false to see 첫 시작. */
class PreviewSettings(onboarded: Boolean = true, override val desktop: DesktopSettings? = null) : AppSettingsPort {
    override val onboarded = MutableStateFlow(onboarded)
    override fun setOnboarded() { onboarded.value = true }
    val ownerSeen = mutableMapOf<String, Instant>()
    override fun ownerNoticeSeen(key: String) = ownerSeen[key]
    override fun setOwnerNoticeSeen(key: String, at: Instant) { ownerSeen[key] = at }
    override val prefs = MutableStateFlow(AppPrefs())
    override fun updatePrefs(change: (AppPrefs) -> AppPrefs) { prefs.value = change(prefs.value) }
}

/**
 * My part in group alarms, in memory, as the device port decides it (AndroidParticipationPort): revokes, leaving and a
 * provisional consent apply here; joining, scopes and the snooze length need [canWrite] (no server before I3). Every change
 * is mirrored into [alarms]' items (joined, 확인 대기, 재동의 미반영). [rejectGrant] plays the server refusing a re-consent (I3).
 */
class PreviewParticipation(private val alarms: PreviewAlarms? = null, initial: List<GroupAlarmEdit> = emptyList(), var canWrite: Boolean = false) : ParticipationPort {
    val groups = initial.associateBy { it.alarmId }.toMutableMap()
    private val leftHere = mutableSetOf<String>()
    val revokes = mutableListOf<Pair<String, Set<ActionType>>>()
    val saves = mutableListOf<Pair<String, MySettings>>()
    private val nextWhenJoined = mutableMapOf<String, NextRing?>()

    init { groups.values.forEach(::mirror) }

    override suspend fun groupAlarm(alarmId: String): GroupAlarmEdit? = groups[alarmId]

    override suspend fun revokeConsent(alarmId: String, types: Set<ActionType>): GroupAlarmEdit? {
        groups[alarmId] ?: return null
        revokes += alarmId to types
        return revoke(alarmId, types).let { groups[alarmId] }
    }

    override suspend fun setParticipating(alarmId: String, on: Boolean): ParticipationResult {
        val g = groups[alarmId] ?: return ParticipationResult.Failed
        if (g.mine.optedIn == on) return ParticipationResult.Done(g)
        if (!on) return leave(alarmId)
        if (alarmId !in leftHere && !canWrite) return ParticipationResult.NeedsConnection
        leftHere -= alarmId
        return ParticipationResult.Done(put(g.copy(mine = g.mine.copy(optedIn = true))))
    }

    override suspend fun saveMySettings(alarmId: String, settings: MySettings): ParticipationResult {
        val g = groups[alarmId] ?: return ParticipationResult.Failed
        val mine = g.mine
        val leaving = mine.optedIn && !settings.optedIn
        val joining = !mine.optedIn && settings.optedIn
        if (joining && alarmId !in leftHere && !canWrite) return ParticipationResult.NeedsConnection
        val serverFields = settings.snoozeMinutes != mine.snoozeMinutes || settings.dismissScope != mine.dismissScope || settings.snoozeScope != mine.snoozeScope
        if (!leaving && serverFields && !canWrite) return ParticipationResult.NeedsConnection
        saves += alarmId to settings
        if (leaving) {
            val left = leave(alarmId) as ParticipationResult.Done
            return left.copy(alarm = put(left.alarm.copy(mine = left.alarm.mine.copy(style = settings.style))), onlyLeft = serverFields && !canWrite)
        }
        leftHere -= alarmId
        revoke(alarmId, ActionType.entries.filter { mine.allows(it) && !settings.allows(it) }.toSet())
        val now = groups.getValue(alarmId)
        val consent = now.consent.mapValues { (t, state) ->
            when {
                settings.allows(t) && !now.mine.allows(t) -> ConsentState.PROVISIONAL
                state == ConsentState.NOT_APPLIED -> ConsentState.OFF // an explicit save clears 재동의 미반영
                else -> state
            }
        }
        val next = now.mine.copy(optedIn = true, style = settings.style, allowDismiss = settings.allowDismiss, allowSnooze = settings.allowSnooze,
            snoozeMinutes = if (canWrite) settings.snoozeMinutes else now.mine.snoozeMinutes,
            dismissScope = if (canWrite) settings.dismissScope else now.mine.dismissScope, snoozeScope = if (canWrite) settings.snoozeScope else now.mine.snoozeScope)
        return ParticipationResult.Done(put(now.copy(mine = next, consent = consent)))
    }

    /** The server refused the provisional consents of [alarmId] (I3's CAS): off, 재동의 미반영. */
    fun rejectGrant(alarmId: String) {
        val g = groups[alarmId] ?: return
        val refused = g.consent.filterValues { it == ConsentState.PROVISIONAL }.keys
        put(g.copy(consent = g.consent + refused.associateWith { ConsentState.NOT_APPLIED }, mine = refused.fold(g.mine) { m, t -> m.allow(t, false) }))
    }

    private fun leave(alarmId: String): ParticipationResult {
        leftHere += alarmId
        val revoked = revoke(alarmId, ActionType.entries.toSet())
        val g = groups.getValue(alarmId)
        return ParticipationResult.Done(put(g.copy(mine = g.mine.copy(optedIn = false))), revoked = revoked.isNotEmpty())
    }

    private fun revoke(alarmId: String, types: Set<ActionType>): Set<ActionType> {
        val g = groups.getValue(alarmId)
        val on = types.filter { g.consent[it] == ConsentState.ON || g.consent[it] == ConsentState.PROVISIONAL }.toSet()
        put(g.copy(consent = g.consent + on.associateWith { ConsentState.REVOKING }, mine = on.fold(g.mine) { m, t -> m.allow(t, false) }))
        return on
    }

    private fun put(g: GroupAlarmEdit): GroupAlarmEdit = g.also { groups[it.alarmId] = it; mirror(it) }

    private fun mirror(g: GroupAlarmEdit) {
        val state = alarms?.state ?: return
        state.value = state.value?.map { item ->
            if (item.id != g.alarmId) return@map item
            if (g.alarmId !in nextWhenJoined) nextWhenJoined[g.alarmId] = item.next
            item.copy(participating = g.mine.optedIn, next = if (g.mine.optedIn) nextWhenJoined[g.alarmId] else null,
                consentProvisional = ConsentState.PROVISIONAL in g.consent.values, consentRejected = ConsentState.NOT_APPLIED in g.consent.values)
        }
    }
}

/** A group alarm I joined, nothing allowed (PRD 7.1 defaults) — for previews and tests. */
fun previewGroupAlarm(item: AlarmItem, revision: Long = 3, mine: MySettings = MySettings(optedIn = item.participating)) = GroupAlarmEdit(
    item.id, item.group?.name.orEmpty(), item.title, ScheduleRule(item.time, item.weekdays, item.zoneId, LocalDate(2026, 10, 1), enabled = item.enabled), revision, mine,
    ActionType.entries.associateWith { if (mine.allows(it)) ConsentState.ON else ConsentState.OFF }, item.group?.id.orEmpty(),
)

/**
 * Groups in memory, as the server decides them (`/groups`, D1–D3), for previews and tests: [signedIn] false answers SignedOut,
 * [online] false NeedsConnection for every write. [me] is this account; [names] the members' display names.
 */
class PreviewGroups(
    initial: List<GroupView> = emptyList(),
    var signedIn: Boolean = true,
    var online: Boolean = true,
    val me: String = "00000000-0000-4000-8000-0000000000aa",
    private val clock: Clock = Clock.System,
) : GroupsPort {
    private val views = initial.associateBy { it.group.id }.toMutableMap()
    private val state = MutableStateFlow<List<GroupSummary>?>(views.values.map { it.group })
    override val groups: StateFlow<List<GroupSummary>?> = state
    val inviteLog = mutableListOf<Pair<String, Int>>()
    val invitesByGroup = mutableMapOf<String, MutableList<InviteSummary>>()
    val previews = mutableMapOf<String, Pair<InvitePreview, GroupView>>()
    val left = mutableListOf<Triple<String, String?, Boolean>>()
    var successors = mutableMapOf<String, String?>()
    /** Members who can no longer take over (left meanwhile): leaving with them answers SuccessorGone. */
    val gone = mutableSetOf<String>()
    var displayName: String? = null
    /** The next role or sharing write is refused with this code (403, 404, 409, 422 — the client then reads again). */
    var refuse: String? = null

    /** Someone else changed the group on the server (the client has not read it yet). */
    fun serverRemove(groupId: String, userId: String) {
        val v = views.getValue(groupId)
        views[groupId] = GroupView(v.group.copy(memberCount = v.members.size - 1), v.members.filter { it.userId != userId })
    }

    fun serverAdd(groupId: String, member: GroupMember) {
        val v = views.getValue(groupId)
        views[groupId] = GroupView(v.group.copy(memberCount = v.members.size + 1), v.members + member)
    }

    fun serverSetRole(groupId: String, userId: String, role: GroupRole) {
        val v = views.getValue(groupId)
        val members = v.members.map { if (it.userId == userId) it.copy(role = role) else it }
        views[groupId] = GroupView(v.group.copy(role = members.first { it.me }.role), members)
    }

    fun serverShare(groupId: String, on: Boolean) {
        val v = views.getValue(groupId)
        views[groupId] = v.copy(group = v.group.copy(shareResponse = on))
    }

    /** Today's occurrences by group, as the server would send them (D4: only rows I may see). */
    val today = mutableMapOf<String, List<GroupOccurrence>>()
    private var nextId = 1
    private fun id() = "00000000-0000-4000-8000-%012d".format(900 + nextId++)

    override fun refresh() { state.value = if (signedIn) views.values.map { it.group } else emptyList() }

    private fun <T> gate(write: Boolean = true, block: () -> GroupResult<T>): GroupResult<T> = when {
        !signedIn -> GroupResult.SignedOut
        write && !online -> GroupResult.NeedsConnection
        else -> block().also { refresh() }
    }

    override suspend fun group(groupId: String) = gate(write = false) { views[groupId]?.let { GroupResult.Ok(it) } ?: GroupResult.Failed("NOT_FOUND") }

    override suspend fun create(name: String, color: Int, displayName: String) = gate {
        if (views.size >= InviteRules.GROUPS_PER_ACCOUNT) return@gate GroupResult.GroupLimit
        this.displayName = displayName
        val g = GroupSummary(id(), name, color, GroupRole.OWNER, 1)
        views[g.id] = GroupView(g, listOf(GroupMember(me, displayName, GroupRole.OWNER, clock.now(), me = true)))
        GroupResult.Ok(g)
    }

    override suspend fun createInvite(groupId: String, maxUses: Int) = gate {
        inviteLog += groupId to maxUses
        val now = clock.now()
        val invite = InviteSummary(id(), now, now + InviteRules.TTL_HOURS.hours, maxUses, 0, false)
        invitesByGroup.getOrPut(groupId) { mutableListOf() } += invite
        GroupResult.Ok(InviteLink(invite.inviteId, InviteRules.url("tok" + invite.inviteId.takeLast(4)), invite.expiresAt, maxUses))
    }

    override suspend fun invites(groupId: String) = gate(write = false) { GroupResult.Ok(invitesByGroup[groupId].orEmpty().toList()) }

    override suspend fun revokeInvite(inviteId: String) = gate {
        invitesByGroup.values.forEach { list -> list.replaceAll { if (it.inviteId == inviteId) it.copy(revoked = true) else it } }
        GroupResult.Ok(Unit)
    }

    override suspend fun previewInvite(token: String) = gate(write = false) {
        previews[token]?.let { GroupResult.Ok(it.first.copy(alreadyMember = it.second.group.id in views)) } ?: GroupResult.InviteRefused(InviteRefusal.NOT_FOUND)
    }

    override suspend fun acceptInvite(token: String, displayName: String) = gate {
        val (preview, view) = previews[token] ?: return@gate GroupResult.InviteRefused(InviteRefusal.NOT_FOUND)
        if (preview.memberCount >= InviteRules.MEMBERS_PER_GROUP) return@gate GroupResult.InviteRefused(InviteRefusal.FULL)
        if (views.size >= InviteRules.GROUPS_PER_ACCOUNT) return@gate GroupResult.GroupLimit
        this.displayName = displayName
        val joined = view.group.copy(role = GroupRole.MEMBER, memberCount = view.members.size + 1)
        views[joined.id] = GroupView(joined, view.members + GroupMember(me, displayName, GroupRole.MEMBER, clock.now(), me = true))
        GroupResult.Ok(joined)
    }

    override suspend fun setRole(groupId: String, userId: String, role: GroupRole) = gate {
        refuse?.let { refuse = null; return@gate GroupResult.Failed(it) }
        val v = views[groupId] ?: return@gate GroupResult.Failed("NOT_FOUND")
        val members = v.members.map {
            when {
                it.userId == userId -> it.copy(role = role)
                role == GroupRole.OWNER && it.role == GroupRole.OWNER -> it.copy(role = GroupRole.ADMIN)
                else -> it
            }
        }
        val mine = members.first { it.me }.role
        val next = GroupView(v.group.copy(role = mine, ownerChange = if (role == GroupRole.OWNER) null else v.group.ownerChange), members)
        views[groupId] = next
        GroupResult.Ok(next)
    }

    override suspend fun successor(groupId: String) = gate(write = false) {
        GroupResult.Ok(if (groupId in successors) successors[groupId] else autoSuccessor(groupId))
    }

    private fun autoSuccessor(groupId: String): String? = views[groupId]?.members?.firstOrNull { !it.me && it.role == GroupRole.ADMIN }?.userId
        ?: views[groupId]?.members?.firstOrNull { !it.me }?.userId

    override suspend fun leave(groupId: String, successorUserId: String?, archive: Boolean) = gate {
        if (successorUserId != null && successorUserId in gone) return@gate GroupResult.SuccessorGone
        // PRD rev 13: closing (archive) only while the preview names nobody.
        val named = if (groupId in successors) successors[groupId] else autoSuccessor(groupId)
        if (archive && views[groupId]?.group?.role == GroupRole.OWNER && named != null)
            return@gate GroupResult.Failed("ARCHIVE_NOT_ALLOWED")
        left += Triple(groupId, successorUserId, archive)
        views.remove(groupId)
        GroupResult.Ok(Unit)
    }

    /** Deleted groups (PRD rev 13: the Owner alone). */
    val deleted = mutableListOf<String>()

    override suspend fun delete(groupId: String) = gate {
        val v = views[groupId] ?: return@gate GroupResult.Failed("NOT_FOUND")
        if (v.group.role != GroupRole.OWNER) return@gate GroupResult.Failed("OWNER_REQUIRED")
        if (v.members.any { !it.me }) return@gate GroupResult.Failed("GROUP_NOT_EMPTY")
        deleted += groupId
        views.remove(groupId)
        GroupResult.Ok(Unit)
    }

    override suspend fun occurrences(groupId: String) = gate(write = false) { GroupResult.Ok(today[groupId].orEmpty()) }

    override suspend fun setSharing(groupId: String, on: Boolean): GroupResult<GroupSummary> {
        if (!signedIn) return GroupResult.SignedOut
        if (on && !online) return GroupResult.NeedsConnection // off is never held up (it is queued like a revoke)
        refuse?.let { refuse = null; return GroupResult.Failed(it) }
        val v = views[groupId] ?: return GroupResult.Failed("NOT_FOUND")
        val g = v.group.copy(shareResponse = on)
        views[groupId] = v.copy(group = g)
        refresh()
        return GroupResult.Ok(g)
    }
}

/**
 * Group schedules in memory, for previews and tests: [online] saves go to “the server” ([saved], the revision moves on),
 * offline ones are kept as drafts ([drafts]); [forbidden] groups refuse (no admin role). A deletion ([deleted]) takes the
 * alarm out of [alarms] as the device would once the server took it.
 */
class PreviewSchedules(var online: Boolean = true, var signedIn: Boolean = true, private val alarms: PreviewAlarms? = null) : GroupSchedulePort {
    val drafts = mutableMapOf<String, ScheduleDraft>()
    val saved = mutableListOf<Triple<String?, String, DraftContent>>()
    val forbidden = mutableSetOf<String>()
    /** Alarms whose schedule changed on the server first: their save answers a 409 comparison (I3-5). */
    val conflicted = mutableSetOf<String>()
    private var nextId = 1

    override suspend fun draft(alarmId: String) = drafts[alarmId]

    override suspend fun save(alarmId: String?, groupId: String, content: DraftContent, baseRevision: Long, base: DraftContent?): ScheduleSave {
        if (!signedIn) return ScheduleSave.SignedOut
        if (groupId in forbidden) return ScheduleSave.Forbidden
        if (alarmId != null && alarmId in conflicted) return ScheduleSave.Conflict(alarmId)
        val id = alarmId ?: "00000000-0000-4000-8000-%012d".format(700 + nextId++)
        if (!online) {
            drafts[id] = ScheduleDraft(content, baseRevision, rejected = false)
            return ScheduleSave.Drafted(id, isNew = alarmId == null)
        }
        saved += Triple(alarmId, groupId, content)
        drafts.remove(id)
        return ScheduleSave.Saved(id, baseRevision + 1)
    }

    override suspend fun dropDraft(alarmId: String) = drafts.remove(alarmId) != null

    val deleted = mutableListOf<String>()

    override suspend fun delete(alarmId: String): GroupDelete {
        if (!signedIn) return GroupDelete.SignedOut
        if (!online) return GroupDelete.NeedsConnection
        val item = alarms?.state?.value?.firstOrNull { it.id == alarmId }
        if (item?.group?.id in forbidden) return GroupDelete.Forbidden
        deleted += alarmId
        drafts.remove(alarmId)
        alarms?.let { a -> a.state.value = a.state.value?.filterNot { it.id == alarmId } }
        return GroupDelete.Deleted
    }
}

/** History in memory: [device] and [account] lines merged as the app does (one line per action). [refreshes] counts reads. */
class PreviewHistory(var device: List<HistoryEntry> = emptyList(), var account: List<HistoryEntry> = emptyList()) : HistoryPort {
    private val state = MutableStateFlow<List<HistoryEntry>?>(mergeHistory(device, account))
    override val entries: StateFlow<List<HistoryEntry>?> = state
    var refreshes = 0
        private set

    override fun refresh() {
        refreshes++
        state.value = mergeHistory(device, account)
    }
}

/**
 * Devices in memory, as the server would answer (`GET /devices`): [online] false refuses turning one on and queues turning
 * one off; turning one on past [DeviceOverview.limit] is 422. [ringersOff] records browsers turned off from the app, [removed]
 * the devices taken off the list.
 */
class PreviewDevices(initial: DeviceOverview? = DeviceOverview(false, listOf(DeviceRow("this", "Pixel 8", DeviceKind.PHONE, "Android 15", current = true, receiving = true)), 1, 3),
                     var online: Boolean = true) : DevicesPort {
    val state = MutableStateFlow(initial)
    override val devices: StateFlow<DeviceOverview?> = state
    val ringersOff = mutableListOf<String>()
    val removed = mutableListOf<String>()
    var refreshes = 0
        private set

    override fun refresh() { refreshes++ }

    private fun change(deviceId: String, f: (DeviceRow) -> DeviceRow) {
        val o = state.value ?: return
        val rows = o.devices.map { if (it.id == deviceId) f(it) else it }
        state.value = o.copy(devices = rows, active = rows.count { it.kind != DeviceKind.WEB && it.receiving })
    }

    override suspend fun setReceiving(deviceId: String, on: Boolean): DeviceWrite {
        val o = state.value ?: return DeviceWrite.Failed
        if (on) {
            if (!online) return DeviceWrite.NeedsConnection
            if (o.active >= o.limit) return DeviceWrite.LimitReached
            change(deviceId) { it.copy(receiving = true) }
            return DeviceWrite.Done
        }
        change(deviceId) { it.copy(receiving = false, offPending = !online) }
        return if (online) DeviceWrite.Done else DeviceWrite.Queued
    }

    override suspend fun ringerOff(deviceId: String): DeviceWrite {
        if (!online) return DeviceWrite.NeedsConnection
        ringersOff += deviceId
        change(deviceId) { it.copy(ringer = false) }
        return DeviceWrite.Done
    }

    override suspend fun remove(deviceId: String): DeviceWrite {
        if (!online) return DeviceWrite.NeedsConnection
        val o = state.value ?: return DeviceWrite.Failed
        if (o.devices.none { it.id == deviceId && !it.current }) return DeviceWrite.Failed
        removed += deviceId
        val rows = o.devices.filterNot { it.id == deviceId }
        state.value = o.copy(devices = rows, active = rows.count { it.kind != DeviceKind.WEB && it.receiving })
        return DeviceWrite.Done
    }
}

/** Rights in memory: [signedIn] false answers SignedOut for the server parts; [reauthed] is the recent Google sign-in. */
class PreviewRights(var signedIn: Boolean = false, var online: Boolean = true, private val clock: kotlinx.datetime.Clock = kotlinx.datetime.Clock.System) : RightsPort {
    var local = LocalSummary(0, 0)
    var account: AccountDataSummary? = null
    var reauthed = false
    var reauthAnswer: RightsResult = RightsResult.Done
    /** The account's counts need a recent sign-in, as on the server (D8). */
    var accountNeedsReauth = false
    /** What the platform's save does (false: the user closed it). */
    var saveAnswer = true
    var exportsLocal = 0
    var exports = 0
    var deletedLocal = 0
    val deletions = mutableListOf<Map<String, String>>()
    var expiresAt: Instant? = null

    override suspend fun localSummary() = local
    override suspend fun accountSummary() = if (signedIn && (reauthed || !accountNeedsReauth)) account else null
    override suspend fun exportLocal(): Boolean { exportsLocal++; return true }
    override suspend fun reauthenticate(): RightsResult = when {
        !signedIn -> RightsResult.SignedOut
        !online -> RightsResult.NeedsConnection
        else -> reauthAnswer.also { if (it == RightsResult.Done) reauthed = true }
    }
    override suspend fun export(): ExportResult = when {
        !signedIn -> ExportResult.Not(RightsResult.SignedOut)
        !online -> ExportResult.Not(RightsResult.NeedsConnection)
        !reauthed -> ExportResult.Not(RightsResult.NeedsReauth)
        else -> { exports++; (clock.now() + kotlin.time.Duration.parse("15m")).also { expiresAt = it }.let { if (saveAnswer) ExportResult.Ready(it) else ExportResult.Unsaved(it) } }
    }
    override suspend fun exportAgain(): ExportResult {
        val until = expiresAt ?: return ExportResult.Not(RightsResult.Expired)
        if (clock.now() >= until) return ExportResult.Not(RightsResult.Expired)
        if (!online) return ExportResult.Not(RightsResult.NeedsConnection)
        exports++
        return if (saveAnswer) ExportResult.Ready(until) else ExportResult.Unsaved(until)
    }
    override suspend fun deleteLocal(): Boolean { deletedLocal++; local = LocalSummary(0, 0); return true }
    override suspend fun requestDeletion(successors: Map<String, String>): RightsResult = when {
        !signedIn -> RightsResult.SignedOut
        !online -> RightsResult.NeedsConnection
        !reauthed -> RightsResult.NeedsReauth
        else -> { deletions += successors; RightsResult.Done }
    }
}

class PreviewPending(initial: List<RevocationIssue> = emptyList(), var check: LogoutCheck = LogoutCheck(0, 0)) : PendingPort {
    override val revocations = MutableStateFlow(initial)
    override fun refresh() = Unit
    override suspend fun logoutCheck() = check
}
