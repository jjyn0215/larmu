package app.larmu.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.DraftContent
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.WeekdaySet
import app.larmu.shared.protocol.GroupRole
import app.larmu.ui.app.LarmuApp
import app.larmu.ui.conflict.ConflictCase
import app.larmu.ui.conflict.ConflictScreen
import app.larmu.ui.contract.LarmuLanguages
import app.larmu.ui.contract.LarmuStringArgs
import app.larmu.ui.nav.Navigator
import app.larmu.ui.nav.Route
import app.larmu.ui.platform.AccountPort
import app.larmu.ui.platform.AccountSummary
import app.larmu.ui.platform.AlarmGroupRef
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.AlarmSync
import app.larmu.ui.platform.GroupMember
import app.larmu.ui.platform.GroupSummary
import app.larmu.ui.platform.GroupView
import app.larmu.ui.platform.HistoryDelivery
import app.larmu.ui.platform.HistoryEntry
import app.larmu.ui.platform.HistoryKind
import app.larmu.ui.platform.HistorySource
import app.larmu.ui.platform.MySettings
import app.larmu.ui.platform.NextRing
import app.larmu.ui.platform.PreviewAlarms
import app.larmu.ui.platform.PreviewEngine
import app.larmu.ui.platform.PreviewGroups
import app.larmu.ui.platform.PreviewHistory
import app.larmu.ui.platform.PreviewLocaleFormat
import app.larmu.ui.platform.PreviewParticipation
import app.larmu.ui.platform.PreviewPorts
import app.larmu.ui.platform.ReadinessIssue
import app.larmu.ui.platform.previewGroupAlarm
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.allPluralStringResources
import app.larmu.ui.resources.allStringResources
import app.larmu.ui.result.DraftResultScreen
import app.larmu.ui.ring.RingItem
import app.larmu.ui.ring.RingScreen
import app.larmu.ui.text.LanguageTags
import app.larmu.ui.theme.SkyStage
import app.larmu.ui.theme.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.Clock
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import org.jetbrains.compose.resources.ResourceEnvironment
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.rememberResourceEnvironment
import java.io.File
import java.text.DateFormatSymbols
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Language sheets and cut checks (docs/i18n-plan.md 2.7, S2): the main screens in each language at 100 % and 200 % text, each
 * rendered twice — on a fixed phone screen (360 × 800 dp, the same at 200 %: what a phone shows) and at the screen's whole length
 * (every text laid out).
 *
 * - Always: every shipped language. No contract text is cut — no ellipsis, no height overflow, no line wider than its node;
 *   on the phone screen also none clipped by a box that does not scroll (a fixed screen, a button, a sheet).
 *   Only texts the contract makes are judged (data such as alarm names may be cut by design).
 * - `LARMU_SHEETS=<dir>`: also writes `<dir>/<lang>/<screen>-<100|200>.png` (the phone screen) and `…-<100|200>-full.png` (the
 *   whole length) for review, for the languages in
 *   `LARMU_SHEET_LANGS` (comma separated, default: every offered one — in a `-Plarmu.i18n.drafts=true` build the drafts and
 *   en-XA too).
 * - en-XA (the pseudo-locale, 40 % longer): besides the cut checks, no text outside the contract — a word that is not
 *   bracketed, data, a date name or a number is hard-coded, and so is punctuation that joins two contract texts outside them.
 */
@OptIn(ExperimentalTestApi::class)
class LanguageSheets {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = org.junit.rules.Timeout.builder()
        .withTimeout(15, java.util.concurrent.TimeUnit.MINUTES).withLookingForStuckThread(true).build()

    private val dir = System.getenv("LARMU_SHEETS")?.takeIf { it.isNotBlank() }?.let(::File)
    private val languages: List<String> = System.getenv("LARMU_SHEET_LANGS")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
        ?: if (dir != null) LarmuLanguages.ids else LarmuLanguages.all.filter { it.shipped }.map { it.id }
    private val scales = listOf(1f, 2f)

    // ------------------------------------------------------------------ data (neutral names, the same in every language)

