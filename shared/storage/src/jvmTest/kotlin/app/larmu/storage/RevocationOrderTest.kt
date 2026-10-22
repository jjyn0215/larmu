package app.larmu.storage

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.LocalConsent
import app.larmu.shared.domain.Participation
import kotlinx.datetime.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Every order of the events around one revocation (P8 2nd re-review): its answer (twice), server values older than, equal to
 * and newer than that answer, a logout and the same account's login (purge), or instead a terminal refusal. The expected state
 * comes from a reference model written from the rules alone, not from the ledger:
 * - unsent: the revocation row is open (neither answered nor terminal);
 * - known: the newest server value since the last purge (by revision; device receiving has no version, so the latest);
 * - effective: what is known, turned off while something is unsent;
 * - the session revoke is handed out only while nothing is unsent, and a purge drops it.
 * After every step the ledger must match the model, and a second ledger over the same database (a restart) must read the same.
 */
@OptIn(RevocationOutboxApi::class)
class RevocationOrderTest {
    private val ns = "account:22222222-2222-4222-8222-222222222222"
    private val user = "11111111-1111-4111-8111-111111111111"
    private val alarm = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
    private val device = "33333333-3333-4333-8333-333333333333"
    private val group = "99999999-9999-4999-8999-999999999999"
    private val t0 = Instant.parse("2026-10-13T06:00:00Z")

    /** ANSWER = the revocation's own 2xx answer; OLD / SAME / NEWER = a server value older than, equal to, newer than it. */
    private enum class Ev { ANSWER, OLD, SAME, NEWER, PURGE, TERMINAL }

    private enum class Row { OPEN, DONE, ENDED, GONE }

    private class Model<V>(var known: V?, private val newer: (V, V) -> Boolean) {
        var row = Row.OPEN
        var sessionQueued = true
        val unsent get() = row == Row.OPEN
        fun learn(v: V) { if (known == null || newer(v, known!!)) known = v }
        fun answer(v: V) { if (row != Row.GONE) { row = Row.DONE; learn(v) } }
        fun terminal() { if (row == Row.OPEN) row = Row.ENDED }
        fun purge() { if (row != Row.OPEN) row = Row.GONE; known = null; sessionQueued = false }
    }

    /** Distinct orders of [items] (equal items are interchangeable). */
    private fun <T> orders(items: List<T>): List<List<T>> =
        if (items.size <= 1) listOf(items) else items.distinct().flatMap { first -> orders(items - first).map { listOf(first) + it } }

    private val alphabets = listOf(
        listOf(Ev.ANSWER, Ev.ANSWER, Ev.OLD, Ev.SAME, Ev.NEWER, Ev.PURGE),
        listOf(Ev.ANSWER, Ev.ANSWER, Ev.OLD, Ev.SAME, Ev.NEWER),
        listOf(Ev.TERMINAL, Ev.OLD, Ev.SAME, Ev.NEWER, Ev.PURGE),
    )

