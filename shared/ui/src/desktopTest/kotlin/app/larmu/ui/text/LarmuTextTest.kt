package app.larmu.ui.text

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.common_ok
import app.larmu.ui.withLocale
import kotlin.test.Test
import kotlin.test.assertEquals

/** L4: named-argument builders put each value where its {name} is, whatever the %N$s order; plurals pick en `one`. */
@OptIn(ExperimentalTestApi::class)
class LarmuTextTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    private fun resolve(lang: String, vararg texts: UiText): List<String> = withLocale(lang) {
        val out = mutableListOf<String>()
        runComposeUiTest {
            setContent { out.clear(); texts.forEach { out += it.resolve() } }
            waitForIdle()
        }
        out.toList()
    }

    @Test fun namedArgumentsLandInTheirPlaceholders() {
        // en "{zone} time · {time} in {here}", ko "{zone} 기준 · {here} {time}": different orders, same call.
        val text = LarmuText.badge_otherTz(zone = "Asia/Seoul", here = "London", time = "07:30")
        assertEquals(listOf("Asia/Seoul time · 07:30 in London"), resolve("en", text))
        assertEquals(listOf("Asia/Seoul 기준 · London 07:30"), resolve("ko", text))
    }

    @Test fun pluralsUseTheEnglishSingularForOne() {
        val texts = arrayOf(LarmuText.tg_kicker(n = 1), LarmuText.tg_kicker(n = 3), LarmuText.tg_membersRole(n = 1, role = "owner"), LarmuText.toast_snoozed(min = 5, n = 1))
        assertEquals(listOf("1 group", "3 groups", "1 member · I’m owner", "Rings again in 5 min · 1 snooze left"), resolve("en", *texts))
        assertEquals(listOf("그룹 1개", "그룹 3개", "멤버 1명 · 나는 owner", "5분 뒤에 다시 울려요 · 남은 스누즈 1회"), resolve("ko", *texts))
    }

    @Test fun argumentsCanBeContractStringsAndUserTextStaysRaw() {
        val text = LarmuText.badge_groupOf(name = UiText.Raw("%1\$s {x}"))
        assertEquals(listOf("Group · %1\$s {x}", "OK"), resolve("en", text, UiText.of(Res.string.common_ok)))
        assertEquals(listOf("그룹 · 확인"), resolve("ko", LarmuText.badge_groupOf(name = UiText.of(Res.string.common_ok))))
    }
}