    private val weekdays = WeekdaySet.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
    private val work = AlarmItem("a-work", "Work", LocalTime(7, 30), weekdays, "UTC", enabled = true, next = NextRing(Instant.parse("2026-10-26T07:30:00Z")))
    private val gym = AlarmItem("a-gym", "Gym", LocalTime(6, 0), WeekdaySet.NONE, "UTC", enabled = true,
        next = NextRing(Instant.parse("2026-10-23T22:09:00Z"), snoozed = true, snoozeCount = 1))
    private val nap = AlarmItem("a-nap", "Nap", LocalTime(14, 0), WeekdaySet.EVERY_DAY, "UTC", enabled = false)
    private val la = AlarmItem("a-la", "LA call", LocalTime(9, 0), WeekdaySet.EVERY_DAY, "America/Los_Angeles", enabled = true,
        next = NextRing(Instant.parse("2026-10-24T16:00:00Z")), sync = AlarmSync.FAILED)
    private val me = "00000000-0000-4000-8000-0000000000aa"
    private val familyId = "00000000-0000-4000-8000-00000000f00d"
    private val joined = Instant.parse("2026-09-01T00:00:00Z")
    private val family = GroupView(GroupSummary(familyId, "Family", 2, GroupRole.OWNER, 3), listOf(
        GroupMember(me, "Mina", GroupRole.OWNER, joined, me = true), GroupMember("00000000-0000-4000-8000-0000000000b1", "Jun", GroupRole.ADMIN, joined),
        GroupMember("00000000-0000-4000-8000-0000000000b2", "Seo", GroupRole.MEMBER, joined)))
    private val wake = AlarmItem("g-1", "Wake", LocalTime(7, 0), weekdays, "UTC", true, group = AlarmGroupRef(familyId, "Family"), participating = true,
        next = NextRing(Instant.parse("2026-10-26T07:00:00Z")))
    /** Data and names the screens show as they are (not contract text). */
    private val data = setOf("Work", "Gym", "Nap", "LA", "call", "Family", "Mina", "Jun", "Seo", "Wake", "Breakfast", "Weekend", "Mom", "Tablet", "Larmu",
        "Los", "Angeles", "America", "UTC", "GMT", "Google", "Android", "Pixel", "Galaxy", "Chrome", "Windows", "Linux")

    private val started = Instant.parse("2026-10-24T07:00:00Z")
    private val clock = object : Clock { override fun now() = started + kotlin.time.Duration.parse("60s") }
    private val ring = RingItem("o1", LocalTime(7, 0), "Work", RingItem.Kind.PERSONAL, snoozeMinutes = 5, snoozesUsed = 1,
        snoozeAllowed = true, dismissScope = ActionScope.SELF_DEVICES, snoozeScope = ActionScope.SELF_DEVICES, startedAt = started,
        ringUntil = started + kotlin.time.Duration.parse("10m"))

    // ------------------------------------------------------------------ screens

    /** A new navigator per render (one keeps its back stack). */
    private fun pushed(route: Route): () -> Navigator = { Navigator.start().apply { push(route) } }

