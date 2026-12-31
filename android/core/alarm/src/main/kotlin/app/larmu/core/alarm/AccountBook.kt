package app.larmu.core.alarm

import app.larmu.core.data.LedgerEntry
import app.larmu.core.data.sync.AccountAlarms
import app.larmu.core.data.sync.AccountHandoff
import app.larmu.core.data.sync.AccountRing
import java.time.Instant
import javax.inject.Inject

/**
 * The account's part of the alarm core (R3-2b, ADR 0045): the account alarms it rings on this device beside the local ones
 * ([rings]), and the deliveries the account ledger took for it ([drain], then [release] once a pass ran with them; [dismisses]
 * when a drain failed).
 */
interface AccountBook {
    suspend fun rings(): List<AccountRing>

    suspend fun ring(alarmId: String): AccountRing?

    suspend fun drain(now: Instant): Int

    suspend fun release(): Int

    /** Whether the deliveries waiting for [entry]'s occurrence dismiss it, read without writing ([AccountHandoff.dismisses]). */
    suspend fun dismisses(entry: LedgerEntry, now: Instant): Boolean

    /** No account (tests of the local alarm core). */
    object None : AccountBook {
        override suspend fun rings(): List<AccountRing> = emptyList()
        override suspend fun ring(alarmId: String): AccountRing? = null
        override suspend fun drain(now: Instant): Int = 0
        override suspend fun release(): Int = 0
        override suspend fun dismisses(entry: LedgerEntry, now: Instant): Boolean = false
    }
}

/** The app's: the account ledger's alarms ([AccountAlarms]) and inbox ([AccountHandoff]). */
class LedgerAccountBook @Inject constructor(private val alarms: AccountAlarms, private val handoff: AccountHandoff) : AccountBook {
    override suspend fun rings(): List<AccountRing> = alarms.rings()
    override suspend fun ring(alarmId: String): AccountRing? = alarms.ring(alarmId)
    override suspend fun drain(now: Instant): Int = handoff.drain(now)
    override suspend fun release(): Int = handoff.release()
    override suspend fun dismisses(entry: LedgerEntry, now: Instant): Boolean = handoff.dismisses(entry, now)
}
