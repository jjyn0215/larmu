package app.larmu.ui.text

import androidx.compose.ui.text.font.FontFamily
import app.larmu.ui.contract.LarmuLanguages
import app.larmu.ui.theme.typographyFor
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** docs/i18n-plan.md 2.3: the same resolution table as the web (ui-contract/i18n/resolve-cases.json). */
class LanguageTagsTest {
    private val cases = Json.parseToJsonElement(File(requireNotNull(System.getProperty("larmu.resolveCases")) { "larmu.resolveCases not set" }).readText()).jsonObject
    private fun JsonObject.available() = getValue("available").jsonArray.map { it.jsonPrimitive.content }
    private fun groups(name: String) = cases.getValue(name).jsonArray.map { it.jsonObject }
    private val source = File(requireNotNull(System.getProperty("larmu.uiContractSource")) { "larmu.uiContractSource not set" })

    @Test fun resolvesEveryCase() {
        var n = 0
        for (group in groups("resolve")) for (case in group.getValue("cases").jsonArray) {
            val (tag, expected) = case.jsonArray.let { it[0].jsonPrimitive.content to it[1].takeUnless { e -> e is JsonNull }?.jsonPrimitive?.content }
            assertEquals(expected, LanguageTags.resolve(tag, group.available()), "resolve $tag among ${group.available()}"); n++
        }
        for (group in groups("pick")) for (case in group.getValue("cases").jsonArray) {
            val preferred = (case.jsonArray[0] as JsonArray).map { it.jsonPrimitive.content }
            assertEquals(case.jsonArray[1].jsonPrimitive.content, LanguageTags.pick(preferred, group.available()), "pick $preferred"); n++
        }
        for (case in cases.getValue("platform").jsonArray) {
            val (id, region, tag) = case.jsonArray.map { it.jsonPrimitive.content }
            assertEquals(tag, LanguageTags.platformTag(id, region), "platformTag $id $region"); n++
        }
        for (group in groups("qualifiers")) for (case in group.getValue("cases").jsonArray) {
            val (tag, language, region) = case.jsonArray.map { it.jsonPrimitive.content }
            assertEquals(language to region, LanguageTags.resourceQualifiers(tag, group.available()), "qualifiers $tag"); n++
        }
        for (group in groups("followSystem")) for (case in group.getValue("cases").jsonArray) {
            val tag = case.jsonArray[0].jsonPrimitive.content
            val expected = case.jsonArray[1].takeUnless { it is JsonNull }?.jsonPrimitive?.content
            assertEquals(expected, LanguageTags.followSystem(tag, group.available()), "followSystem $tag"); n++
        }
        assertTrue(n > 90, "only $n cases ran")
    }

    @Test fun generatedListFollowsLanguagesJson() {
        val list = Json.parseToJsonElement(source.resolve("languages.json").readText()).jsonArray.map { it.jsonObject }
        assertEquals(list.map { it.getValue("id").jsonPrimitive.content }, LarmuLanguages.all.map { it.id })
        assertEquals(list.map { it.getValue("native").jsonPrimitive.content }, LarmuLanguages.all.map { it.native })
        assertEquals(list.map { it.getValue("font").jsonPrimitive.content == "system" }, LarmuLanguages.all.map { it.systemFont })
        val shipped = list.filter { it.getValue("status").jsonPrimitive.content == "shipped" }.map { it.getValue("id").jsonPrimitive.content }
        // A drafts build also offers every draft and en-XA, the pseudo-locale.
        assertEquals(if (LarmuLanguages.DRAFTS) LarmuLanguages.all.map { it.id } + LarmuLanguages.PSEUDO.id else shipped, LarmuLanguages.ids)
        // ko and en first, as the language sheet lists them.
        assertEquals(listOf("ko", "en"), LarmuLanguages.ids.take(2))
    }

    @Test fun onlyChineseTakesARegionAndCjkTheSystemFont() {
        assertEquals(false, LanguageTags.systemFont("ko-KR"))
        assertEquals(false, LanguageTags.systemFont("en-US"))
        assertEquals(false, LanguageTags.systemFont("pt-BR"))
        for (l in LarmuLanguages.all) if (!l.id.startsWith("zh-")) assertEquals(l.id, LanguageTags.platformTag(l.id, "US"))
        // The system-font path (ja and zh are drafts here, so the list is given): text in the system font, numerals Pretendard.
        val all = LarmuLanguages.all.map { it.id }
        for (tag in listOf("ja-JP", "zh-TW", "zh-Hans-CN")) assertEquals(true, LanguageTags.systemFont(tag, all), tag)
        assertEquals(false, LanguageTags.systemFont("zh", all)) // cannot be told: en, Pretendard
        val pretendard = FontFamily.SansSerif // stands for the app's Pretendard family
        val ja = typographyFor(pretendard, "ja-JP", all)
        assertEquals(FontFamily.Default, ja.fontFamily)
        assertEquals(FontFamily.Default, ja.body.fontFamily)
        assertEquals(pretendard, ja.numeralFamily)
        val ko = typographyFor(pretendard, "ko-KR", all)
        assertEquals(pretendard, ko.fontFamily)
        assertEquals(pretendard, ko.numeralFamily)
        // With the build's own list: ja (shipped) sets text in the system font; a draft (zh) is not offered, so en and Pretendard.
        assertEquals(if ("ja" in LarmuLanguages.ids) FontFamily.Default else pretendard, typographyFor(pretendard, "ja-JP").fontFamily)
        if (!LarmuLanguages.DRAFTS) assertEquals(pretendard, typographyFor(pretendard, "zh-TW").fontFamily, "zh not offered in this build: en, Pretendard")
    }
}
