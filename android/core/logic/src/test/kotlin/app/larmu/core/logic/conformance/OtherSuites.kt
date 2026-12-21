package app.larmu.core.logic.conformance

import app.larmu.core.logic.protocol.AckReason
import app.larmu.core.logic.protocol.AckStatus
import app.larmu.core.logic.protocol.AlarmUpsertBody
import app.larmu.core.logic.protocol.Decimal64
import app.larmu.core.logic.protocol.Decoded
import app.larmu.core.logic.protocol.MessageType
import app.larmu.core.logic.protocol.Receiver
import app.larmu.core.logic.protocol.ReceiverContext
import app.larmu.core.logic.protocol.ScheduleDto
import app.larmu.core.logic.protocol.Wire
import app.larmu.core.logic.sound.AlarmSounds
import app.larmu.core.logic.sound.Plays
import app.larmu.core.logic.sun.Iso6709
import app.larmu.core.logic.sun.SunDay
import app.larmu.core.logic.sun.SunTimes
import app.larmu.core.logic.sun.ZoneTable
import app.larmu.core.logic.time.Instants
import app.larmu.core.logic.time.WallClock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import java.nio.file.Files
import java.time.Duration
import java.time.Instant
import kotlin.math.abs

/** SPEC.md 6.1 (`resourcePath` is the desktop's JVM path; this app plays res/raw). */
val sound = SuiteRunner(mapOf(
    "constants" to { _, value, section ->
        section.item("constants") {
            value.obj.forEachKey(setOf("default", "fallback", "systemDefault", "bundled")) { key, v ->
                when (key) {
                    "default" -> eq("default", v.str, AlarmSounds.DEFAULT)
                    "fallback" -> eq("fallback", v.str, AlarmSounds.FALLBACK)
                    "systemDefault" -> eq("systemDefault", v.str, AlarmSounds.SYSTEM_DEFAULT)
                    "bundled" -> eq("bundled", v.arr.map { it.str }, AlarmSounds.BUNDLED)
                }
            }
        }
    },
    "ids" to { _, value, section ->
        section.each(value) { c ->
            c.forEachKey(setOf("id", "known", "wellFormed")) { _, _ -> }
            val id = c.str("id")
            eq("known", c.bool("known"), AlarmSounds.isKnown(id))
            eq("wellFormed", c.bool("wellFormed"), AlarmSounds.isWellFormed(id))
        }
    },
    "resolve" to { _, value, section ->
        section.each(value) { c ->
            c.forEachKey(setOf("id", "hasSystemAlarmSound", "plays")) { _, _ -> }
            val plays = when (val p = AlarmSounds.resolve(c.str("id"), c.bool("hasSystemAlarmSound"))) {
                Plays.System -> "SYSTEM"
                is Plays.Bundled -> p.id
            }
            eq("plays", c.str("plays"), plays)
        }
    },
))

