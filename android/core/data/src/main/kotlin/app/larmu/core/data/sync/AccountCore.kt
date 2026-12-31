package app.larmu.core.data.sync

/**
 * The alarm core as account sync sees it (R3-2b, ADR 0045; the alarm core implements it in core:alarm): after the account
 * ledger took a snapshot or a page, it takes the deliveries waiting ([AccountHandoff.drain]), runs a pass with the account's
 * alarms as the ledger has them now, and lets the held ACKs go ([AccountHandoff.release]).
 */
fun interface AccountCore {
    /** False when it could not (it failed, or the device is locked): what waits stays for the next call, and the ACKs held. */
    suspend fun take(cause: String): Boolean
}
