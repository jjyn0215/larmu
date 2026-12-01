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
 *   here or right after sign-in. PRD 5.2 asks in the context of a first test or an alarm turned on; signing in counts as one
 *   (the account's alarms come to this device then — README, 2026-12-02).
 * - [Step.SHEET]: the readiness sheet when the account brings an alarm that rings here while notifications or full-screen
 *   alerts are still off and the prompt cannot help any more: once per app session, only over a tab root with nothing else
 *   open. A save made here is not one (its result screen already offers the sheet), nor is switching an alarm back on.
 */
object RingReadinessAsk {
    /** Without these a ring shows no screen at all (notifications) or none over the lock screen (full-screen alerts). */
    val REQUIRED = listOf(ReadinessIssue.NOTIFICATIONS, ReadinessIssue.FULL_SCREEN_INTENT)

    enum class Step { NONE, PROMPT, SHEET }

    /**
     * [ringsHere]: an alarm will ring on this device; [signedIn]: signed in during this session; [arrived]: an alarm new to
     * this device that rings here appeared while [atRoot]; [prompted]/[sheetShown]: already done in this session.
     */
    fun step(
        readiness: Map<ReadinessIssue, ReadinessState>,
        ringsHere: Boolean,
        signedIn: Boolean,
        arrived: Boolean,
        atRoot: Boolean,
        prompted: Boolean,
        sheetShown: Boolean,
    ): Step {
        val notifications = readiness[ReadinessIssue.NOTIFICATIONS] ?: return Step.NONE // not read yet, or a platform without it
        if (notifications == ReadinessState.ASK) return if (!prompted && (ringsHere || signedIn)) Step.PROMPT else Step.NONE
        val off = REQUIRED.any { (readiness[it] ?: ReadinessState.OK) != ReadinessState.OK }
        return if (off && arrived && atRoot && !sheetShown) Step.SHEET else Step.NONE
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
    atRoot: Boolean,
    onPrompt: () -> Unit,
    onSheet: () -> Unit,
) {
    var prompted by rememberSaveable { mutableStateOf(false) }
    var sheetShown by rememberSaveable { mutableStateOf(false) }
    // Every alarm id seen in this composition: the first list read is where it starts, not an arrival.
    val known = remember { mutableStateOf<Set<String>?>(null) }
    var arrived by remember { mutableStateOf(false) }
    val ringing = RingReadinessAsk.ringingHere(items)
    LaunchedEffect(items) {
        val list = items ?: return@LaunchedEffect
        val ids = list.mapTo(mutableSetOf()) { it.id }
        val before = known.value
        known.value = ids
        if (before != null && atRoot && list.any { it.id !in before && it.next?.failed == false }) arrived = true
    }
    val step = RingReadinessAsk.step(readiness, !ringing.isNullOrEmpty(), signedIn, arrived, atRoot, prompted, sheetShown)
    LaunchedEffect(step) {
        when (step) {
            RingReadinessAsk.Step.PROMPT -> { prompted = true; onPrompt() }
            RingReadinessAsk.Step.SHEET -> { sheetShown = true; arrived = false; onSheet() }
            RingReadinessAsk.Step.NONE -> Unit
        }
    }
}