/** SPEC.md 6.2. */
val sunTimes = SuiteRunner(
    mapOf(
        "cases" to { suite, value, section ->
            val tolerance = Duration.ofMinutes(suite.params.int("toleranceMinutes").toLong())
            section.each(value) { c ->
                c.forEachKey(setOf("name", "zone", "date", "lat", "lon", "sunrise", "sunset", "polar")) { _, _ -> }
                val zone = c.zone("zone")
                val (lat, lon) = if ("lat" in c || "lon" in c) c.double("lat") to c.double("lon")
                    else ZoneTable.find(zone.id)?.let { it.latitude to it.longitude } ?: error("${zone.id} has no representative place")
                val day = SunTimes.at(lat, lon, zone, c.date("date"))
                val polar = c.strOrNull("polar")
                if (polar != null) {
                    require("sunrise" !in c && "sunset" !in c) { "polar with sunrise or sunset" }
                    val expected = when (polar) { "day" -> SunDay.PolarDay; "night" -> SunDay.PolarNight; else -> error("unknown polar \"$polar\"") }
                    eq("polar", expected, day)
                } else {
                    val rises = day as? SunDay.Rises
                    if (rises == null) { fail("sunrise and sunset 기대 <${c.str("sunrise")}, ${c.str("sunset")}> 실제 <$day>"); return@each }
                    near("sunrise", WallClock.toInstant(c.localDateTime("sunrise"), zone), rises.sunrise, tolerance)
                    near("sunset", WallClock.toInstant(c.localDateTime("sunset"), zone), rises.sunset, tolerance)
                }
            }
        },
        "places" to { _, value, section ->
            section.each(value) { c ->
                c.forEachKey(setOf("zone", "position", "lat", "lon", "country")) { _, _ -> }
                val place = ZoneTable.find(c.str("zone"))
                val position = c.strOrNull("position")
                if (position == null) {
                    require(c.req("lat").isNull && c.req("lon").isNull && c.req("country").isNull) { "no position but a place" }
                    eq("place", null, place)
                } else {
                    val lat = c.double("lat"); val lon = c.double("lon")
                    eq("country", c.str("country"), place?.country)
                    eq("position", position, place?.position)
                    within("table lat", lat, place?.latitude); within("table lon", lon, place?.longitude)
                    val (readLat, readLon) = Iso6709.parse(position)
                    within("read lat", lat, readLat); within("read lon", lon, readLon)
                }
            }
        },
    ),
    params = { suite, item ->
        // The whole table equals zoneTable: no zone more or less, the same country and the same read coordinates.
        val file = suite.dir.resolve(suite.params.str("zoneTable"))
        val zones = Json.parseToJsonElement(String(Files.readAllBytes(file), Charsets.UTF_8)).obj.req("zones").obj
        item.eq("zones", zones.keys, ZoneTable.all.keys)
        val differing = zones.filter { (zone, v) ->
            val place = ZoneTable.find(zone) ?: return@filter false
            val (lat, lon) = Iso6709.parse(v.obj.str("position"))
            place.country != v.obj.str("country") || abs(place.latitude - lat) > 1e-6 || abs(place.longitude - lon) > 1e-6
        }.keys
        item.eq("zones whose country or place differs", emptySet<String>(), differing)
    },
)

private fun JsonObject.double(key: String): Double {
    val p = req(key) as? JsonPrimitive ?: error("\"$key\": not a number")
    require(!p.isString) { "\"$key\": a number written as a string" }
    return p.doubleOrNull ?: error("\"$key\": not a number")
}

private fun Item.near(what: String, expected: Instant, actual: Instant, tolerance: Duration) =
    truth("$what 기대 <${Instants.format(expected)} ±${tolerance.toMinutes()}분> 실제 <${Instants.format(actual)}>",
        Duration.between(expected, actual).abs() <= tolerance)

private fun Item.within(what: String, expected: Double, actual: Double?) =
    truth("$what 기대 <$expected ±1e-6> 실제 <$actual>", actual != null && abs(actual - expected) <= 1e-6)

