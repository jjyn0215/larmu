package app.larmu.ui

import android.content.Context
import app.larmu.engine.EngineCore
import app.larmu.engine.EngineHost
import app.larmu.R
import app.larmu.engine.TestRings
import app.larmu.ui.history.deviceHistory
import app.larmu.ui.history.testHistory
import app.larmu.ui.platform.HistoryEntry
import app.larmu.ui.platform.HistoryPort
import app.larmu.ui.platform.mergeHistory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlin.time.Duration.Companion.days

/**
 * 기록 on Android (A7): this device's ledger (member state of the last [HistoryPort.DAYS] days, read on the engine thread)
 * and the 1-minute tests' answers ([TestRings], credential-encrypted: the app's screens run after unlock). A test alarm's
 * own presses are not listed — only its answer, as 시험 울림. The account's history (`GET /history`) joins at I1–I3
 * through [mergeHistory]; until then everything here is this device's.
 */
class AndroidHistoryPort(context: Context, private val clock: Clock = Clock.System) : HistoryPort {
    private val context = context.applicationContext
    private val state = MutableStateFlow<List<HistoryEntry>?>(null)
    override val entries: StateFlow<List<HistoryEntry>?> = state.asStateFlow()

    override fun refresh() = EngineHost.get(context).submit { core -> state.value = read(core) }

    /** On the engine thread. */
    internal fun read(core: EngineCore): List<HistoryEntry>? {
        val since = clock.now() - HistoryPort.DAYS.days
        val records = core.history(since) ?: return null
        val testIds = TestRings.ids(context)
        val answers = TestRings.answers(context)
        val titles = records.associate { it.alarmId to it.title }
        val lines = records.filter { it.alarmId !in testIds }
            .flatMap { deviceHistory(it.alarmId, it.title, it.member) }
            .filter { it.at >= since }
        val tests = answers.mapNotNull { (id, a) -> testLine(id, titles[id] ?: context.getString(R.string.test_alarm_title), a, since) }
        return mergeHistory(lines + tests, emptyList())
    }

    private fun testLine(id: String, title: String, a: TestRings.Answer, since: Instant): HistoryEntry? {
        val at = a.at?.takeIf { it >= since } ?: return null
        return when (a.result) {
            TestRings.Result.HEARD -> testHistory(id, title, heard = true, at)
            TestRings.Result.NOT_HEARD -> testHistory(id, title, heard = false, at)
            else -> null // no answer, never rang, superseded: not an answer to show
        }
    }
}
