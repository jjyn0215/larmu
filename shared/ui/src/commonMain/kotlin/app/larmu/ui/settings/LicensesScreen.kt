package app.larmu.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.larmu.shared.domain.AlarmSound
import app.larmu.ui.components.SubBar
import app.larmu.ui.editor.soundNameRes
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.about_fonts
import app.larmu.ui.resources.about_libraries
import app.larmu.ui.resources.about_licenses
import app.larmu.ui.resources.about_sounds
import app.larmu.ui.resources.about_soundsNote
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import app.larmu.ui.together.Divider
import app.larmu.ui.together.GlassList
import app.larmu.ui.together.ListRow
import app.larmu.ui.together.SectionTitle
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.stringResource

/** One library the app ships, as the build exported it (`files/aboutlibraries.json`, androidApp/build.gradle.kts). */
data class OpenSourceLibrary(val name: String, val version: String?, val licenses: List<String>)

/**
 * Reads the exported library list: name, version and license names (the license's own name when the export has it, else its
 * id). Unknown or missing fields are skipped, never an error; sorted by name.
 */
fun parseLibraries(json: String): List<OpenSourceLibrary> {
    val root = runCatching { Json.parseToJsonElement(json).jsonObject }.getOrNull() ?: return emptyList()
    val names = (root["licenses"] as? JsonObject).orEmpty().mapValues { (id, v) -> (v as? JsonObject)?.get("name")?.jsonPrimitive?.content ?: id }
    return (root["libraries"] as? JsonArray).orEmpty().mapNotNull { e ->
        val o = e as? JsonObject ?: return@mapNotNull null
        val name = o["name"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: o["uniqueId"]?.jsonPrimitive?.content ?: return@mapNotNull null
        val licenses = (o["licenses"] as? JsonArray).orEmpty().map { id -> id.jsonPrimitive.content.let { names[it] ?: it } }
        OpenSourceLibrary(name, o["artifactVersion"]?.jsonPrimitive?.content, licenses)
    }.distinctBy { it.name to it.version }.sortedBy { it.name.lowercase() }
}

private fun JsonObject?.orEmpty(): JsonObject = this ?: JsonObject(emptyMap())
private fun JsonArray?.orEmpty(): JsonArray = this ?: JsonArray(emptyList())

/**
 * 설정 > 정보 > 오픈소스 라이선스 (docs/sound-plan.md 1.3): the alarm sounds with their makers (all CC0, credited anyway) and the
 * libraries the app ships with their licenses.
 */
@OptIn(ExperimentalResourceApi::class)
@Composable
fun LicensesScreen(onBack: () -> Unit) {
    val libraries by produceState<List<OpenSourceLibrary>?>(null) {
        value = runCatching { parseLibraries(Res.readBytes("files/aboutlibraries.json").decodeToString()) }.getOrDefault(emptyList())
    }
    val type = LocalAppTypography.current
    val live = LocalLiveColors.current
    Column(Modifier.fillMaxSize()) {
        SubBar(stringResource(Res.string.about_licenses), onBack = onBack)
        val bottom = WindowInsets.navigationBars.asPaddingValues(LocalDensity.current).calculateBottomPadding()
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = Dimens.gutter, end = Dimens.gutter, bottom = bottom + 32.dp)) {
            SectionTitle(stringResource(Res.string.about_sounds))
            GlassList {
                AlarmSound.BUNDLED.forEachIndexed { i, id ->
                    if (i > 0) Divider()
                    val credit = AlarmSound.credit(id)
                    ListRow(stringResource(soundNameRes(id)), credit?.let { "${it.author}, ${it.site}, ${licenseName(it.license)}" })
                }
            }
            AppText(stringResource(Res.string.about_soundsNote), Modifier.padding(start = 4.dp, end = 4.dp, top = 10.dp),
                style = type.label.copy(fontWeight = FontWeight(400)), color = live.ink2)
            SectionTitle(stringResource(Res.string.about_fonts), modifier = Modifier.padding(top = Dimens.section))
            GlassList { ListRow("Pretendard", "Kil Hyung-jin, SIL Open Font License 1.1") }
            val list = libraries
            if (!list.isNullOrEmpty()) {
                SectionTitle(stringResource(Res.string.about_libraries), modifier = Modifier.padding(top = Dimens.section))
                GlassList {
                    list.forEachIndexed { i, lib ->
                        if (i > 0) Divider()
                        ListRow(lib.name, listOfNotNull(lib.version, lib.licenses.joinToString().ifEmpty { null }).joinToString(", "), minHeight = 56.dp)
                    }
                }
            }
        }
    }
}

private fun licenseName(spdx: String) = when (spdx) {
    "CC0-1.0" -> "CC0 1.0"
    else -> spdx
}
