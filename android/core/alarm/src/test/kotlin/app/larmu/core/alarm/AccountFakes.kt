package app.larmu.core.alarm

import app.larmu.core.data.AlarmSettings
import app.larmu.core.data.LedgerEntry
import app.larmu.core.data.Owner
import app.larmu.core.data.sync.AccountRing
import app.larmu.core.logic.plan.AlarmPlan
import app.larmu.core.logic.plan.ScheduleVersion
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList

/** The account's part of the alarm core for its tests (R3-2b): the account alarms it holds, and what each call did. */
class FakeAccountBook(vararg rings: AccountRing) : AccountBook {
    val list: MutableList<AccountRing> = CopyOnWriteArrayList(rings.toList())
    val calls: MutableList<String> = CopyOnWriteArrayList()

    /** What a drain does (the handoff writing into the occurrence ledger); how many it took. */
    var onDrain: suspend (Instant) -> Int = { 0 }

    /** Whether what waits dismisses the entry's occurrence (read without writing, after a drain failed). */
    var onDismisses: suspend (LedgerEntry, Instant) -> Boolean = { _, _ -> false }

    override suspend fun rings(): List<AccountRing> = list.toList().also { calls += "rings" }

    override suspend fun ring(alarmId: String): AccountRing? = list.firstOrNull { it.id == alarmId }.also { calls += "ring" }

    override suspend fun drain(now: Instant): Int {
        calls += "drain"
        return onDrain(now)
    }

    override suspend fun release(): Int {
        calls += "release"
        return 1
    }

    override suspend fun dismisses(entry: LedgerEntry, now: Instant): Boolean {
        calls += "dismisses"
        return onDismisses(entry, now)
    }
}

const val ACCOUNT_ALARM = "acc00000-0000-4000-8000-000000000001"
const val PERSON = "11111111-1111-4111-8111-111111111111"

/** A group alarm of [PERSON]'s at membership epoch 3: [time] (07:00) in Seoul every day from 21 December 2026 (version 1 from [from]). */
fun accountRing(
    id: String = ACCOUNT_ALARM,
    settings: AlarmSettings = AlarmSettings(snoozeMinutes = 10),
    ringableFrom: Instant? = null,
    from: Instant = Instant.parse("2026-12-20T00:00:00Z"),
    title: String? = "Family",
    time: LocalTime = LocalTime.of(7, 0),
) = AccountRing(
    id,
    AlarmPlan(id, listOf(ScheduleVersion(1, from, time, DayOfWeek.entries.toSet(), ZoneId.of("Asia/Seoul"), LocalDate.of(2026, 12, 21)))),
    title,
    settings,
    Owner(PERSON, 3),
    ringableFrom,
)