    /**
     * Runs every order on a fresh database: [queue] stores [values]'s OLD value and queues the revocation, [serve] feeds a server
     * value, [answer] completes the row with its answer; [check] compares the ledger with the model after every step.
     */
    private fun <V> everyOrder(
        values: Map<Ev, V>, newer: (V, V) -> Boolean, queue: (LocalLedger) -> Unit, serve: (LocalLedger, V) -> Unit,
        answer: (LocalLedger, Long, V) -> Unit, check: (LocalLedger, Model<V>, String) -> Unit,
    ): Int = alphabets.flatMap(::orders).onEach { order ->
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
            AlarmDatabase.Schema.create(driver)
            val ledger = LocalLedger(AlarmDatabase(driver))
            queue(ledger)
            ledger.enqueue(ns, OutboxItem("logout", OutboxKind.SESSION_REVOKE, "device", "{}"), t0)
            val row = ledger.due(ns, t0).single { OutboxRouting.isRevocation(it.kind) }.id
            val model = Model(values.getValue(Ev.OLD), newer)
            fun verify(label: String) {
                check(ledger, model, label)
                check(LocalLedger(AlarmDatabase(driver)), model, "$label (restart)")
                assertEquals(listOfNotNull("revocation".takeIf { model.unsent }, "logout".takeIf { model.sessionQueued && !model.unsent }),
                    ledger.due(ns, t0).map { if (it.id == row) "revocation" else it.idempotency_key }, "$label: due")
                assertEquals(if (model.unsent) 1L else 0L, ledger.logoutWarning(ns).revocations, "$label: logout warning")
            }
            verify("$order start")
            order.forEachIndexed { i, ev ->
                when (ev) {
                    Ev.ANSWER -> values.getValue(ev).let { answer(ledger, row, it); model.answer(it) }
                    Ev.OLD, Ev.SAME, Ev.NEWER -> values.getValue(ev).let { serve(ledger, it); model.learn(it) }
                    Ev.TERMINAL -> { ledger.dead(row, "404"); model.terminal() }
                    Ev.PURGE -> { ledger.purgeNamespace(ns); model.purge() }
                }
                verify("$order @$i $ev")
            }
        }
    }.size

    @Test fun consentRevokeInEveryOrder() {
        // R11 before this device's revoke, R12 its answer (DISMISS off), R13 a re-consent the server wrote after it. SNOOZE stays on.
        val r11 = Participation(alarm, user, true, 11, 3, dismissScope = ActionScope.CONSENTED_GROUP, snoozeScope = ActionScope.CONSENTED_GROUP,
            allowRemoteDismiss = true, allowRemoteSnooze = true, dismissConsentEpoch = 5, snoozeConsentEpoch = 2)
        val r12 = r11.copy(revision = 12, allowRemoteDismiss = false, dismissScope = ActionScope.SELF_DEVICES, dismissConsentEpoch = 6)
        val r13 = r12.copy(revision = 13, allowRemoteDismiss = true, dismissScope = ActionScope.CONSENTED_GROUP, dismissConsentEpoch = 7)
        val cases = everyOrder(mapOf(Ev.ANSWER to r12, Ev.OLD to r11, Ev.SAME to r12, Ev.NEWER to r13), { a, b -> a.revision > b.revision },
            queue = { ledger ->
                ledger.saveConsent(ns, LocalConsent(r11))
                ledger.revokeConsentLocally(ns, alarm, user, setOf(ActionType.DISMISS), "rv", t0)
            },
            serve = { ledger, p -> ledger.applyServerConsent(ns, p) },
            answer = { ledger, row, p -> ledger.completeConsentRevoke(ns, row, p) },
            check = { ledger, m, label ->
                val c = ledger.loadConsent(ns, alarm, user)
                val known = m.known
                if (known == null) assertNull(c, label) else {
                    assertEquals(known, c!!.confirmed, label)
                    assertEquals(known.allowRemoteDismiss && !m.unsent, c.allows(ActionType.DISMISS), "$label: dismiss")
                    assertEquals(known.allowRemoteSnooze, c.allows(ActionType.SNOOZE), "$label: snooze")
                    assertEquals(m.unsent, c.receiver(ActionType.DISMISS).pendingRevoke, "$label: receiver")
                    assertEquals(known.dismissConsentEpoch, c.receiver(ActionType.DISMISS).epoch, "$label: epoch")
                }
            },
        )
        assertEquals(360 + 60 + 120, cases)
    }

    @Test fun sharingOffInEveryOrder() {
        // shareRevision 5 on, 6 this device's off (its answer), 7 turned on again online after it.
        val cases = everyOrder(mapOf(Ev.ANSWER to (false to 6L), Ev.OLD to (true to 5L), Ev.SAME to (false to 6L), Ev.NEWER to (true to 7L)),
            { a, b -> a.second > b.second },
            queue = { ledger ->
                ledger.applyServerSharing(ns, group, true, 5)
                ledger.enqueueRevocation(ns, RevocationKind.SHARE_OFF, group, """{"shareResponse":false,"baseShareRevision":"5"}""", "so", t0)
            },
            serve = { ledger, (share, revision) -> ledger.applyServerSharing(ns, group, share, revision) },
            answer = { ledger, row, (share, revision) -> ledger.completeShareOff(ns, row, share, revision) },
            check = { ledger, m, label -> assertEquals(if (m.unsent) false else m.known?.first, ledger.shareResponse(ns, group), label) },
        )
        assertEquals(360 + 60 + 120, cases)
    }

    @Test fun receiveOffInEveryOrder() {
        // DeviceDto has no version: the latest server value wins, an older ON included (gap recorded in docs/s1-verification.md 10절).
        val cases = everyOrder(mapOf(Ev.ANSWER to false, Ev.OLD to true, Ev.SAME to false, Ev.NEWER to true), { _, _ -> true },
            queue = { ledger ->
                ledger.applyServerReceive(ns, device, true)
                ledger.enqueueRevocation(ns, RevocationKind.DEVICE_RECEIVE_OFF, device, """{"alarmEnabled":false}""", "ro", t0)
            },
            serve = { ledger, enabled -> ledger.applyServerReceive(ns, device, enabled) },
            answer = { ledger, row, enabled -> ledger.completeReceiveOff(ns, row, enabled) },
            check = { ledger, m, label -> assertEquals(if (m.unsent) false else m.known, ledger.receiveEnabled(ns, device), label) },
        )
        assertEquals(360 + 60 + 120, cases)
    }
}
