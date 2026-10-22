package app.larmu

import android.app.Application
import androidx.work.Configuration
import app.larmu.engine.ForegroundTracker
import app.larmu.engine.RingingNotifications

/**
 * Also created for Direct Boot receivers before first unlock, so nothing here touches CE storage. WorkManager uses
 * on-demand initialization (its startup provider is removed in the manifest) and is only called after unlock.
 */
class LarmuApp : Application(), Configuration.Provider {
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setMinimumLoggingLevel(android.util.Log.INFO).build()

    override fun onCreate() {
        super.onCreate()
        ForegroundTracker.install(this)
        RingingNotifications.ensureChannels(this)
    }
}
