package app.larmu.shared

import app.larmu.shared.domain.AlarmSound
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The bundled sounds (ui-contract/sound, written by tools/sound/prep.py) and the shared id list are one list: same ids in the
 * same order, the same default, a WAV for each, and every sound credited (docs/sound-plan.md 1.3).
 */
class SoundManifestTest {
    private val dir = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "ui-contract/sound") }.first { it.isDirectory }
    private val manifest = Json.parseToJsonElement(File(dir, "manifest.json").readText()).jsonObject
    private val sounds = manifest.getValue("sounds").jsonArray.map { it.jsonObject }

    private fun String.field(o: kotlinx.serialization.json.JsonObject) = o.getValue(this).jsonPrimitive.content

    @Test fun ids_order_and_default_match_the_shared_list() {
        assertEquals(AlarmSound.BUNDLED, sounds.map { "id".field(it) })
        assertEquals(AlarmSound.DEFAULT, "default".field(manifest))
        assertEquals(AlarmSound.FALLBACK, "fallback".field(manifest))
        assertEquals(listOf(AlarmSound.DEFAULT), sounds.filter { it.getValue("default").jsonPrimitive.boolean }.map { "id".field(it) })
    }

    @Test fun ramps_match_the_shared_table() {
        sounds.forEach { s ->
            val ramp = s.getValue("ramp").jsonObject
            val expected = AlarmSound.ramp("id".field(s))
            assertEquals(expected.seconds, "seconds".field(ramp).toDouble().toInt(), "id".field(s))
            assertEquals(expected.fromDb, "fromDb".field(ramp).toDouble(), "id".field(s))
        }
        assertEquals(AlarmSound.Ramp.NONE, AlarmSound.ramp(AlarmSound.SYSTEM_DEFAULT))
        val r = AlarmSound.ramp(AlarmSound.WIND_CHIMES)
        assertEquals(0.0316, r.gainAt(0.0), 0.0001)
        assertEquals(1.0, r.gainAt(20.0))
        assertEquals(0.1, r.gainAt(r.seconds / 3.0), 0.0001)
    }

    @Test fun every_sound_has_its_file_and_a_credit() {
        sounds.forEach { s ->
            val id = "id".field(s)
            val wav = File(dir, "file".field(s))
            assertTrue(wav.isFile && wav.readBytes().copyOfRange(8, 12).decodeToString() == "WAVE", "$id: missing WAV")
            val ogg = File(dir, "ogg".field(s))
            assertTrue(ogg.isFile && ogg.readBytes().copyOfRange(0, 4).decodeToString() == "OggS", "$id: missing OGG")
            val credit = s.getValue("credit").jsonObject
            listOf("author", "site", "url", "license", "licenseUrl", "title", "changes").forEach {
                assertTrue(it.field(credit).isNotBlank(), "$id: credit.$it")
            }
            assertEquals("CC0-1.0", "license".field(credit), "$id: only CC0 sounds are bundled (decision D11)")
            assertEquals(AlarmSound.Credit("author".field(credit), "site".field(credit), "siteUrl".field(credit), "url".field(credit), "license".field(credit)),
                AlarmSound.credit(id), "$id: the shared credit table")
            val name = s.getValue("name").jsonObject
            assertTrue("ko".field(name).isNotBlank() && "en".field(name).isNotBlank(), "$id: names")
        }
    }

    @Test fun sources_are_the_files_their_hashes_name() {
        val root = dir.parentFile.parentFile
        sounds.forEach { s ->
            val p = s.getValue("provenance").jsonObject
            val bytes = File(root, "source".field(p)).readBytes()
            val hex = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            assertEquals("sourceSha256".field(p), hex, "${"id".field(s)}: source changed")
        }
    }
}