/** SPEC.md 6.3, the receiving side: golden, decimal, forwardCompat, validator, leftGroup, instants. */
val protocol = SuiteRunner(mapOf(
    "golden" to { _, value, section ->
        section.each(value) { c ->
            c.forEachKey(setOf("name", "wire", "fcmBytes", "fcmData")) { _, _ -> }
            val wire = c.str("wire")
            val decoded = Wire.decode(wire) as? Decoded.Ok ?: error("not decoded: ${Wire.decode(wire)}")
            val envelope = decoded.envelope
            eq("wire written again", wire, Wire.encode(envelope))
            eq("body written again", envelope.payload, Wire.encodeBody(decoded.body))
            val data = Wire.fcmData(envelope)
            eq("fcmData", c.req("fcmData").obj.mapValues { it.value.str }, data)
            eq("fcmBytes", c.int("fcmBytes"), Wire.fcmBytes(data))
            eq("read back from fcmData", decoded, Wire.fromFcmData(data))
            truth("fcmBytes ${Wire.fcmBytes(data)} over the limit ${Wire.FCM_LIMIT_BYTES}", Wire.fits(data))
            if (envelope.type == MessageType.STOP_OCCURRENCE) truth("STOP fcmBytes ${Wire.fcmBytes(data)} over 1500", Wire.fcmBytes(data) <= STOP_COMPACT_BYTES)
            (decoded.body as? AlarmUpsertBody)?.let { eq("schedule to the domain and back", it.definition.schedule, ScheduleDto.from(it.definition.schedule.toDomain())) }
        }
    },
    "decimal" to { _, value, section ->
        value.obj.forEachKey(setOf("valid", "invalid")) { key, list ->
            list.arr.forEachIndexed { i, v ->
                section.item("decimal/$key[$i]") {
                    val text = v.str
                    if (key == "valid") eq("\"$text\" written again", text, Decimal64.format(Decimal64.parse(text)))
                    else refuses("\"$text\"") { Decimal64.parse(text) }
                }
            }
        }
    },
    "forwardCompat" to { _, value, section ->
        val o = value.obj
        o.forEachKey(setOf("base", "withUnknownFields", "fcmWithUnknownKey", "newerSchema", "unknownTypeSameSchema", "notAnObject", "notJson")) { _, _ -> }
        val base = Wire.decode(o.str("base"))
        section.item("forwardCompat/base") { truth("base 기대 <decoded> 실제 <$base>", base is Decoded.Ok) }
        section.item("forwardCompat/withUnknownFields") {
            val extended = Wire.decode(o.str("withUnknownFields")) as? Decoded.Ok ?: error("not decoded")
            val ok = base as Decoded.Ok
            eq("envelope (payload text aside)", ok.envelope, extended.envelope.copy(payload = ok.envelope.payload))
            eq("body", ok.body, extended.body)
        }
        section.item("forwardCompat/fcmWithUnknownKey") {
            eq("read from fcm data", base, Wire.fromFcmData(o.req("fcmWithUnknownKey").obj.mapValues { it.value.str }))
        }
        section.item("forwardCompat/newerSchema") {
            val text = o.str("newerSchema")
            eq("ack", Decoded.Rejected(AckStatus.UNSUPPORTED, AckReason.SCHEMA_VERSION, eventIdOf(text)), Wire.decode(text))
        }
        section.item("forwardCompat/unknownTypeSameSchema") {
            val text = o.str("unknownTypeSameSchema")
            eq("ack", Decoded.Rejected(AckStatus.FAILED, AckReason.MALFORMED, eventIdOf(text)), Wire.decode(text))
        }
        for (key in listOf("notAnObject", "notJson")) section.item("forwardCompat/$key") {
            eq("ack", Decoded.Rejected(AckStatus.FAILED, AckReason.NOT_JSON_OBJECT, null), Wire.decode(o.str(key)))
        }
    },
    "validator" to { _, value, section ->
        val o = value.obj
        o.forEachKey(setOf("base", "ctx", "cases")) { _, _ -> }
        receiverCases(section, o.req("base").obj, o.req("ctx").obj, o.req("cases"))
    },
    // The same checks on validator's base and ctx: a group message where this device is in no such group.
    "leftGroup" to { suite, value, section ->
        val v = suite.root.req("validator").obj
        receiverCases(section, v.req("base").obj, v.req("ctx").obj, value)
    },
    "instants" to { _, value, section ->
        section.each(value) { c ->
            c.forEachKey(setOf("in", "out")) { _, _ -> }
            eq("out", c.str("out"), Instants.format(Instants.parse(c.str("in"))))
        }
    },
))

/** SPEC.md 6.3 `validator`: [base] with each case's `set` and `remove`, [baseCtx] with its `ctx`, checked at `now`. */
private fun receiverCases(section: Section, base: JsonObject, baseCtx: JsonObject, cases: JsonElement) {
    section.each(cases) { c ->
        c.forEachKey(setOf("name", "set", "remove", "ctx", "now", "expect", "reason")) { _, _ -> }
        val removed = c["remove"]?.arr?.map { it.str }.orEmpty().toSet()
        val message = JsonObject(base + c["set"]?.obj.orEmpty() - removed)
        val ctx = receiverContext(JsonObject(baseCtx + c["ctx"]?.obj.orEmpty()))
        val result = Receiver.receive(Wire.decode(message), ctx, c.instant("now"))
        val expect = c.strOrNull("expect")
        val actual = (result as? Decoded.Rejected)?.let { "${it.status} ${it.reason}" }
        eq("ack", expect?.let { "$it ${c.str("reason")}" }, actual)
        if (expect == null) require("reason" !in c || c.req("reason").isNull) { "a reason without an expected ack" }
    }
}

/** SPEC.md 6.3 golden: a STOP command stays compact. */
private const val STOP_COMPACT_BYTES = 1_500

private fun eventIdOf(text: String): String? = (Json.parseToJsonElement(text).obj["eventId"] as? JsonPrimitive)?.content

private fun receiverContext(o: JsonObject): ReceiverContext {
    o.forEachKey(setOf("userId", "deviceId", "sessionEpoch", "membershipEpochs")) { _, _ -> }
    return ReceiverContext(o.str("userId"), o.str("deviceId"), o.long("sessionEpoch"), o.req("membershipEpochs").obj.mapValues { it.value.dec() })
}

