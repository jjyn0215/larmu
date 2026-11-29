package app.larmu.ui.settings

import app.larmu.ui.editor.WEEKDAYS
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.AppPrefs
import app.larmu.ui.platform.HistoryEntry
import app.larmu.ui.platform.HistoryKind
import app.larmu.ui.platform.HistorySource
import app.larmu.ui.platform.VolumeKeyAction
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals

/** A8 이 기기 데이터 내보내기: mine only, this device's lines only, what is left out said. */
class LocalExportTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    @Test fun theFileHoldsMineOnly() {
        val at = Instant.parse("2026-10-23T22:00:00Z")
        val alarm = AlarmItem("a-1", "출근", LocalTime(7, 5), WEEKDAYS, "Asia/Seoul", true)
        val history = listOf(HistoryEntry("k1", at, "a-1", "출근", HistoryKind.DISMISS, HistorySource.DEVICE),
            HistoryEntry("k2", at, "a-1", "출근", HistoryKind.UNKNOWN, HistorySource.ACCOUNT))
        val json = Json.parseToJsonElement(localExportJson(at, AppPrefs(volumeKeys = VolumeKeyAction.SNOOZE), listOf(alarm), history)).jsonObject
        assertEquals("this device only", json["scope"]!!.jsonPrimitive.content)
        val a = json["alarms"]!!.jsonArray.single().jsonObject
        assertEquals(listOf("07:05", "personal", "Asia/Seoul"), listOf(a["time"], a["kind"], a["tz"]).map { it!!.jsonPrimitive.content })
        assertEquals(5, a["days"]!!.jsonArray.size)
        assertEquals(1, json["myHistory"]!!.jsonArray.size, "this device's lines only")
        assertEquals("SNOOZE", json["settings"]!!.jsonObject["volumeKeys"]!!.jsonPrimitive.content)
        assertEquals(listOf("otherMembersResponses", "pushTokens"), json["excluded"]!!.jsonArray.map { it.jsonPrimitive.content })
    }
}
