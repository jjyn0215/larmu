package app.larmu.desktop.net

import app.larmu.desktop.engine.DesktopTestRings
import app.larmu.net.SignIn
import app.larmu.ui.platform.AccountEnd
import app.larmu.ui.platform.AccountPort
import app.larmu.ui.platform.AccountSummary
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.SignInResult
import app.larmu.ui.toItem
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * The account on the desktop, as Android's AndroidAccountPort: who is signed in comes from the stored session; signing in opens the
 * sign-in window (the QR a signed-in phone approves, or Google in the browser, both through the shared [app.larmu.net.AccountCore]); afterwards [onSignedIn] starts the sync (L9). Alarms made before sign-in
 * may move to the account (FR-003).
 */
class DesktopAccountPort(
    private val network: DesktopNetwork,
    private val tests: DesktopTestRings,
    /** The sign-in window (QR first, Google below); null signs in with the browser directly. */
    private val window: app.larmu.desktop.auth.DesktopSignIn? = null,
    private val onSignedIn: () -> Unit = {},
    private val onSent: () -> Unit = {},
) : AccountPort {
    override val account: StateFlow<AccountSummary?> = network.store.session
        .map { s -> s?.let { AccountSummary(it.userId, it.displayName, it.maskedEmail) } }
        .stateIn(network.scope, SharingStarted.Eagerly, network.store.session.value?.let { AccountSummary(it.userId, it.displayName, it.maskedEmail) })

    override val ended: StateFlow<AccountEnd?> = network.ended

    override fun acknowledgeEnd() { network.ended.value = null }

    override suspend fun signIn(): SignInResult = when (val r = window?.signIn() ?: network.account.signIn(null)) {
        is SignIn.Done -> SignInResult.Done(localAlarms(), receiving = r.receiving).also { onSignedIn() }
        SignIn.Cancelled -> SignInResult.Cancelled
        SignIn.NoConnection -> SignInResult.NeedsConnection
        SignIn.DeletionPending, is SignIn.Failed -> SignInResult.Failed
    }

    private fun localAlarms(): List<AlarmItem> = network.host.call { core -> core.localAlarmSummaries(tests.ids())?.map { it.toItem() } }.orEmpty()

    override suspend fun moveToAccount(alarmIds: Set<String>): Int {
        val queued = network.host.call { it.moveToAccount(alarmIds) }
        if (queued > 0) onSent()
        return queued
    }

    override suspend fun signOut(): Boolean {
        network.account.signOut()
        return true
    }
}
