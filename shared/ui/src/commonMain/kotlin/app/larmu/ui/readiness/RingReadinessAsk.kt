package app.larmu.ui.readiness

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.ReadinessIssue
import app.larmu.ui.platform.ReadinessState

/**
 * What the app asks by itself so that a ring can show its screen (P0 2026-12-02: a fresh install signed in, an alarm came
 * from another device by the account sync, notifications had never been asked — it rang with sound, no screen and no
 * notification to stop it; only 해결 in the readiness sheet ever showed Android's prompt, and the account path skips the
 * save result that offers the sheet).
 *
 * - [Step.PROMPT]: Android's notification prompt while it can still show (허용 필요, Android 13+), as soon as an alarm rings
 *   here or right after sign-in — once nothing else is open (no sheet or dialog, the account path's sheets included). PRD 5.2
 *   asks in the context of a first test or an alarm turned on; signing in counts as one (the account's alarms come to this
 *   device then — docs/worklog.md, 2026-12-02).
 * - [Step.SHEET]: the readiness sheet for an alarm the account brought ([arrived]) while notifications or full-screen alerts
 *   were off, once the app is on a tab root with nothing else open: once per session, and not in a session where the prompt
 *   was just shown (its answer was the user's say). One that arrives on another screen waits for the root; a save made here
 *   is not one (its result screen offers the sheet), nor is an alarm switched back on.
 */
object RingReadinessAsk {
    /** Without these a ring shows no screen at all (notifications) or none over the lock screen (full-screen alerts). */
    val REQUIRED = listOf(ReadinessIssue.NOTIFICATIONS, ReadinessIssue.FULL_SCREEN_INTENT)

    enum class Step { NONE, PROMPT, SHEET }

    /** A required check is read and not fine (an unread map is not). */
    fun requiredOff(readiness: Map<ReadinessIssue, ReadinessState>): Boolean =
        REQUIRED.any { (readiness[it] ?: ReadinessState.OK) != ReadinessState.OK }

    /**
     * Whether [items] bring an alarm new to this device ([before]: the ids seen so far, null before the first read) that rings
     * here, while a required check is off — not while one is being saved here ([saving]: the editor or its result on top).
     */
    fun arrived(before: Set<String>?, items: List<AlarmItem>, readiness: Map<ReadinessIssue, ReadinessState>, saving: Boolean): Boolean =
        before != null && !saving && requiredOff(readiness) && items.any { it.id !in before && it.next?.failed == false }

    /**
     * [ringsHere]: an alarm will ring on this device; [signedIn]: signed in during this session; [pending]: an [arrived]
     * alarm not answered yet; [idle]: no sheet or dialog open; [atRoot]: [idle] on a tab root; [prompted]/[sheetShown]:
     * already done in this session.
     */
    fun step(
        readiness: Map<ReadinessIssue, ReadinessState>,
        ringsHere: Boolean,
        signedIn: Boolean,
        pending: Boolean,
        idle: Boolean,
        atRoot: Boolean,
        prompted: Boolean,
        sheetShown: Boolean,
    ): Step {
        val notifications = readiness[ReadinessIssue.NOTIFICATIONS] ?: return Step.NONE // not read yet, or a platform without it
        if (notifications == ReadinessState.ASK) return if (!prompted && idle && (ringsHere || signedIn)) Step.PROMPT else Step.NONE
        return if (pending && atRoot && !prompted && !sheetShown && requiredOff(readiness)) Step.SHEET else Step.NONE
    }

    /** Alarms that will ring on this device (on, joined, scheduled and not refused by the OS). */
    fun ringingHere(items: List<AlarmItem>?): Set<String>? =
        items?.filter { it.next?.failed == false }?.mapTo(mutableSetOf()) { it.id }
}

/**
 * Runs [RingReadinessAsk] in the shell: [onPrompt] shows Android's notification prompt, [onSheet] opens the readiness sheet.
 * The readiness is read again when the app resumes after the prompt (A1 review L3), so a denial is not asked again here.
 */
@Composable
fun RingReadinessAskEffect(
    readiness: Map<ReadinessIssue, ReadinessState>,
    items: List<AlarmItem>?,
    signedIn: Boolean,
    saving: Boolean,
    idle: Boolean,
    atRoot: Boolean,
    onPrompt: () -> Unit,
    onSheet: () -> Unit,
) {
    var prompted by rememberSaveable { mutableStateOf(false) }
    var sheetShown by rememberSaveable { mutableStateOf(false) }
    var pending by rememberSaveable { mutableStateOf(false) }
    // Every alarm id seen in this composition: the first list read is where it starts, not an arrival.
    val known = remember { mutableStateOf<Set<String>?>(null) }
    LaunchedEffect(items) {
        val list = items ?: return@LaunchedEffect
        val before = known.value
        known.value = list.mapTo(mutableSetOf()) { it.id }
        if (RingReadinessAsk.arrived(before, list, readiness, saving)) pending = true
    }
    // Fixed meanwhile (back from the settings): nothing is left to show for it.
    LaunchedEffect(readiness) { if (pending && readiness.isNotEmpty() && !RingReadinessAsk.requiredOff(readiness)) pending = false }
    val ringing = RingReadinessAsk.ringingHere(items)
    val step = RingReadinessAsk.step(readiness, !ringing.isNullOrEmpty(), signedIn, pending, idle, atRoot, prompted, sheetShown)
    LaunchedEffect(step) {
        when (step) {
            RingReadinessAsk.Step.PROMPT -> { prompted = true; pending = false; onPrompt() }
            RingReadinessAsk.Step.SHEET -> { sheetShown = true; pending = false; onSheet() }
            RingReadinessAsk.Step.NONE -> Unit
        }
    }
}
