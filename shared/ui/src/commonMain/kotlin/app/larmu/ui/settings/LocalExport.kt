package app.larmu.ui.settings

import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.AppPrefs
import app.larmu.ui.platform.HistoryEntry
import app.larmu.ui.platform.HistorySource
import kotlinx.datetime.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * 이 기기 데이터 내보내기 (A8, design `M.exportData` signed out): my alarms on this device, this device's history and the
 * settings — mine only: never another member's responses or a push token (`data.exc1`), nothing from the server. The same
 * shape on every platform.
 */
fun localExportJson(at: Instant, prefs: AppPrefs, alarms: List<AlarmItem>, history: List<HistoryEntry>): String {
    val json = buildJsonObject {
        put("exportedAt", at.toString())
        put("scope", "this device only")
        putJsonObject("settings") {
            put("language", prefs.language)
            put("hourCycle", prefs.h24?.let { if (it) "H23" else "H12" })
            put("weekStart", prefs.weekStart?.name)
            put("theme", prefs.theme?.name)
            put("defaultZone", prefs.defaultZone)
            put("volumeKeys", prefs.volumeKeys.name)
        }
        putJsonArray("alarms") {
            alarms.forEach { a ->
                addJsonObject {
                    put("id", a.id)
                    put("name", a.title)
                    put("time", a.time.toString().take(5))
                    putJsonArray("days") { kotlinx.datetime.DayOfWeek.entries.filter { it in a.weekdays }.forEach { add(it.name) } }
                    put("tz", a.zoneId)
                    put("kind", if (a.group == null) "personal" else "group")
                    put("enabled", a.enabled)
                }
            }
        }
        putJsonArray("myHistory") {
            history.filter { it.source == HistorySource.DEVICE }.forEach { e ->
                addJsonObject {
                    put("at", e.at.toString())
                    put("kind", e.kind.name)
                    put("alarm", e.title)
                    put("store", "local")
                }
            }
        }
        putJsonArray("excluded") { add("otherMembersResponses"); add("pushTokens") }
    }
    return PRETTY.encodeToString(JsonObject.serializer(), json)
}

private val PRETTY = Json { prettyPrint = true }
