package app.larmu.net

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * What an FCM callback could not finish within its time (I2 review M1): the FID upload, the account's queued rows (ACKs, offs
 * first) and, when asked, the REST fetch — run by WorkManager once there is a network, retried with backoff, whether or not
 * the app is open. One work, replaced by each new request (I2 review Low c: no chain growing offline); a fetch asked for is a
 * counter in the app's preferences, so a replacing request never loses it — it is done only once a fetch did not fail.
 */
class AccountSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val net = AndroidNetwork.get(applicationContext)
        if (net.store.session.value == null) return Result.success()
        val prefs = prefs(applicationContext)
        val asked = prefs.getLong(FETCH_ASKED, 0)
        val uploaded = net.push.address == null || net.push.upload()
        val sent = net.flush(resume = true)
        val fetched = if (asked > prefs.getLong(FETCH_DONE, 0)) net.fetcher.fetch() else null
        if (fetched != null && fetched !is SyncFetcher.Result.Failed) prefs.edit().putLong(FETCH_DONE, asked).commit()
        val done = uploaded && sent != null && sent.stopped == null && fetched !is SyncFetcher.Result.Failed
        return if (done) Result.success() else Result.retry()
    }

    companion object {
        const val UNIQUE = "larmu.account-sync"
        private const val FILE = "larmu.account-sync"
        private const val FETCH_ASKED = "fetchAsked"
        private const val FETCH_DONE = "fetchDone"

        private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

        /** WorkManager keeps its database in CE storage: FCM delivers only after the first unlock, and so is this called. */
        @Synchronized fun enqueue(context: Context, fetch: Boolean) {
            if (fetch) prefs(context).let { it.edit().putLong(FETCH_ASKED, it.getLong(FETCH_ASKED, 0) + 1).commit() }
            val request = OneTimeWorkRequestBuilder<AccountSyncWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            runCatching { WorkManager.getInstance(context).enqueueUniqueWork(UNIQUE, ExistingWorkPolicy.REPLACE, request) }
        }

        /** Whether a fetch was asked for and not done yet (tests, diagnostics). */
        fun fetchPending(context: Context): Boolean = prefs(context).let { it.getLong(FETCH_ASKED, 0) > it.getLong(FETCH_DONE, 0) }
    }
}
