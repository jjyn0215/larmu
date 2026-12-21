package app.larmu.core.logic.conformance

import app.larmu.core.logic.ActionScope
import app.larmu.core.logic.ActionType
import app.larmu.core.logic.AlarmScope
import app.larmu.core.logic.consent.ConsentPolicy
import app.larmu.core.logic.consent.ConsentSource
import app.larmu.core.logic.consent.LocalConsent
import app.larmu.core.logic.consent.Participation
import app.larmu.core.logic.consent.Reconsent
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

private val PARTICIPATION_KEYS = setOf(
    "alarmId", "userId", "optedIn", "revision", "membershipEpoch", "snoozeMinutes", "dismissScope", "snoozeScope",
    "allowRemoteDismiss", "allowRemoteSnooze", "dismissConsentEpoch", "snoozeConsentEpoch",
)

/**
 * A participation with the fixtures' defaults (SPEC.md 5.3): alarmId the suite's alarm, optedIn true, revision "1",
 * membershipEpoch "7" (a missing key; null is none), snoozeMinutes 5, both scopes SELF_DEVICES, both allows false, epochs "0".
 */
fun participation(o: JsonObject, alarm: String, user: String?): Participation {
    o.forEachKey(PARTICIPATION_KEYS) { _, _ -> }
    return Participation(
        alarmId = o.strOrNull("alarmId") ?: alarm,
        userId = o.strOrNull("userId") ?: user ?: error("no userId"),
        optedIn = o.boolOr("optedIn", true),
        revision = o.longOrNull("revision") ?: 1,
        membershipEpoch = o.epochField("membershipEpoch").or(7),
        snoozeMinutes = o.intOrNull("snoozeMinutes") ?: 5,
        dismissScope = o["dismissScope"]?.enum<ActionScope>() ?: ActionScope.SELF_DEVICES,
        snoozeScope = o["snoozeScope"]?.enum<ActionScope>() ?: ActionScope.SELF_DEVICES,
        allowRemoteDismiss = o.boolOr("allowRemoteDismiss", false),
        allowRemoteSnooze = o.boolOr("allowRemoteSnooze", false),
        dismissConsentEpoch = o.longOrNull("dismissConsentEpoch") ?: 0,
        snoozeConsentEpoch = o.longOrNull("snoozeConsentEpoch") ?: 0,
    )
}

/** Compares the participation fields an `expected` names (and only those listed in [also] besides). */
private fun Item.participationFields(where: String, expected: JsonObject, actual: Participation, also: Set<String> = emptySet(), extra: (String, JsonElement) -> Unit = { k, _ -> error("unknown key $k") }) {
    expected.forEachKey(PARTICIPATION_KEYS + also) { key, v ->
        when (key) {
            "alarmId" -> eq("$where alarmId", v.str, actual.alarmId)
            "userId" -> eq("$where userId", v.str, actual.userId)
            "optedIn" -> eq("$where optedIn", v.bool(), actual.optedIn)
            "revision" -> eq("$where revision", v.dec(), actual.revision)
            "membershipEpoch" -> eq("$where membershipEpoch", if (v.isNull) null else v.dec(), actual.membershipEpoch)
            "snoozeMinutes" -> eq("$where snoozeMinutes", v.int(), actual.snoozeMinutes)
            "dismissScope" -> eq("$where dismissScope", v.enum<ActionScope>(), actual.dismissScope)
            "snoozeScope" -> eq("$where snoozeScope", v.enum<ActionScope>(), actual.snoozeScope)
            "allowRemoteDismiss" -> eq("$where allowRemoteDismiss", v.bool(), actual.allowRemoteDismiss)
            "allowRemoteSnooze" -> eq("$where allowRemoteSnooze", v.bool(), actual.allowRemoteSnooze)
            "dismissConsentEpoch" -> eq("$where dismissConsentEpoch", v.dec(), actual.dismissConsentEpoch)
            "snoozeConsentEpoch" -> eq("$where snoozeConsentEpoch", v.dec(), actual.snoozeConsentEpoch)
            else -> extra(key, v)
        }
    }
}

private fun JsonElement.types(): Set<ActionType> = arr.map { it.enum<ActionType>() }.toSet()
private fun Set<ActionType>.sortedNames() = map { it.name }.sorted()
private fun JsonElement.sortedNames() = arr.map { it.enum<ActionType>().name }.sorted()

