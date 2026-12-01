package ai.prova.tryon.engine.work

import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit
import javax.inject.Inject

/**
 * Starts the background work for a try-on job (design §4.6). One unique work item per
 * job: enqueuing the same job again while it runs or waits does nothing, so a job never
 * has two workers (and never two submits). Runs only with a network connection, so a
 * try-on started offline waits in the queue.
 */
class TryOnScheduler @Inject constructor(
    private val workManager: WorkManager,
) {
    fun enqueue(jobId: String) {
        val request = OneTimeWorkRequestBuilder<TryOnWorker>()
            .setInputData(workDataOf(TryOnWorker.KEY_JOB_ID to jobId))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
            .addTag(TAG)
            .build()
        workManager.enqueueUniqueWork(uniqueName(jobId), ExistingWorkPolicy.KEEP, request)
    }

    companion object {
        const val TAG = "tryon"
        private const val BACKOFF_SECONDS = 30L

        fun uniqueName(jobId: String) = "tryon-$jobId"
    }
}
