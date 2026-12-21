package app.larmu.core.logic.conformance

import app.larmu.core.logic.ActionScope
import app.larmu.core.logic.ActionType
import app.larmu.core.logic.Outcome
import app.larmu.core.logic.ring.DismissSource
import app.larmu.core.logic.ring.GroupEffect
import app.larmu.core.logic.ring.JournalStatus
import app.larmu.core.logic.ring.MemberReducer
import app.larmu.core.logic.ring.OccurrenceStatus
import app.larmu.core.logic.ring.OwnKind
import app.larmu.core.logic.ring.OwnState
import app.larmu.core.logic.ring.ReceiverConsent
import app.larmu.core.logic.time.Instants
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** SPEC.md 4.2 `scenarios` and `revokedRedelivery` (the same form): a device's events replayed in order, each `expect` and `check` judged. */
val memberReducer = SuiteRunner(mapOf("scenarios" to ::replay, "revokedRedelivery" to ::replay))

private fun replay(suite: Suite, value: JsonElement, section: Section) {
    val p = suite.params
    section.each(value) { s ->
        s.forEachKey(setOf("name", "note", "membershipEpoch", "steps")) { _, _ -> }
        val epoch = s.longOrNull("membershipEpoch")
        val r = MemberReducer(p.str("occurrenceId"), p.str("self"), p.instant("plannedAt"), epoch)
        s.req("steps").arr.forEachIndexed { i, stepElement ->
            val step = stepElement.obj
            when {
                "check" in step -> { step.forEachKey(setOf("check")) { _, _ -> }; checkReducer(this, "steps[$i]", r, step.req("check").obj) }
                "event" in step -> {
                    step.forEachKey(EVENT_KEYS) { _, _ -> }
                    val outcome = applyEvent(r, step)
                    eq("steps[$i] ${step.str("event")} result", step.str("expect"), outcome.result.name)
                    step.strOrNull("reason")?.let { eq("steps[$i] ${step.str("event")} reason", it, outcome.reason) }
                }
                else -> error("steps[$i]: neither an event nor a check")
            }
        }
    }
}

private val EVENT_KEYS = setOf(
    "event", "at", "expect", "reason", "cycleId", "actionId", "type", "scope", "snoozeMinutes", "accepted", "state", "eventId",
    "membershipEpoch", "effect", "consent", "effectId",
)

/** Applies one 4.2 event (the scenario's membership epoch where the event omits its own). */
fun applyEvent(r: MemberReducer, e: JsonObject): Outcome {
    val at = e.instant("at")
    return when (val name = e.str("event")) {
        "ringStarted" -> r.ringStarted(e.str("cycleId"), at)
        "ringTimedOut" -> r.ringTimedOut(e.str("cycleId"), at)
        "recoveryMissed" -> r.recoveryMissed(at)
        "dismissedHere" -> r.dismissedHere(at)
        "localAction" -> r.localAction(
            e.str("actionId"), e.enum<ActionType>("type"), at, e.intOrNull("snoozeMinutes"),
            e["scope"]?.enum<ActionScope>() ?: ActionScope.SELF_DEVICES,
        )
        "actionResult" -> r.actionResult(e.str("actionId"), e.bool("accepted"), at, e["state"]?.let { ownState(it.obj) })
        "serverState" -> r.serverState(e.str("eventId"), e.epochField("membershipEpoch").or(r.membershipEpoch), ownState(e.req("state").obj), at)
        "effect" -> {
            val effect = groupEffect(e.req("effect").obj, r)
            r.effect(e.str("eventId"), effect, receiverConsent(e["consent"]?.obj ?: JsonObject(emptyMap()), effect, r), at)
        }
        "effectRevoked" -> r.effectRevoked(e.str("eventId"), e.str("effectId"), at)
        else -> error("unknown event \"$name\"")
    }
}