/** SPEC.md 5.3 `policy` and `localConsent` (the rest is the server's). */
val consent = SuiteRunner(
    mapOf(
        "policy" to { suite, value, section ->
            val alarm = suite.params.str("alarm")
            section.each(value) { c ->
                var p = participation(c.req("start").obj, alarm, null)
                c.req("ops").arr.forEachIndexed { i, opElement ->
                    val op = opElement.obj
                    when (val name = op.str("op")) {
                        "setAllow" -> p = ConsentPolicy.setAllow(p, op.enum("type"), op.bool("allow"))
                        "revoke" -> p = ConsentPolicy.revoke(p, op.req("types").types())
                        "setScope" -> {
                            val (result, next) = ConsentPolicy.setScope(p, op.enum("type"), op.enum("scope"), op.enum<AlarmScope>("alarmScope"))
                            eq("ops[$i] setScope", op.str("expect"), result.name)
                            p = next
                        }
                        else -> error("unknown op \"$name\"")
                    }
                }
                participationFields("expected", c.req("expected").obj, p)
            }
        },
        "localConsent" to { suite, value, section ->
            val alarm = suite.params.str("alarm")
            section.each(value) { c -> runLocal(this, c, alarm, null) }
        },
    ),
)

/** SPEC.md 5.5: every section is the device's. */
val reconsent = SuiteRunner(
    mapOf(
        "base" to { suite, value, section ->
            val alarm = suite.params.str("alarm"); val user = suite.params.str("user")
            section.each(value) { c ->
                val confirmed = participation(c.req("confirmed").obj, alarm, user)
                val response = c["response"]?.takeUnless { it.isNull }?.let { participation(it.obj, alarm, user) }
                val revoked = c.req("revoked").types()
                val e = c.req("expected").obj
                if (e["error"]?.bool() == true) {
                    e.forEachKey(setOf("error")) { _, _ -> }
                    refuses("base") { Reconsent.base(confirmed, revoked, response) }
                } else {
                    val b = Reconsent.base(confirmed, revoked, response)
                    e.forEachKey(setOf("turnedOff", "expectedRevision", "decision", "revision")) { key, v ->
                        when (key) {
                            "turnedOff" -> eq("turnedOff", v.sortedNames(), b.turnedOff.sortedNames())
                            "expectedRevision" -> eq("expectedRevision", v.dec(), b.expectedRevision)
                            "decision" -> eq("decision", v.str, b.decision.name)
                            "revision" -> eq("revision", v.dec(), b.revision)
                        }
                    }
                }
            }
        },
        "simulated" to { suite, value, section ->
            val alarm = suite.params.str("alarm"); val user = suite.params.str("user")
            section.each(value) { c ->
                val confirmed = participation(c.req("confirmed").obj, alarm, user)
                val server = c.req("otherWrites").arr.fold(confirmed) { s, w ->
                    val o = w.obj
                    when (val name = o.str("op")) {
                        "setAllow" -> ConsentPolicy.setAllow(s, o.enum("type"), o.bool("allow"))
                        "bump" -> s.copy(revision = s.revision + 1)
                        else -> error("unknown op \"$name\"")
                    }
                }
                val revoked = c.req("revoked").types()
                val response = ConsentPolicy.revoke(server, revoked)
                val b = Reconsent.base(confirmed, revoked, response)
                c.req("expected").obj.forEachKey(setOf("decision", "revision", "dismissConsentEpoch", "snoozeConsentEpoch")) { key, v ->
                    when (key) {
                        "decision" -> eq("decision", v.str, b.decision.name)
                        "revision" -> eq("revision", v.dec(), b.revision)
                        "dismissConsentEpoch" -> eq("dismissConsentEpoch", v.dec(), response.dismissConsentEpoch)
                        "snoozeConsentEpoch" -> eq("snoozeConsentEpoch", v.dec(), response.snoozeConsentEpoch)
                    }
                }
            }
        },
        "adopt" to { suite, value, section ->
            val alarm = suite.params.str("alarm"); val user = suite.params.str("user")
            section.each(value) { c ->
                val accepted = when (val r = c.str("result")) { "ACCEPTED" -> true; "REJECTED" -> false; else -> error("unknown result \"$r\"") }
                val a = Reconsent.adopt(accepted, c.req("pendingGrant").types(), participation(c.req("server").obj, alarm, user))
                participationFields("expected", c.req("expected").obj, a.participation, setOf("source", "unmet")) { key, v ->
                    when (key) {
                        "source" -> eq("source", v.enum<ConsentSource>(), a.source)
                        "unmet" -> eq("unmet", v.sortedNames(), a.unmet.sortedNames())
                    }
                }
            }
        },
        "local" to { suite, value, section ->
            val alarm = suite.params.str("alarm"); val user = suite.params.str("user")
            section.each(value) { c -> runLocal(this, c, alarm, user) }
        },
    ),
)

