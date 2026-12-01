package ai.prova.tryon.engine.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/**
 * Runs a try-on job in the background (design §4.6) so a 20–45 s generation survives
 * the user leaving the app. If the process dies, WorkManager runs it again and
 * [TryOnJobRunner] resumes polling from the saved handle.
 */
@HiltWorker
class TryOnWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val runner: JobRunner,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val jobId = inputData.getString(KEY_JOB_ID) ?: return Result.failure()
        return when (runner.run(jobId, runAttemptCount)) {
            JobOutcome.FINISHED -> Result.success()
            JobOutcome.RETRY_LATER -> Result.retry()
        }
    }

    companion object {
        const val KEY_JOB_ID = "job_id"
    }
}
