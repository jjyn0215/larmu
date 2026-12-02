package app.larmu.ui.editor

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.AlarmSound
import app.larmu.shared.domain.DraftContent
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.platform.ConsentState
import app.larmu.ui.platform.DeviceSoundChoice
import app.larmu.ui.platform.GroupAlarmEdit
import app.larmu.ui.platform.GroupSchedulePort
import app.larmu.ui.platform.MySettings
import app.larmu.ui.platform.ParticipationPort
import app.larmu.ui.platform.ParticipationResult
import app.larmu.ui.platform.RingStyle
import app.larmu.ui.platform.ScheduleDraft
import app.larmu.ui.platform.ScheduleSave
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.act_dismiss
import app.larmu.ui.resources.act_snooze
import app.larmu.ui.resources.app_toggleFailed
import app.larmu.ui.resources.consent_revoked
import app.larmu.ui.resources.draft_dropped
import app.larmu.ui.text.UiText
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock

/**
 * A group alarm's editor (A4 my settings, A6 the schedule for Owners and Admins). My settings: a consent switched off is
 * revoked at once and stays revoked when the edit is thrown away (FR-025, `consent.revokeRule`); one switched on waits for
 * the two-step sheet ([allow]) and then for 저장. The schedule ([schedule], changed only by those who may — the screen
 * decides from the role): it starts from a kept draft if there is one ([kept], design `D.begin`), and 저장 sends a change
 * through [schedules] — taken by the server, or kept as a draft offline while the confirmed schedule keeps ringing. Both
 * drafts and what they started from live in the entry's [SavedStateHandle] (A1 M-a). Holds app-lifetime ports only.
 */
