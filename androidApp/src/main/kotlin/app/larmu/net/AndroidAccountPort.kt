package app.larmu.net

import android.app.Activity
import app.larmu.ui.nav.InviteTokens
import app.larmu.ui.platform.AccountEnd
import app.larmu.ui.platform.AccountPort
import app.larmu.ui.platform.AccountSummary
import app.larmu.ui.platform.SignInResult
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers

/**
 * The account on Android (I1): who is signed in comes from the stored session; signing in runs [AccountService] with this
 * activity for the Google picker. Moving the alarms made before sign-in to the account is I3's (an import acknowledged before
 * ownership moves, FR-003): until then sign-in offers none to move and they stay on this device as they are.
 */
class AndroidAccountPort(private val activity: Activity, private val network: AndroidNetwork.Graph) : AccountPort {
    override val account: StateFlow<AccountSummary?> = network.store.session
        .map { s -> s?.let { AccountSummary(it.userId, it.displayName) } }
        .stateIn(network.scope, SharingStarted.Eagerly, network.store.session.value?.let { AccountSummary(it.userId, it.displayName) })

    /** S1-d5: why the account ended here without this device asking (the push or a 401 SESSION_REVOKED), until told. */
    override val ended: StateFlow<AccountEnd?> = network.ended

    override fun acknowledgeEnd() { network.ended.value = null }

    override suspend fun signIn(): SignInResult = when (val r = network.account.signIn(activity)) {
        // What this account left queued at its last logout goes first (design/final 재로그인: offs before anything else), then its
        // snapshot (I3-4: its alarms ring here from then on).
        is SignIn.Done -> SignInResult.Done(emptyList()).also { network.sync(); network.push.start() } // I2: FCM from now on
        SignIn.Cancelled -> SignInResult.Cancelled
        SignIn.NoConnection -> SignInResult.NeedsConnection
        SignIn.DeletionPending, is SignIn.Failed -> SignInResult.Failed
    }

    override suspend fun moveToAccount(alarmIds: Set<String>): Int = 0

    override suspend fun signOut(): Boolean {
        network.account.signOut()
        withContext(Dispatchers.Main) { InviteTokens.clear() } // a link held for the account that left
        return true
    }
}
