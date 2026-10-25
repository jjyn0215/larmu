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
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

/**
 * What an FCM callback could not finish within its time (I2 review M1): the FID upload, the account's queued rows (ACKs, offs
 * first) and, when asked, the REST fetch — run by WorkManager once there is a network, retried with backoff, whether or not
 * the app is open. One unique chain: a new request runs after the current one.
 */
class AccountSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val net = AndroidNetwork.get(applicationContext)
        if (net.store.session.value == null) return Result.success()
        val uploaded = net.push.address == null || net.push.upload()
        val sent = net.flush(resume = true)
        val fetched = if (inputData.getBoolean(FETCH, false)) net.fetcher.fetch() else null
        val done = uploaded && sent != null && sent.stopped == null && fetched !is SyncFetcher.Result.Failed
        return if (done) Result.success() else Result.retry()
    }

    companion object {
        const val UNIQUE = "larmu.account-sync"
        private const val FETCH = "fetch"

        /** WorkManager keeps its database in CE storage: FCM delivers only after the first unlock, and so is this called. */
        fun enqueue(context: Context, fetch: Boolean) {
            val request = OneTimeWorkRequestBuilder<AccountSyncWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .setInputData(workDataOf(FETCH to fetch))
                .build()
            runCatching { WorkManager.getInstance(context).enqueueUniqueWork(UNIQUE, ExistingWorkPolicy.APPEND_OR_REPLACE, request) }
        }
    }
}
