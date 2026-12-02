package app.larmu.ui

import android.app.Activity
import android.content.Context
import app.larmu.engine.EngineCore
import app.larmu.engine.TestRings
import app.larmu.net.ActivityHost
import app.larmu.net.AndroidNetwork
import app.larmu.ui.nav.InviteTokens
import app.larmu.ui.nav.PairingTokens
import app.larmu.ui.platform.AppPrefs
import app.larmu.ui.platform.FileSavePort
import app.larmu.ui.platform.HistoryEntry
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

// M10 L9: 내 데이터 and the pending revocations are :shared:appcore's (the desktop runs the same); Android keeps its names.
typealias AndroidRightsPort = AccountRightsPort
typealias AndroidPendingPort = AccountPendingPort

/** 내 데이터 on Android: this install's tests, history and preferences; the Google re-auth on [activity]. */
fun AndroidRightsPort(activity: Activity, files: FileSavePort, history: AndroidHistoryPort, network: AndroidNetwork.Graph,
                      pollEvery: Duration = 1.seconds): AccountRightsPort {
    val context = activity.applicationContext
    val device = object : ThisDeviceData {
        override fun testIds(): Set<String> = TestRings.ids(context)
        override fun history(core: EngineCore): List<HistoryEntry>? = history.read(core)
        override fun prefs(): AppPrefs = AndroidPrefs.read(context)
        override fun localDeleted(core: EngineCore) { TestRings.clear(context); AndroidAlarmsPort.get(context).publish(core) }
        override fun accountDeleted() { android.os.Handler(android.os.Looper.getMainLooper()).post { InviteTokens.clear(); PairingTokens.clear() } }
    }
    return AccountRightsPort(network, engineRunner(context), files, device, { ActivityHost(activity) }, pollEvery)
}

/** The outbox's failed revocations and what a logout would leave (A8). */
@Suppress("UNUSED_PARAMETER")
fun AndroidPendingPort(context: Context, network: AndroidNetwork.Graph): AccountPendingPort = AccountPendingPort(network)