    @Test fun today() = app("today", listOf(gym, work, nap, la), issues = setOf(ReadinessIssue.NOTIFICATIONS, ReadinessIssue.EXACT_ALARM), height = 3400f)
    @Test fun todayEmpty() = app("today-empty", emptyList())
    @Test fun editNew() = app("edit-new", emptyList(), nav = pushed(Route.Edit()), height = 4200f)
    @Test fun editOtherZone() = app("edit-other-zone", listOf(la.copy(sync = AlarmSync.NONE)), nav = pushed(Route.Edit("a-la")), height = 4600f)
    @Test fun editGroupMember() = app("edit-group-member", listOf(wake), nav = pushed(Route.Edit("g-1")), height = 5600f,
        groupAlarms = listOf(previewGroupAlarm(wake, mine = MySettings(optedIn = true, allowDismiss = true))))
    @Test fun result() = app("result-first", listOf(work), nav = pushed(Route.Result("a-work", first = true)))
    @Test fun together() = app("together", listOf(wake), nav = { Navigator.start(Route.Together) }, groups = listOf(family))
    @Test fun group() = app("group", listOf(wake), nav = { Navigator.start(Route.Together).apply { push(Route.Group(familyId)) } }, groups = listOf(family), height = 3600f)
    @Test fun members() = app("members", listOf(wake), nav = { Navigator.start(Route.Together).apply { push(Route.Members(familyId)) } }, groups = listOf(family))
    @Test fun history() = app("history", emptyList(), nav = { Navigator.start(Route.History) }, height = 3000f, history = PreviewHistory(device = listOf(
        HistoryEntry("a1", Instant.parse("2026-10-23T21:00:00Z"), "al-1", "Work", HistoryKind.SNOOZE, HistorySource.DEVICE, scope = ActionScope.CONSENTED_GROUP,
            snoozeCount = 2, snoozeMinutes = 10, delivery = HistoryDelivery.PENDING),
        HistoryEntry("here", Instant.parse("2026-10-23T20:00:00Z"), "al-1", "Work", HistoryKind.DISMISS, HistorySource.DEVICE, here = true),
        HistoryEntry("x9", Instant.parse("2026-10-23T18:00:00Z"), "al-2", "Wake", HistoryKind.UNKNOWN, HistorySource.ACCOUNT, device = "Tablet"),
    )))
    @Test fun settings() = app("settings", listOf(wake), nav = pushed(Route.Settings), groups = listOf(family), height = 4800f)
    @Test fun devices() = app("devices", emptyList(), nav = pushed(Route.Devices))
    @Test fun data() = app("data", emptyList(), nav = pushed(Route.Data), height = 3000f)
    @Test fun welcome() = shot("welcome") { app.larmu.ui.start.WelcomeScreen({}, {}, {}) }
    /** Legal review L3: the terms and policy buttons wrap at 360 dp and 200 % rather than being cut. */
    @Test fun policyLinks() = shot("policy-links", height = 400f) { app.larmu.ui.together.SignInPolicyLinks() }
    @Test fun readiness() = shot("readiness-sheet", height = 2400f) {
        app.larmu.ui.readiness.ReadinessSheet(true, false, mapOf(ReadinessIssue.EXACT_ALARM to app.larmu.ui.platform.ReadinessState.OFF,
            ReadinessIssue.NOTIFICATIONS to app.larmu.ui.platform.ReadinessState.ASK, ReadinessIssue.BATTERY_OPTIMIZATION to app.larmu.ui.platform.ReadinessState.CHECK), {}, {}, {})
    }
    @Test fun ringOne() = shot("ring-one") { RingScreen(listOf(ring), false, onDismiss = {}, onSnooze = { _, _ -> }, clock = clock) }
    @Test fun ringGroup() = shot("ring-group") {
        RingScreen(listOf(ring.copy(kind = RingItem.Kind.GROUP, groupName = "Family", dismissScope = ActionScope.CONSENTED_GROUP, snoozeScope = ActionScope.CONSENTED_GROUP)),
            false, onDismiss = {}, onSnooze = { _, _ -> }, clock = clock)
    }
    @Test fun ringMulti12h() = shot("ring-multi-12h", h24 = false) {
        RingScreen(listOf(ring.copy(time = LocalTime(19, 30)), ring.copy(occurrenceId = "o2", time = LocalTime(19, 35), title = "Gym")), false,
            onDismiss = {}, onSnooze = { _, _ -> }, clock = clock)
    }
    @Test fun conflict() = shot("conflict", height = 2600f) {
        val rule = { h: Int, m: Int -> ScheduleRule(LocalTime(h, m), weekdays, "UTC", kotlinx.datetime.LocalDate(2026, 10, 1)) }
        ConflictScreen(ConflictCase("a-1", DraftContent("Breakfast", rule(7, 30)), 42, DraftContent("Weekend", rule(7, 15)),
            DraftContent("Breakfast", rule(7, 40)), 43, "Mom", Instant.parse("2026-10-23T21:58:00Z"), fromDraft = false), {}, {}, {})
    }
    @Test fun draftResult() = shot("draft-result") { DraftResultScreen(false, false, LocalTime(7, 15), LocalTime(7, 30), 42, {}) }

    // ------------------------------------------------------------------ rendering and checks

    private fun shot(name: String, height: Float = 1600f, h24: Boolean = true, content: @Composable () -> Unit) = each(name, height) { lang, scale, h, full ->
        var found = emptyList<String>()
        runSkikoComposeUiTest(size = Size(720f, h), density = Density(2f, scale)) {
            var env: ResourceEnvironment? = null
            setContent {
                env = rememberResourceEnvironment()
                TestScreen(stage = SkyStage.DAWN, reduceMotion = true, ports = remember { PreviewPorts(localeFormat = PreviewLocaleFormat(h24 = h24)) }, content = content)
            }
            waitForIdle()
            found = finish(name, lang, scale, requireNotNull(env), full)
        }
        found
    }