class GroupEditorViewModel(
    private val participation: ParticipationPort,
    private val alarmId: String,
    private val saved: SavedStateHandle,
    private val schedules: GroupSchedulePort? = null,
    private val clock: Clock = Clock.System,
) : ViewModel() {
    sealed interface Outcome {
        /** [left]: this save left the alarm; [revoked]: consents went with it; [onlyLeft]: scope/snooze changes were dropped. */
        data class Saved(val alarm: GroupAlarmEdit, val left: Boolean, val revoked: Boolean, val onlyLeft: Boolean = false) : Outcome
        /** Joining, scopes or the snooze length need the server, and there is none to write to, or a join still waits for its answer: the draft stays. */
        data object NeedsConnection : Outcome
        /** The schedule change is kept as a draft (offline); the confirmed schedule keeps ringing (design `draftQueued`). */
        data class Drafted(val alarmId: String) : Outcome
        /** The schedule changed first (409, I3-5): the comparison opens. */
        data class Conflict(val alarmId: String) : Outcome
        /** Not an Owner or Admin any more: the schedule change was not taken. */
        data object Forbidden : Outcome
        /** A schedule change with a change of mine the server must make, and no server: neither was saved (A6 review High-1). */
        data object NothingSaved : Outcome
        data object Failed : Outcome
        /** Not a group alarm here any more: the editor closes. */
        data object Gone : Outcome
    }

    private val current = MutableStateFlow<GroupAlarmEdit?>(null)
    private val state = MutableStateFlow(saved.get<String>(DRAFT)?.let(::decodeSettings))
    private val start = MutableStateFlow(saved.get<String>(ORIGINAL)?.let(::decodeSettings))
    private val plan = MutableStateFlow(saved.get<String>(SCHEDULE)?.let(Draft::decode))
    private val planStart = MutableStateFlow(saved.get<String>(SCHEDULE_ORIGINAL)?.let(Draft::decode))
    private val keptDraft = MutableStateFlow<ScheduleDraft?>(null)
    private val outcomes = MutableSharedFlow<Outcome>(extraBufferCapacity = 2)
    private val notes = MutableSharedFlow<UiText>(extraBufferCapacity = 4)
    private var busy = false

    /** Where the alarm and my consents stand now; null while it is read. */
    val alarm: StateFlow<GroupAlarmEdit?> = current.asStateFlow()
    val mine: StateFlow<MySettings?> = state.asStateFlow()
    /** The schedule as edited (time, days, zone, name; sound and snooze are [mine]'s). */
    val schedule: StateFlow<Draft?> = plan.asStateFlow()
    /** What it started from: the kept draft's content, or the confirmed schedule. */
    val scheduleStart: StateFlow<Draft?> = planStart.asStateFlow()
    /** The draft kept on this device for this alarm (offline change, or one the server refused), for the editor's note. */
    val kept: StateFlow<ScheduleDraft?> = keptDraft.asStateFlow()
    val events: SharedFlow<Outcome> = outcomes.asSharedFlow()
    /** The editor's own snackbars: a revoke done, an allow waiting for 저장. */
    val messages: SharedFlow<UiText> = notes.asSharedFlow()

    init {
        viewModelScope.launch {
            val alarm = participation.groupAlarm(alarmId)
            if (alarm == null) { outcomes.emit(Outcome.Gone); return@launch }
            current.value = alarm
            val draft = schedules?.let { runCatching { it.draft(alarmId) }.getOrNull() }
            keptDraft.value = draft
            if (state.value != null) return@launch // restored after process death
            start.value = alarm.mine
            saved[ORIGINAL] = encodeSettings(alarm.mine)
            set(alarm.mine)
            val first = draft?.let { alarm.planOf(it.content) } ?: alarm.plan()
            planStart.value = first
            saved[SCHEDULE_ORIGINAL] = first.encode()
            setPlan(first)
        }
    }

    /** Changed from where it started (a revoke at the switch moves both): closing asks first. */
    val dirty: Boolean get() = (state.value != null && state.value != start.value) || scheduleDirty

    private val scheduleDirty: Boolean get() = plan.value != null && plan.value != planStart.value

    fun updateSchedule(change: (Draft) -> Draft) {
        plan.value?.let { setPlan(change(it)) }
    }

    private fun setPlan(d: Draft) {
        plan.value = d
        saved[SCHEDULE] = d.encode()
    }

    /** 초안 버리기 (design `ed-drop-draft`): the kept draft goes, the editor shows the confirmed schedule again. */
    fun dropDraft() {
        val alarm = current.value ?: return
        val port = schedules ?: return
        viewModelScope.launch {
            if (!runCatching { port.dropDraft(alarmId) }.getOrDefault(false)) { notes.emit(UiText.of(Res.string.app_toggleFailed)); return@launch }
            keptDraft.value = null
            val confirmed = alarm.plan()
            planStart.value = confirmed
            saved[SCHEDULE_ORIGINAL] = confirmed.encode()
            setPlan(confirmed)
            notes.emit(UiText.of(Res.string.draft_dropped))
        }
    }

    fun update(change: (MySettings) -> MySettings) {
        state.value?.let { set(change(it)) }
    }

    private fun set(m: MySettings) {
        state.value = m
        saved[DRAFT] = encodeSettings(m)
    }

    /** The two-step sheet said yes: on in the draft, applied by 저장 (`cs.allowed`). */
    fun allow(type: ActionType) {
        update { it.allow(type, true) }
        notes.tryEmit(LarmuText.cs_allowed(what = actText(type)))
    }

    /**
     * Off at the switch (design `consentChange`): a consent that is on or provisional is revoked now, not by 저장, so what the
     * draft started from moves with it; one turned on only in this draft just goes off, silently (the switch says it).
     */
    fun turnOff(type: ActionType) {
        val alarm = current.value ?: return
        update { it.allow(type, false) }
        val live = alarm.consent[type] == ConsentState.ON || alarm.consent[type] == ConsentState.PROVISIONAL
        if (!live) return
        start.value?.allow(type, false)?.let { start.value = it; saved[ORIGINAL] = encodeSettings(it) }
        viewModelScope.launch {
            val after = runCatching { participation.revokeConsent(alarmId, setOf(type)) }.getOrNull()
            if (after != null) current.value = after
            notes.emit(UiText.of(if (after != null) Res.string.consent_revoked else Res.string.app_toggleFailed))
        }
    }

    /**
     * 저장 keeps all it was asked to or nothing (A6 review High-1). My settings go first when they changed: if they need the
     * server and there is none (joining, scopes, the snooze length with no account), nothing is saved — not the schedule draft
     * either — and the editor stays with both ([Outcome.NothingSaved]). Then the schedule change: taken by the server, or kept
     * as a draft the editor knows at once ([kept], its base for the next save). Doing it the other way round could keep a
     * draft and then stop, with the editor still open on settings it could not save.
     */
    fun save(defaultTitle: String = "") {
        val d = state.value ?: return
        if (busy) return
        busy = true
        viewModelScope.launch {
            val alarm = current.value
            val p = plan.value
            val schedule = scheduleDirty && alarm != null && p != null && schedules != null
            val settings = d != start.value || !schedule
            var mine: ParticipationResult.Done? = null
            if (settings) {
                when (val r = runCatching { participation.saveMySettings(alarmId, d) }.getOrDefault(ParticipationResult.Failed)) {
                    is ParticipationResult.Done -> { mine = r; current.value = r.alarm; start.value = d; saved[ORIGINAL] = encodeSettings(d) }
                    ParticipationResult.NeedsConnection -> { outcomes.emit(if (schedule) Outcome.NothingSaved else Outcome.NeedsConnection); busy = false; return@launch }
                    ParticipationResult.Failed -> { outcomes.emit(Outcome.Failed); busy = false; return@launch }
                }
            }
            var drafted = false
            if (schedule) {
                // A kept draft is edited again on its own base (DraftPolicy.reedit): a newer confirmed one is compared (409, I3);
                // else the confirmed schedule the editor opened is the base, the one a 409 compares from.
                val content = DraftContent(p!!.title.trim().ifEmpty { defaultTitle.ifEmpty { alarm!!.title } }, p.rule(clock.now(), planStart.value))
                val kept = keptDraft.value
                val answer = runCatching {
                    schedules!!.save(alarmId, alarm!!.groupId, content, kept?.baseRevision ?: alarm.revision, if (kept == null) DraftContent(alarm.title, alarm.rule) else null)
                }.getOrDefault(ScheduleSave.Failed)
                when (answer) {
                    is ScheduleSave.Saved -> keptDraft.value = null
                    is ScheduleSave.Drafted -> { drafted = true; keptDraft.value = runCatching { schedules.draft(alarmId) }.getOrNull() }
                    is ScheduleSave.Conflict -> { keptDraft.value = null; outcomes.emit(Outcome.Conflict(alarmId)); busy = false; return@launch }
                    ScheduleSave.Forbidden -> { outcomes.emit(Outcome.Forbidden); busy = false; return@launch }
                    ScheduleSave.SignedOut, ScheduleSave.Failed -> { outcomes.emit(Outcome.Failed); busy = false; return@launch }
                }
                planStart.value = p
                saved[SCHEDULE_ORIGINAL] = p.encode()
            }
            val joined = alarm?.mine?.optedIn == true
            outcomes.emit(
                when {
                    drafted -> Outcome.Drafted(alarmId)
                    mine != null -> Outcome.Saved(mine.alarm, left = joined && !d.optedIn, revoked = mine.revoked, onlyLeft = mine.onlyLeft)
                    else -> Outcome.Saved(runCatching { participation.groupAlarm(alarmId) }.getOrNull() ?: alarm!!, left = false, revoked = false)
                },
            )
            busy = false
        }
    }

    private companion object {
        const val DRAFT = "larmu.groupEditor.draft"
        const val ORIGINAL = "larmu.groupEditor.original"
        const val SCHEDULE = "larmu.groupEditor.schedule"
        const val SCHEDULE_ORIGINAL = "larmu.groupEditor.scheduleOriginal"
    }
}

