package ai.prova.tryon.engine.work

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import androidx.work.workDataOf
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The worker maps runner outcomes onto WorkManager results; scheduling is unique per job. */
@RunWith(RobolectricTestRunner::class)
class TryOnWorkerTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun worker(jobId: String?, outcome: JobOutcome): TryOnWorker {
        val runner = JobRunner { _, _ -> outcome }
        val factory = object : WorkerFactory() {
            override fun createWorker(
                appContext: Context,
                workerClassName: String,
                workerParameters: WorkerParameters,
            ): ListenableWorker = TryOnWorker(appContext, workerParameters, runner)
        }
        return TestListenableWorkerBuilder<TryOnWorker>(context)
            .setInputData(jobId?.let { workDataOf(TryOnWorker.KEY_JOB_ID to it) } ?: workDataOf())
            .setWorkerFactory(factory)
            .build()
    }

    @Test
    fun finished_isSuccess() = runTest {
        assertThat(worker("job-1", JobOutcome.FINISHED).doWork())
            .isEqualTo(ListenableWorker.Result.success())
    }

    @Test
    fun lostContact_isRetry() = runTest {
        assertThat(worker("job-1", JobOutcome.RETRY_LATER).doWork())
            .isEqualTo(ListenableWorker.Result.retry())
    }

    @Test
    fun missingJobId_isFailure() = runTest {
        assertThat(worker(null, JobOutcome.FINISHED).doWork())
            .isEqualTo(ListenableWorker.Result.failure())
    }

    @Test
    fun scheduler_keepsOneWorkItemPerJob_andNeedsNetwork() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
        val workManager = WorkManager.getInstance(context)
        val scheduler = TryOnScheduler(workManager)

        scheduler.enqueue("job-1")
        scheduler.enqueue("job-1")
        scheduler.enqueue("job-2")

        val job1 = workManager.getWorkInfosForUniqueWork(TryOnScheduler.uniqueName("job-1")).get()
        assertThat(job1).hasSize(1)
        assertThat(job1.single().state).isEqualTo(WorkInfo.State.ENQUEUED) // Waiting for the network.
        assertThat(job1.single().constraints.requiredNetworkType).isEqualTo(NetworkType.CONNECTED)
        assertThat(workManager.getWorkInfosByTag(TryOnScheduler.TAG).get()).hasSize(2)
    }
}