    private fun app(name: String, alarms: List<AlarmItem>, issues: Set<ReadinessIssue> = emptySet(), nav: () -> Navigator = { Navigator.start() }, height: Float = 2400f,
                    groupAlarms: List<app.larmu.ui.platform.GroupAlarmEdit> = emptyList(), groups: List<GroupView>? = null, history: PreviewHistory? = null) =
        each(name, height) { lang, scale, h, full ->
            var found = emptyList<String>()
            Dispatchers.setMain(Dispatchers.Unconfined)
            try {
                runSkikoComposeUiTest(size = Size(720f, h), density = Density(2f, scale)) {
                    var env: ResourceEnvironment? = null
                    setContent {
                        env = rememberResourceEnvironment()
                        val p = remember {
                            val list = PreviewAlarms(alarms)
                            val signedIn = groups != null
                            PreviewPorts(alarms = list, participation = PreviewParticipation(list, groupAlarms), engine = PreviewEngine.withIssues(issues),
                                groups = PreviewGroups(groups.orEmpty(), signedIn = signedIn, me = me), history = history ?: PreviewHistory(),
                                account = object : AccountPort { override val account = MutableStateFlow(if (signedIn) AccountSummary("acct-1", "Mina") else null) })
                        }
                        ProvideResumedLifecycle {
                            LarmuApp(p, ThemeMode.FOLLOW_SKY, reduceMotion = true, navigator = remember { nav() }, clock = object : Clock { override fun now() = Instant.parse("2026-10-23T22:00:00Z") },
                                zone = { TimeZone.of("UTC") }, fontFamily = TestPretendard)
                        }
                    }
                    waitForIdle()
                    found = finish(name, lang, scale, requireNotNull(env), full)
                }
            } finally {
                Dispatchers.resetMain()
            }
            found
        }

    /** The phone screen every language is checked on: 360 × 800 dp at 2×, the same height at 200 % text. */
    private val phone = 1600f

    private fun each(name: String, height: Float, render: (lang: String, scale: Float, height: Float, full: Boolean) -> List<String>) {
        val problems = mutableListOf<String>()
        for (lang in languages) for (scale in scales) {
            withLocale(LanguageTags.platformTag(lang, "")) {
                problems += render(lang, scale, phone, false).map { "$lang ${(scale * 100).toInt()}% $name (phone screen): $it" }
                problems += render(lang, scale, maxOf(height * scale, phone), true).map { "$lang ${(scale * 100).toInt()}% $name (whole length): $it" }
            }
        }
        assertTrue(problems.isEmpty(), problems.distinct().joinToString("\n"))
    }

