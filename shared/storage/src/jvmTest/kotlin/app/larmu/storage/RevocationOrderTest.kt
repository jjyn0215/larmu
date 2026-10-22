package app.larmu.storage

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.LocalConsent
import app.larmu.shared.domain.Participation
import app.larmu.shared.domain.ReconsentCas
import kotlinx.datetime.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

/**
 * Every order of the events around revocations (P8 2nd re-review, review alt2): answers (also twice), server values older than,
 * equal to and newer than them, a logout and the same account's login (purge), a refusal (400), a transient failure (503) or a
 * terminal answer (404), and an offline re-consent. The expected state comes from reference models written from the rules
 * alone, not from the ledger:
 * - unsent: a revocation row neither answered nor ended by 403/404/410 (a refusal or a transient failure keeps it, with its error);
 * - known: the newest server value since the last purge (by revision; device receiving has no version, so the latest);
 * - effective: what is known, turned off while something unsent covers it;
 * - the session revoke is handed out only while no unsent revocation is unrefused (a refusal reached the server: PRD 6.4 해석,
 *   거절 수신 = 보냄), and a purge drops it;
 * - a re-consent CAS is computed only when nothing is unsent, from R0 and the confirmed value (m4-api-gap 2.3-2).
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
    private val retryAt = t0 + 1.hours
    private val horizon = t0 + 1.days
    private val dismiss = ActionType.DISMISS
    private val snooze = ActionType.SNOOZE

    /** Distinct orders of [items] (equal items are interchangeable). */
    private fun <T> orders(items: List<T>): List<List<T>> =
        if (items.size <= 1) listOf(items) else items.distinct().flatMap { first -> orders(items - first).map { listOf(first) + it } }

    private fun fresh(block: (JdbcSqliteDriver, LocalLedger) -> Unit) = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
        AlarmDatabase.Schema.create(driver)
        block(driver, LocalLedger(AlarmDatabase(driver)))
    }

    // ---------------- one revocation of each kind ----------------

    /** ANSWER = the row's own 2xx answer; OLD / SAME / NEWER = a server value older than, equal to, newer than it. */
    private enum class Ev { ANSWER, OLD, SAME, NEWER, PURGE, TERMINAL, REFUSED, UNAVAILABLE }

    private enum class Row { OPEN, DONE, ENDED, GONE }

    private class Model<V>(var known: V?, private val newer: (V, V) -> Boolean) {
        var row = Row.OPEN
        var attempts = 0L
        var last: Pair<Int?, String>? = null
        var refusedStatus: Int? = null
        var sessionQueued = true
        val unsent get() = row == Row.OPEN
        val holdsSession get() = unsent && refusedStatus == null
        fun learn(v: V) { if (known == null || newer(v, known!!)) known = v }
        /** Only the open row takes its answer; a repeat after it ended (answered, terminal, purged) changes nothing (review alt2 3). */
        fun answer(v: V) { if (row == Row.OPEN) { row = Row.DONE; learn(v) } }
        fun terminal() { if (row == Row.OPEN) row = Row.ENDED }
        fun failed(status: Int?, error: String, refusal: Boolean) {
            if (row != Row.OPEN) return
            attempts++
            last = status to error
            if (refusal) refusedStatus = status
        }
        fun purge() { if (row != Row.OPEN) row = Row.GONE; known = null; sessionQueued = false }
    }

    private val alphabets = listOf(
        listOf(Ev.ANSWER, Ev.ANSWER, Ev.OLD, Ev.SAME, Ev.NEWER, Ev.PURGE),
        listOf(Ev.ANSWER, Ev.ANSWER, Ev.OLD, Ev.SAME, Ev.NEWER),
        listOf(Ev.TERMINAL, Ev.OLD, Ev.SAME, Ev.NEWER, Ev.PURGE),
        listOf(Ev.REFUSED, Ev.REFUSED, Ev.ANSWER, Ev.SAME, Ev.NEWER, Ev.PURGE),
        listOf(Ev.REFUSED, Ev.TERMINAL, Ev.OLD, Ev.NEWER, Ev.PURGE),
        listOf(Ev.UNAVAILABLE, Ev.REFUSED, Ev.UNAVAILABLE, Ev.ANSWER, Ev.PURGE),
        listOf(Ev.UNAVAILABLE, Ev.UNAVAILABLE, Ev.SAME, Ev.TERMINAL, Ev.PURGE),
    )

    /**
     * Runs every order on a fresh database: [queue] stores [values]'s OLD value and queues the revocation (of [kind] for
     * [target]), [serve] feeds a server value, [answer] completes the row with its answer; [check] compares the ledger with the
     * model after every step.
     */
    private fun <V> everyOrder(
        kind: RevocationKind, target: String, values: Map<Ev, V>, newer: (V, V) -> Boolean, queue: (LocalLedger) -> Unit,
        serve: (LocalLedger, V) -> Unit, answer: (LocalLedger, Long, V) -> Unit, check: (LocalLedger, Model<V>, String) -> Unit,
    ): Int = alphabets.flatMap(::orders).onEach { order ->
        fresh { driver, ledger ->
            queue(ledger)
            ledger.enqueue(ns, OutboxItem("logout", OutboxKind.SESSION_REVOKE, "device", "{}"), t0)
            val row = ledger.due(ns, t0).single { OutboxRouting.isRevocation(it.kind) }.id
            val model = Model(values.getValue(Ev.OLD), newer)
            fun verify(label: String) {
                check(ledger, model, label)
                check(LocalLedger(AlarmDatabase(driver)), model, "$label (restart)")
                assertEquals(listOfNotNull("revocation".takeIf { model.unsent }, "logout".takeIf { model.sessionQueued && !model.holdsSession }),
                    ledger.due(ns, horizon).map { if (it.id == row) "revocation" else it.idempotency_key }, "$label: due")
                assertEquals(if (model.unsent) 1L else 0L, ledger.logoutWarning(ns).revocations, "$label: logout warning")
                val last = model.last
                assertEquals(if (model.unsent && last != null) listOf(RevocationError(kind, target, model.attempts, last.first, last.second, model.refusedStatus))
                    else emptyList(), ledger.revocationErrors(ns), "$label: errors")
            }
            verify("$order start")
            order.forEachIndexed { i, ev ->
                when (ev) {
                    Ev.ANSWER -> values.getValue(ev).let { answer(ledger, row, it); model.answer(it) }
                    Ev.OLD, Ev.SAME, Ev.NEWER -> values.getValue(ev).let { serve(ledger, it); model.learn(it) }
                    Ev.TERMINAL -> { ledger.fail(row, 404, "gone", retryAt); model.terminal() }
                    Ev.REFUSED -> { ledger.fail(row, 400, "refused", retryAt); model.failed(400, "refused", refusal = true) }
                    Ev.UNAVAILABLE -> { ledger.fail(row, 503, "unavailable", retryAt); model.failed(503, "unavailable", refusal = false) }
                    Ev.PURGE -> { ledger.purgeNamespace(ns); model.purge() }
                }
                verify("$order @$i $ev")
            }
        }
    }.size

    private val singleRowCases = 360 + 60 + 120 + 360 + 120 + 60 + 60

    @Test fun consentRevokeInEveryOrder() {
        // R11 before this device's revoke, R12 its answer (DISMISS off), R13 a re-consent the server wrote after it. SNOOZE stays on.
        val r11 = Participation(alarm, user, true, 11, 3, dismissScope = ActionScope.CONSENTED_GROUP, snoozeScope = ActionScope.CONSENTED_GROUP,
            allowRemoteDismiss = true, allowRemoteSnooze = true, dismissConsentEpoch = 5, snoozeConsentEpoch = 2)
        val r12 = r11.copy(revision = 12, allowRemoteDismiss = false, dismissScope = ActionScope.SELF_DEVICES, dismissConsentEpoch = 6)
        val r13 = r12.copy(revision = 13, allowRemoteDismiss = true, dismissScope = ActionScope.CONSENTED_GROUP, dismissConsentEpoch = 7)
        val cases = everyOrder(RevocationKind.CONSENT_REVOKE, alarm, mapOf(Ev.ANSWER to r12, Ev.OLD to r11, Ev.SAME to r12, Ev.NEWER to r13),
            { a, b -> a.revision > b.revision },
            queue = { ledger ->
                ledger.saveConsent(ns, LocalConsent(r11))
                ledger.revokeConsentLocally(ns, alarm, user, setOf(dismiss), "rv", t0)
            },
            serve = { ledger, p -> ledger.applyServerConsent(ns, p) },
            answer = { ledger, row, p -> ledger.completeConsentRevoke(ns, row, p) },
            check = { ledger, m, label ->
                val c = ledger.loadConsent(ns, alarm, user)
                val known = m.known
                if (known == null) assertNull(c, label) else {
                    assertEquals(known, c!!.confirmed, label)
                    assertEquals(known.allowRemoteDismiss && !m.unsent, c.allows(dismiss), "$label: dismiss")
                    assertEquals(known.allowRemoteSnooze, c.allows(snooze), "$label: snooze")
                    assertEquals(m.unsent, c.receiver(dismiss).pendingRevoke, "$label: receiver")
                    assertEquals(known.dismissConsentEpoch, c.receiver(dismiss).epoch, "$label: epoch")
                }
            },
        )
        assertEquals(singleRowCases, cases)
    }

    @Test fun sharingOffInEveryOrder() {
        // shareRevision 5 on, 6 this device's off (its answer), 7 turned on again online after it.
        val cases = everyOrder(RevocationKind.SHARE_OFF, group,
            mapOf(Ev.ANSWER to (false to 6L), Ev.OLD to (true to 5L), Ev.SAME to (false to 6L), Ev.NEWER to (true to 7L)),
            { a, b -> a.second > b.second },
            queue = { ledger ->
                ledger.applyServerSharing(ns, group, true, 5)
                ledger.enqueueRevocation(ns, RevocationKind.SHARE_OFF, group, """{"shareResponse":false,"baseShareRevision":"5"}""", "so", t0)
            },
            serve = { ledger, (share, revision) -> ledger.applyServerSharing(ns, group, share, revision) },
            answer = { ledger, row, (share, revision) -> ledger.completeShareOff(ns, row, share, revision) },
            check = { ledger, m, label -> assertEquals(if (m.unsent) false else m.known?.first, ledger.shareResponse(ns, group), label) },
        )
        assertEquals(singleRowCases, cases)
    }

    @Test fun receiveOffInEveryOrder() {
        // DeviceDto has no version: the latest server value wins, an older ON included (gap recorded in docs/s1-verification.md 10절);
        // a repeated answer of the ended row is not a server value any more (it would undo a newer one, review alt2 3).
        val cases = everyOrder(RevocationKind.DEVICE_RECEIVE_OFF, device, mapOf(Ev.ANSWER to false, Ev.OLD to true, Ev.SAME to false, Ev.NEWER to true),
            { _, _ -> true },
            queue = { ledger ->
                ledger.applyServerReceive(ns, device, true)
                ledger.enqueueRevocation(ns, RevocationKind.DEVICE_RECEIVE_OFF, device, """{"alarmEnabled":false}""", "ro", t0)
            },
            serve = { ledger, enabled -> ledger.applyServerReceive(ns, device, enabled) },
            answer = { ledger, row, enabled -> ledger.completeReceiveOff(ns, row, enabled) },
            check = { ledger, m, label -> assertEquals(if (m.unsent) false else m.known, ledger.receiveEnabled(ns, device), label) },
        )
        assertEquals(singleRowCases, cases)
    }

    // ---------------- several consent revoke rows, and an offline re-consent ----------------

    private sealed interface Step
    private data class Answer(val row: Int) : Step { override fun toString() = "ANSWER$row" }
    private data class Serve(val value: Participation) : Step { override fun toString() = "R${value.revision}" }
    private data object Purge : Step
    private data object Grant : Step

    /** R0, what was ON at R0 and the types still unsent then: the pending grant as the model expects it. */
    private data class GrantModel(val r0: Long, val baseAllowed: Set<ActionType>, val revokedSince: Set<ActionType>)

    /**
     * Consent revoke rows made by [setup] in order (row i turns [rowTypes]`[i]` off and is answered with [answers]`[i]`), then
     * every order of [steps]. Model: a type is unsent while a row covering it is unanswered; the confirmed value is the newest
     * server value since the last purge; a GRANT step makes the pending grant from that state (none without a copy), a purge
     * drops it, and its CAS base exists only when nothing is unsent: use the confirmed value if its revision is
     * R0 + (types revoked since R0 that were ON at R0) and none of them is ON, else reject it (m4-api-gap 2.3-2).
     */
    private fun consentOrders(
        start: Participation, setup: (LocalLedger) -> Unit, rowTypes: List<Set<ActionType>>, answers: List<Participation>, steps: List<Step>,
    ): Int = orders(steps).onEach { order ->
        fresh { driver, ledger ->
            ledger.saveConsent(ns, LocalConsent(start))
            setup(ledger)
            val rows = ledger.due(ns, t0).map { it.id }
            assertEquals(rowTypes.size, rows.size)
            val open = rowTypes.indices.toMutableSet()
            var known: Participation? = start
            var grant: GrantModel? = null
            fun unsent() = open.flatMap { rowTypes[it] }.toSet()
            fun verify(label: String) {
                listOf(ledger, LocalLedger(AlarmDatabase(driver))).forEachIndexed { n, l ->
                    val at = if (n == 0) label else "$label (restart)"
                    val c = l.loadConsent(ns, alarm, user)
                    val k = known
                    if (k == null) { assertNull(c, at); return@forEachIndexed }
                    assertEquals(k, c!!.confirmed, at)
                    for (type in ActionType.entries) {
                        assertEquals(k.allows(type) && type !in unsent(), c.allows(type), "$at: allows $type")
                        assertEquals(type in unsent(), c.receiver(type).pendingRevoke, "$at: receiver $type")
                    }
                    assertEquals(grant, c.pendingGrant?.let { GrantModel(it.baseRevision, it.baseAllowed, it.revokedSince) }, "$at: grant")
                    val base = grant?.takeIf { unsent().isEmpty() }?.let { g ->
                        if (k.revision == g.r0 + g.revokedSince.count { it in g.baseAllowed } && g.revokedSince.none { k.allows(it) }) ReconsentCas.Base.Use(k)
                        else ReconsentCas.Base.Rejected(k)
                    }
                    assertEquals(base, runCatching { c.reconsentBase() }.getOrNull(), "$at: base")
                }
                assertEquals(open.sorted().map { "rv$it" }, ledger.due(ns, horizon).map { it.idempotency_key }, "$label: due")
            }
            verify("$order start")
            order.forEachIndexed { i, step ->
                when (step) {
                    is Answer -> {
                        ledger.completeConsentRevoke(ns, rows[step.row], answers[step.row])
                        open -= step.row
                        if (known == null || answers[step.row].revision > known!!.revision) known = answers[step.row]
                    }
                    is Serve -> {
                        ledger.applyServerConsent(ns, step.value)
                        if (known == null || step.value.revision > known!!.revision) known = step.value
                    }
                    Purge -> { ledger.purgeNamespace(ns); known = null; grant = null }
                    Grant -> {
                        val k = known
                        if (k == null) assertFails { ledger.grantConsentLocally(ns, alarm, user, setOf(dismiss)) }
                        else {
                            ledger.grantConsentLocally(ns, alarm, user, setOf(dismiss))
                            grant = grant ?: GrantModel(k.revision, ActionType.entries.filter { k.allows(it) }.toSet(), unsent())
                        }
                    }
                }
                verify("$order @$i $step")
            }
        }
    }.size

    private val r11 = Participation(alarm, user, true, 11, 3, dismissScope = ActionScope.CONSENTED_GROUP, allowRemoteDismiss = true, dismissConsentEpoch = 5)

    /** Revoke → offline re-consent → revoke again: two open rows of the same type, the grant cancelled by the second revoke. */
    @Test fun twoRevokesOfTheSameTypeInEveryOrder() {
        val setup: (LocalLedger) -> Unit = { ledger ->
            ledger.revokeConsentLocally(ns, alarm, user, setOf(dismiss), "rv0", t0)
            ledger.grantConsentLocally(ns, alarm, user, setOf(dismiss))
            ledger.revokeConsentLocally(ns, alarm, user, setOf(dismiss), "rv1", t0)
            assertNull(ledger.loadConsent(ns, alarm, user)!!.pendingGrant, "the second revoke cancels the grant")
        }
        val r12 = r11.copy(revision = 12, allowRemoteDismiss = false, dismissScope = ActionScope.SELF_DEVICES, dismissConsentEpoch = 6)
        val r13 = r12.copy(revision = 13, allowRemoteDismiss = true, dismissConsentEpoch = 7)
        val r14 = r13.copy(revision = 14, allowRemoteDismiss = false, dismissConsentEpoch = 8)
        // The first revoke is taken (R12), another device consents again (R13), the second revoke turns it off (R14).
        val apart = consentOrders(r11, setup, listOf(setOf(dismiss), setOf(dismiss)), listOf(r12, r14),
            listOf(Answer(0), Answer(1), Serve(r12), Serve(r13), Serve(r14), Purge))
        // Nothing in between: the second revoke changes nothing on the server and is answered with R12 too.
        val together = consentOrders(r11, setup, listOf(setOf(dismiss), setOf(dismiss)), listOf(r12, r12),
            listOf(Answer(0), Answer(1), Serve(r12), Serve(r13), Purge))
        assertEquals(720 + 120, apart + together)
    }

    /** A BOTH row next to a single-type row, in either creation order. */
    @Test fun bothAndSingleRevokesInEveryOrder() {
        val both = r11.copy(snoozeScope = ActionScope.CONSENTED_GROUP, allowRemoteSnooze = true, snoozeConsentEpoch = 3)
        val dismissOff = both.copy(revision = 12, allowRemoteDismiss = false, dismissScope = ActionScope.SELF_DEVICES, dismissConsentEpoch = 6)
        val allOff = dismissOff.copy(revision = 13, allowRemoteSnooze = false, snoozeScope = ActionScope.SELF_DEVICES, snoozeConsentEpoch = 4)
        val dismissOn = allOff.copy(revision = 14, allowRemoteDismiss = true, dismissConsentEpoch = 7)
        // DISMISS first (taken as R12), then BOTH (only SNOOZE left to turn off: R13); later DISMISS on again elsewhere (R14).
        val singleFirst = consentOrders(both, { ledger ->
            ledger.revokeConsentLocally(ns, alarm, user, setOf(dismiss), "rv0", t0)
            ledger.revokeConsentLocally(ns, alarm, user, ActionType.entries.toSet(), "rv1", t0)
        }, listOf(setOf(dismiss), ActionType.entries.toSet()), listOf(dismissOff, allOff),
            listOf(Answer(0), Answer(1), Serve(dismissOff), Serve(allOff), Serve(dismissOn), Purge))
        // BOTH first (two writes: R13), then DISMISS (nothing left: R13 again).
        val bothFirst = consentOrders(both, { ledger ->
            ledger.revokeConsentLocally(ns, alarm, user, ActionType.entries.toSet(), "rv0", t0)
            ledger.revokeConsentLocally(ns, alarm, user, setOf(dismiss), "rv1", t0)
        }, listOf(ActionType.entries.toSet(), setOf(dismiss)), listOf(allOff, allOff),
            listOf(Answer(0), Answer(1), Serve(allOff), Serve(dismissOn), Purge))
        assertEquals(720 + 120, singleFirst + bothFirst)
    }

    /** A revoke row and an offline re-consent: the CAS waits for the answer and is judged on R0 against what is confirmed then. */
    @Test fun revokeAndPendingReconsentInEveryOrder() {
        val r12 = r11.copy(revision = 12, allowRemoteDismiss = false, dismissScope = ActionScope.SELF_DEVICES, dismissConsentEpoch = 6)
        val r13 = r12.copy(revision = 13, snoozeMinutes = 10)
        val setup: (LocalLedger) -> Unit = { ledger -> ledger.revokeConsentLocally(ns, alarm, user, setOf(dismiss), "rv0", t0) }
        val cases = consentOrders(r11, setup, listOf(setOf(dismiss)), listOf(r12), listOf(Answer(0), Serve(r12), Serve(r13), Grant, Purge)) +
            consentOrders(r11, setup, listOf(setOf(dismiss)), listOf(r12), listOf(Answer(0), Serve(r12), Serve(r13), Grant))
        assertEquals(120 + 24, cases)
    }
}