/** An OwnState; omitted fields are NONE, null, 0, "0" (SPEC.md 4.2). */
fun ownState(o: JsonObject): OwnState {
    o.forEachKey(setOf("kind", "snoozeUntil", "ownSnoozeCount", "remoteSnoozeCount", "revision", "actionAt", "lastActionId")) { _, _ -> }
    return OwnState(
        kind = o["kind"]?.enum<OwnKind>() ?: OwnKind.NONE,
        snoozeUntil = o.instantOrNull("snoozeUntil"),
        ownSnoozeCount = o.intOrNull("ownSnoozeCount") ?: 0,
        remoteSnoozeCount = o.intOrNull("remoteSnoozeCount") ?: 0,
        revision = o.longOrNull("revision") ?: 0,
        actionAt = o.instantOrNull("actionAt"),
        lastActionId = o.strOrNull("lastActionId"),
    )
}

private fun groupEffect(o: JsonObject, r: MemberReducer): GroupEffect {
    o.forEachKey(setOf("effectId", "type", "targetConsentEpoch", "expiresAt", "originActionId", "occurrenceId", "targetUserId",
        "membershipEpoch", "snoozeUntil", "snoozeCount", "remoteSnoozeCount", "ringingCycleId")) { _, _ -> }
    return GroupEffect(
        effectId = o.str("effectId"),
        type = o.enum("type"),
        occurrenceId = o.strOrNull("occurrenceId") ?: r.occurrenceId,
        targetUserId = o.strOrNull("targetUserId") ?: r.self,
        membershipEpoch = o.epochField("membershipEpoch").or(r.membershipEpoch),
        targetConsentEpoch = o.long("targetConsentEpoch"),
        expiresAt = o.instant("expiresAt"),
        originActionId = o.strOrNull("originActionId"),
        snoozeUntil = o.instantOrNull("snoozeUntil"),
        snoozeCount = o.intOrNull("snoozeCount"),
        remoteSnoozeCount = o.intOrNull("remoteSnoozeCount"),
        ringingCycleId = o.strOrNull("ringingCycleId"),
    )
}

private fun receiverConsent(o: JsonObject, effect: GroupEffect, r: MemberReducer): ReceiverConsent {
    o.forEachKey(setOf("allow", "epoch", "pendingRevoke", "membershipEpoch")) { _, _ -> }
    return ReceiverConsent(
        allow = o.boolOr("allow", true),
        epoch = o.longOrNull("epoch") ?: effect.targetConsentEpoch,
        pendingRevoke = o.boolOr("pendingRevoke", false),
        membershipEpoch = o.epochField("membershipEpoch").or(r.membershipEpoch),
    )
}

private val CHECK_KEYS = setOf("at", "status", "nextRingAt", "totalSnoozeCount", "canSnooze", "dismissSource", "ownKind", "dismissedHere", "journal", "effects")

/** A `check` step: only the keys it names, at its `at`. */
fun checkReducer(item: Item, where: String, r: MemberReducer, c: JsonObject) {
    val at = c.instant("at")
    c.forEachKey(CHECK_KEYS) { key, v ->
        when (key) {
            "at" -> Unit
            "status" -> item.eq("$where status", v.enum<OccurrenceStatus>(), r.status(at))
            "nextRingAt" -> item.eq("$where nextRingAt", if (v.isNull) null else v.str, r.nextRingAt(at)?.let(Instants::format))
            "totalSnoozeCount" -> item.eq("$where totalSnoozeCount", v.int(), r.totalSnoozeCount())
            "canSnooze" -> if (v.isNull) item.eq("$where canSnooze(5)", false, r.canSnooze(at, 5)) else item.eq("$where canSnooze(${v.int()})", true, r.canSnooze(at, v.int()))
            "dismissSource" -> item.eq("$where dismissSource", if (v.isNull) null else v.enum<DismissSource>(), r.dismissSource())
            "ownKind" -> item.eq("$where ownKind", v.enum<OwnKind>(), r.ownKind)
            "dismissedHere" -> item.eq("$where dismissedHere", v.bool(), r.dismissedHere)
            "journal" -> v.obj.forEach { (id, s) -> item.eq("$where journal[$id]", s.enum<JournalStatus>(), r.journalStatus(id)) }
            "effects" -> v.obj.forEach { (id, applied) -> item.eq("$where effects[$id]", applied.bool(), r.effectApplied(id)) }
        }
    }
}

