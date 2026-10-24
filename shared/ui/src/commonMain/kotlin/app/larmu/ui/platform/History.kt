package app.larmu.ui.platform

import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import kotlinx.coroutines.flow.StateFlow
import kotlinx.datetime.Instant

/**
 * 기록 (A7, design `history`): the last [DAYS] days of my own responses and what happened to my alarms — from this device's
 * ledger, and from the account when signed in (I1–I3) — newest first, each shown once ([mergeHistory]).
 */
interface HistoryPort {
    /** Null while the first read runs. */
    val entries: StateFlow<List<HistoryEntry>?>
    fun refresh()

    companion object {
        const val DAYS = 7
    }
}

/** design `hist.k.*`. [UNKNOWN]: another device rang it and its result never came (account history). */
enum class HistoryKind { DISMISS, SNOOZE, TIMEOUT, UNKNOWN, APPLIED, TEST }

/** Where a line was read from (design `hist.srcDevice`·`hist.srcAccount`). */
enum class HistorySource { DEVICE, ACCOUNT }

/** A group send's delivery as this device knows it (design `deliv.*`). */
enum class HistoryDelivery { PENDING, ACCEPTED }

/**
 * One line. [key] names what it comes from (an action ID, a remote effect, this device's mark): the same action read from
 * the device and from the account is one line. [here]: 이 기기만 해제. [by] null on an applied command: the sender does not
 * share (보낸 사람 비공개).
 */
data class HistoryEntry(
    val key: String,
    val at: Instant,
    val alarmId: String,
    val title: String,
    val kind: HistoryKind,
    val source: HistorySource,
    val scope: ActionScope? = null,
    val here: Boolean = false,
    val snoozeCount: Int? = null,
    val snoozeMinutes: Int? = null,
    val delivery: HistoryDelivery? = null,
    val applied: ActionType? = null,
    val by: String? = null,
    val heard: Boolean? = null,
    val device: String? = null,
)

/**
 * Device lines first, then account lines whose [HistoryEntry.key] the device does not have (중복 1회 표시: this device's
 * own record is the fuller one), newest first.
 */
fun mergeHistory(device: List<HistoryEntry>, account: List<HistoryEntry>): List<HistoryEntry> {
    val keys = device.mapTo(HashSet()) { it.key }
    return (device + account.filter { it.key !in keys }).sortedByDescending { it.at }
}