    private fun SkikoComposeUiTest.finish(name: String, lang: String, scale: Float, env: ResourceEnvironment, full: Boolean): List<String> {
        val file = "$lang/$name-${(scale * 100).toInt()}${if (full) "-full" else ""}.png"
        dir?.let { ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(it, file).also { f -> f.parentFile.mkdirs() }) }
        // One character alone on a line: judged at 100 % text, where a phrase fits a line (at 200 % a column may hold less).
        return problems(lang, env, clipping = !full, orphans = (lang == "ja" || lang.startsWith("zh")) && scale == 1f)
    }

    /**
     * Cut contract texts (and, in en-XA, words from outside the contract) on the screen; with [clipping] also a contract text
     * a box clips that does not scroll (inside a scrolling list it is only further down); with [orphans] (a language without
     * spaces) a contract text whose paragraph ends with one character alone on its line (役割の管/理, i18n S2 review).
     */
    private fun SkikoComposeUiTest.problems(lang: String, env: ResourceEnvironment, clipping: Boolean, orphans: Boolean): List<String> {
        val contract = contract(lang, env)
        val out = mutableListOf<String>()
        val nodes = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes()
            .filter { it.config.contains(SemanticsActions.GetTextLayoutResult) }
        for (n in nodes) {
            val text = n.config[SemanticsProperties.Text].joinToString("") { it.text }
            if (text.isBlank()) continue
            if (lang == LarmuLanguages.PSEUDO.id) hardCoded(text)?.let { out += "not from the contract: “$text” ($it)" }
            if (contract.none { it.matches(text) }) continue
            val layout = n.textLayout() ?: continue
            if (layout.didOverflowHeight) out += "height overflow: “$text”"
            for (i in 0 until layout.lineCount) {
                if (layout.isLineEllipsized(i)) out += "ellipsized: “$text”"
                val width = layout.getLineRight(i) - layout.getLineLeft(i)
                if (width > n.size.width + 1f) out += "line wider than its box (${width.toInt()} > ${n.size.width}): “$text”"
            }
            if (orphans) {
                val laid = layout.layoutInput.text.text
                for (i in 1 until layout.lineCount) {
                    val end = layout.getLineEnd(i)
                    val line = laid.substring(layout.getLineStart(i), end)
                    val wrapped = !laid.substring(layout.getLineStart(i - 1), layout.getLineEnd(i - 1)).endsWith('\n') && !line.startsWith('\n')
                    val endsParagraph = end >= laid.length || line.endsWith('\n') || laid[end] == '\n'
                    if (wrapped && endsParagraph && line.count { it.isLetterOrDigit() } == 1) out += "one character alone on its last line (“${line.trim()}”): “$text”"
                }
            }
            if (clipping && !n.scrolls()) {
                val shown = n.boundsInRoot
                if (shown.height < n.size.height - 1f || shown.width < n.size.width - 1f) {
                    out += "clipped by a box that does not scroll (${shown.width.toInt()}×${shown.height.toInt()} of ${n.size.width}×${n.size.height}): “$text”"
                }
            }
        }
        return out.distinct()
    }

    /** Whether the node sits in something that scrolls (a list, a scrolling column or row): clipping there is only scrolling. */
    private fun androidx.compose.ui.semantics.SemanticsNode.scrolls(): Boolean {
        var p = parent
        while (p != null) {
            val c = p.config
            if (c.contains(SemanticsProperties.VerticalScrollAxisRange) || c.contains(SemanticsProperties.HorizontalScrollAxisRange) || c.contains(SemanticsActions.ScrollBy)) return true
            p = p.parent
        }
        return false
    }

    private val contracts = mutableMapOf<String, List<Regex>>()

    /** Every contract text as the screens show it in [lang] (its resources, en where missing), `{name}` as any text. */
    private fun contract(lang: String, env: ResourceEnvironment): List<Regex> = contracts.getOrPut(lang) {
        runBlocking {
            val texts = Res.allStringResources.map { (name, res) -> getString(env, res, *LarmuStringArgs.order[name].orEmpty().map { "{$it}" }.toTypedArray()) } +
                Res.allPluralStringResources.flatMap { (name, res) ->
                    val args = LarmuStringArgs.order[name].orEmpty().map { "{$it}" }.toTypedArray()
                    listOf(1, 2).map { getPluralString(env, res, it, *args) }
                }
            // A template that is only placeholders and punctuation would match any text (data too): not a contract text to judge.
            texts.filter { t -> Regex("""\p{L}""").containsMatchIn(t.replace(Regex("""\{\w+}"""), "")) }.distinct().map { t ->
                Regex(t.split(Regex("""\{\w+}""")).joinToString(".+?") { Regex.escape(it) }, RegexOption.DOT_MATCHES_ALL)
            }
        }
    }

    private val dateWords: Set<String> = DateFormatSymbols(Locale.ENGLISH).let { s ->
        (s.months + s.shortMonths + s.weekdays + s.shortWeekdays + s.amPmStrings).filter { it.isNotEmpty() }.map { it.lowercase() }.toSet()
    }

    /**
     * In en-XA every contract text is [bracketed] (a contract text made of others brackets them inside its own): a Latin or
     * Hangul word outside brackets that is not data or a date name, or punctuation joining two bracketed texts outside them
     * (a separator written in code, not in the contract), is hard-coded.
     */
    private fun hardCoded(text: String): String? {
        var outside = text
        while (true) {
            val next = outside.replace(Regex("""\[[^\[\]]*]"""), "\u0000")
            if (next == outside) break
            outside = next
        }
        if (Regex("[가-힣]").containsMatchIn(outside)) return "Hangul"
        Regex("""\u0000[^\u0000\p{L}\p{N}]*?[\p{P}\p{S}][^\u0000\p{L}\p{N}]*?\u0000""").find(outside)?.let { return "joined outside the contract: “${it.value.replace("\u0000", "[…]")}”" }
        // The contact address (설정 > 문의) is data, the same in every language.
        val words = outside.replace("\u0000", " ").replace(app.larmu.ui.platform.LarmuLinks.CONTACT_EMAIL, " ")
        return Regex("[A-Za-z]{2,}").findAll(words).map { it.value }.firstOrNull { it !in data && it.lowercase() !in dateWords }
    }
}