private val LOCAL_CHECK_KEYS = setOf(
    "allows", "pending", "pendingRevoke", "receiver", "revision", "pendingGrant", "grantBase", "baseAllowed", "revokedSince",
    "source", "unmet", "dismissConsentEpoch",
)

/** The device's consent copy (5.3 `localConsent`, 5.5 `local`): ops in order, each check at that point. */
private fun runLocal(item: Item, c: JsonObject, alarm: String, user: String?) {
    val local = LocalConsent(participation(c.req("confirmed").obj, alarm, user))
    fun p(e: JsonElement) = participation(e.obj, alarm, user)
    c.req("steps").arr.forEachIndexed { i, stepElement ->
        val step = stepElement.obj
        val where = "steps[$i]"
        if ("check" in step) {
            step.forEachKey(setOf("check")) { _, _ -> } // a check step carries nothing else
            step.req("check").obj.forEachKey(LOCAL_CHECK_KEYS) { key, v ->
                when (key) {
                    "allows" -> v.obj.forEach { (t, b) -> item.eq("$where allows[$t]", b.bool(), local.allows(t.let { ActionType.valueOf(it) })) }
                    "pending", "pendingRevoke" -> item.eq("$where $key", v.sortedNames(), local.pendingRevoke.sortedNames())
                    "receiver" -> {
                        val o = v.obj
                        o.forEachKey(setOf("type", "allow", "epoch", "pendingRevoke")) { _, _ -> }
                        val r = local.receiver(o.enum("type"))
                        item.eq("$where receiver", listOf(o.bool("allow"), o.long("epoch"), o.bool("pendingRevoke")), listOf(r.allow, r.epoch, r.pendingRevoke))
                    }
                    "revision" -> item.eq("$where revision", v.dec(), local.confirmed.revision)
                    "dismissConsentEpoch" -> item.eq("$where dismissConsentEpoch", v.dec(), local.confirmed.dismissConsentEpoch)
                    "pendingGrant" -> item.eq("$where pendingGrant", if (v.isNull) null else v.sortedNames(), local.pendingGrant?.types?.sortedNames())
                    "grantBase" -> item.eq("$where grantBase", if (v.isNull) null else v.dec(), local.pendingGrant?.baseRevision)
                    "baseAllowed" -> item.eq("$where baseAllowed", v.sortedNames(), local.pendingGrant?.baseAllowed?.sortedNames())
                    "revokedSince" -> item.eq("$where revokedSince", v.sortedNames(), local.pendingGrant?.revokedSince?.sortedNames())
                    "source" -> item.eq("$where source", v.enum<ConsentSource>(), local.source)
                    "unmet" -> item.eq("$where unmet", v.sortedNames(), local.unmet.sortedNames())
                }
            }
            return@forEachIndexed
        }
        step.forEachKey(setOf("op", "types", "server", "answer", "response", "expect")) { _, _ -> }
        val expect = step.strOrNull("expect")
        // The inputs are read before the operation: a bad input is a fixture error, never the implementation's refusal.
        fun types() = step.req("types").types()
        /** `expect: "ERROR"`: the operation must refuse (and change nothing, which a later check sees); no other `expect` here. */
        fun refusable(name: String, block: () -> Unit) = when (expect) {
            null -> block()
            "ERROR" -> item.refuses("$where $name", block)
            else -> error("$where: $name takes no expect \"$expect\" but ERROR")
        }
        fun noExpect() = require(expect == null) { "$where: this op takes no expect" }
        when (val op = step.str("op")) {
            "revokeLocally" -> { noExpect(); local.revokeLocally(types()) }
            "revokeSettled" -> { val t = types(); val a = p(step.req("answer")); refusable(op) { local.revokeSettled(t, a) } }
            "revokeDropped" -> { noExpect(); local.revokeDropped(types()) }
            "applyServer" -> {
                val server = p(step.req("server"))
                if (expect == "ERROR") item.refuses("$where applyServer") { local.applyServer(server) }
                else item.eq("$where applyServer", step.str("expect"), local.applyServer(server).name)
            }
            "grantLocally" -> { val t = types(); refusable(op) { local.grantLocally(t) } }
            "base" -> {
                val response = step.req("response").takeUnless { it.isNull }?.let(::p)
                if (expect == "ERROR") item.refuses("$where base") { local.base(response) }
                else item.eq("$where base", step.str("expect"), local.base(response).let { "${it.decision} ${it.revision}" })
            }
            "accept" -> { val r = p(step.req("response")); refusable(op) { local.accept(r) } }
            "reject" -> { val r = p(step.req("server")); refusable(op) { local.reject(r) } }
            "clearUnmet" -> { noExpect(); local.clearUnmet() }
            else -> error("unknown op \"$op\"")
        }
    }
}