/** The schedule part of the editor's [Draft] (sound and snooze stay [MySettings]'). */
internal fun GroupAlarmEdit.plan(): Draft = planOf(DraftContent(title, rule))

internal fun GroupAlarmEdit.planOf(c: DraftContent): Draft =
    Draft(alarmId, c.title, c.rule.localTime.hour, c.rule.localTime.minute, c.rule.weekdays, c.rule.zoneId, c.rule.enabled, c.rule.startDate)

/** `act.dismiss` · `act.snooze`. */
fun actText(type: ActionType): UiText = UiText.of(if (type == ActionType.DISMISS) Res.string.act_dismiss else Res.string.act_snooze)

private const val SEP = "|"

internal fun encodeSettings(m: MySettings): String =
    listOf(m.optedIn, m.dismissScope.name, m.snoozeScope.name, m.allowDismiss, m.allowSnooze, m.snoozeMinutes, m.style.name, m.sound,
        m.deviceSound?.uri.orEmpty().escaped(), m.deviceSound?.title.orEmpty().escaped(), m.deviceSound?.missing ?: false).joinToString(SEP)

internal fun decodeSettings(text: String): MySettings? = runCatching {
    val p = text.split(SEP)
    MySettings(p[0].toBooleanStrict(), ActionScope.valueOf(p[1]), ActionScope.valueOf(p[2]), p[3].toBooleanStrict(), p[4].toBooleanStrict(), p[5].toInt(), RingStyle.valueOf(p[6]),
        p.getOrNull(7) ?: AlarmSound.DEFAULT,
        p.getOrNull(8)?.unescaped()?.ifEmpty { null }?.let { DeviceSoundChoice(it, p[9].unescaped().ifEmpty { null }, p[10].toBooleanStrict()) })
}.getOrNull()

/** A device sound's URI or title inside the `|`-joined settings. */
private fun String.escaped() = replace("%", "%25").replace("|", "%7C")
private fun String.unescaped() = replace("%7C", "|").replace("%25", "%")
