package app.larmu.net

import android.app.Activity
import app.larmu.ui.nav.InviteTokens
import app.larmu.ui.nav.PairingTokens
import app.larmu.ui.toItem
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
 * The account on Android (I1): who is signed in comes from the stored session; signing in runs [AccountCore] with this
 * activity for the Google picker. Moving the alarms made before sign-in to the account is I3's (an import acknowledged before
 * ownership moves, FR-003): until then sign-in offers none to move and they stay on this device as they are.
 */
class AndroidAccountPort(private val activity: Activity, private val network: AndroidNetwork.Graph) : AccountPort {
    override val account: StateFlow<AccountSummary?> = network.store.session
        .map { s -> s?.let { AccountSummary(it.userId, it.displayName, it.maskedEmail) } }
        .stateIn(network.scope, SharingStarted.Eagerly, network.store.session.value?.let { AccountSummary(it.userId, it.displayName, it.maskedEmail) })

    /** S1-d5: why the account ended here without this device asking (the push or a 401 SESSION_REVOKED), until told. */
    override val ended: StateFlow<AccountEnd?> = network.ended

    override fun acknowledgeEnd() { network.ended.value = null }

    override suspend fun signIn(): SignInResult = when (val r = network.account.signIn(ActivityHost(activity))) {
        // What this account left queued at its last logout goes first (design/final 재로그인: offs before anything else), then its
        // snapshot (I3-4: its alarms ring here from then on).
        is SignIn.Done -> SignInResult.Done(localAlarms(), receiving = r.receiving).also { network.sync(); network.push.start() } // I2: FCM from now on
        SignIn.Cancelled -> SignInResult.Cancelled
        SignIn.NoConnection -> SignInResult.NeedsConnection
        SignIn.DeletionPending, is SignIn.Failed -> SignInResult.Failed
    }

    /** This install's alarms, the ones the sign-in asks to move (design `SH.migrate`); test rings are not alarms. */
    private fun localAlarms(): List<app.larmu.ui.platform.AlarmItem> =
        app.larmu.engine.EngineHost.get(activity).call { core -> core.localAlarmSummaries(app.larmu.engine.TestRings.ids(activity))?.map { it.toItem() } }.orEmpty()

    /**
     * I3-5 (FR-003): [alarmIds] go to the account by `POST /imports` — they ring here as before until the server took them, then
     * they are the account's (their IDs, rings and history kept). Sent now when it can be; offline, they wait. Returns how many
     * are on their way.
     */
    override suspend fun moveToAccount(alarmIds: Set<String>): Int {
        val queued = app.larmu.engine.EngineHost.get(activity).call { it.moveToAccount(alarmIds) }
        if (queued > 0) { network.flush(); network.shown() }
        return queued
    }

    override suspend fun signOut(): Boolean {
        network.account.signOut()
        withContext(Dispatchers.Main) { InviteTokens.clear(); PairingTokens.clear() } // links held for the account that left
        return true
    }
}
