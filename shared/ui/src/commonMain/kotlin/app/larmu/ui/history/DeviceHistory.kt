package app.larmu.ui.history

import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.JournalEntry
import app.larmu.shared.domain.JournalStatus
import app.larmu.shared.domain.Mark
import app.larmu.shared.domain.MemberOccurrence
import app.larmu.ui.platform.HistoryDelivery
import app.larmu.ui.platform.HistoryEntry
import app.larmu.ui.platform.HistoryKind
import app.larmu.ui.platform.HistorySource
import kotlinx.datetime.Instant

/**
 * This device's lines for one occurrence (A7, from the shared member state): my own presses in order (the snooze count, the
 * minutes until it rang again, a group send's delivery), 이 기기만 해제 (known to this device only), a ring that went
 * unanswered (자동 종료 — only after it rang; one that never got to ring is not a response) and group commands applied
 * here (the device does not know who sent them: 비공개 until the account history names a sender who shares).
 */
fun deviceHistory(alarmId: String, title: String, member: MemberOccurrence): List<HistoryEntry> {
    val out = mutableListOf<HistoryEntry>()
    fun line(key: String, at: Instant, kind: HistoryKind) = HistoryEntry(key, at, alarmId, title, kind, HistorySource.DEVICE)
    var snoozes = 0
    member.journal.sortedBy { it.seq }.forEach { j ->
        when (j.type) {
            ActionType.DISMISS -> out += line(j.actionId, j.at, HistoryKind.DISMISS).copy(scope = j.scope, delivery = delivery(j))
            ActionType.SNOOZE -> {
                snoozes++
                val minutes = j.snoozeUntil?.let { (((it - j.at).inWholeSeconds + 30) / 60).toInt() }
                out += line(j.actionId, j.at, HistoryKind.SNOOZE).copy(scope = j.scope, snoozeCount = snoozes, snoozeMinutes = minutes, delivery = delivery(j))
            }
        }
    }
    member.marks.forEach { mark ->
        when (mark) {
            is Mark.DismissedHere -> out += line("here:${member.occurrenceId}:${mark.seq}", mark.at, HistoryKind.DISMISS).copy(here = true)
            is Mark.Miss -> if (member.marks.any { it is Mark.Ring && it.seq < mark.seq }) out += line("miss:${member.occurrenceId}:${mark.seq}", mark.at, HistoryKind.TIMEOUT)
            is Mark.Ring -> Unit
        }
    }
    member.effects.filter { it.applied && it.type != null }.forEach { e -> out += line(e.effectId, e.learnedAt, HistoryKind.APPLIED).copy(applied = e.type) }
    return out
}

/** The 1-minute test's answer (FR-002 들렸나요): only 들렸어요 / 안 들렸어요 are answers to show. */
fun testHistory(alarmId: String, title: String, heard: Boolean, at: Instant) =
    HistoryEntry("test:$alarmId", at, alarmId, title, HistoryKind.TEST, HistorySource.DEVICE, heard = heard)

private fun delivery(j: JournalEntry): HistoryDelivery? = when {
    j.scope != ActionScope.CONSENTED_GROUP -> null
    j.status == JournalStatus.PENDING -> HistoryDelivery.PENDING
    j.status == JournalStatus.ACCEPTED -> HistoryDelivery.ACCEPTED
    else -> null
}