/** SPEC.md 4.3: one alarm's plan against the ledger, the whole decision map of every run. */
val reconcile: SuiteRunner = SuiteRunner(mapOf("scenarios" to { suite, value, section ->
    val p = suite.params
    val alarm = p.str("alarm"); val zone = p.zone("zoneId"); val startDate = p.date("startDate"); val self = p.str("self")
    section.each(value) { s ->
        s.forEachKey(setOf("name", "note", "versions", "deletedAt", "ringableFrom", "pinned", "ledger", "runs")) { _, _ -> }
        val versions = s["versions"]?.takeUnless { it.isNull }?.arr?.map { v ->
            val o = v.obj
            o.forEachKey(setOf("version", "effectiveAt", "localTime", "weekdays", "enabled", "endDate")) { _, _ -> }
            app.larmu.core.logic.plan.ScheduleVersion(
                version = o.long("version"), effectiveAt = o.instant("effectiveAt"), localTime = o.time("localTime"),
                weekdays = o["weekdays"]?.weekdayNames() ?: java.time.DayOfWeek.entries.toSet(),
                zone = zone, startDate = startDate, endDate = o.dateOrNull("endDate"), enabled = o.boolOr("enabled", true),
            )
        }
        val plan = versions?.let { app.larmu.core.logic.plan.AlarmPlan(alarm, it, s.instantOrNull("deletedAt")) }
        val pinned = s.boolOr("pinned", false)
        s.req("runs").arr.forEachIndexed { i, runElement ->
            val run = runElement.obj
            run.forEachKey(setOf("now", "monotonicSnooze", "expected")) { _, _ -> }
            val now = run.instant("now")
            // The ledger is replayed for every run: a run's clock must not see another run's state.
            val ledger = s["ledger"]?.arr.orEmpty().map { le ->
                val o = le.obj
                o.forEachKey(setOf("version", "plannedAt", "cancelled", "finalized", "events")) { _, _ -> }
                val version = o.long("version"); val plannedAt = o.instant("plannedAt")
                val member = o["events"]?.arr?.let { events ->
                    val id = app.larmu.core.logic.plan.OccurrenceIds.occurrenceId(alarm, version, plannedAt)
                    MemberReducer(id, self, plannedAt, null).also { r -> events.forEach { applyEvent(r, it.obj) } }
                }
                app.larmu.core.logic.ring.LedgerOccurrence(version, plannedAt, o.boolOr("cancelled", false), o.boolOr("finalized", false), member)
            }
            val monotonic = run["monotonicSnooze"]?.obj?.map { (k, v) ->
                parseKey(k) to app.larmu.core.logic.ring.MonotonicSnooze(v.obj.instant("snoozeUntil"), v.obj.instant("dueAt"))
            }?.toMap().orEmpty()
            val decided = app.larmu.core.logic.ring.Reconciler.reconcile(alarm, plan, ledger, now, s.instantOrNull("ringableFrom"), monotonic, pinned)
            val actual = decided.map { (k, d) -> renderKey(k) to listOf(d.action.name, d.at?.let(Instants::format), d.until?.let(Instants::format), d.reason) }.toMap()
            val expected = run.req("expected").obj.mapValues { (_, d) ->
                val o = d.obj
                o.forEachKey(setOf("action", "at", "until", "reason")) { _, _ -> }
                listOf(o.str("action"), o.strOrNull("at"), o.strOrNull("until"), o.strOrNull("reason"))
            }
            eq("runs[$i] keys", expected.keys.sorted(), actual.keys.sorted())
            expected.forEach { (k, e) -> eq("runs[$i] $k", e, actual[k]) }
        }
    }
}))

private fun renderKey(k: app.larmu.core.logic.ring.OccurrenceKey) = "v${k.version}@${Instants.format(k.plannedAt)}"

private fun parseKey(text: String): app.larmu.core.logic.ring.OccurrenceKey {
    val m = Regex("v(0|[1-9][0-9]*)@(.+)").matchEntire(text) ?: error("not a key: $text")
    return app.larmu.core.logic.ring.OccurrenceKey(app.larmu.core.logic.protocol.Decimal64.parse(m.groupValues[1]), Instants.parse(m.groupValues[2]))
}
