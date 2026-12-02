package ai.prova.tryon.engine.work

import ai.prova.core.data.model.JobStatus
import ai.prova.core.data.model.QualityScore
import ai.prova.core.data.model.SourceType
import ai.prova.core.data.testing.DataTestHarness
import ai.prova.tryon.api.CompletionMode
import ai.prova.tryon.api.GarmentCategory
import ai.prova.tryon.api.ProviderId
import ai.prova.tryon.api.ProviderJobHandle
import ai.prova.tryon.api.ProviderJobState
import ai.prova.tryon.api.SubmitResult
import ai.prova.tryon.api.TryOnError
import ai.prova.tryon.api.TryOnProvider
import ai.prova.tryon.api.TryOnRequest
import ai.prova.tryon.engine.EngineConfig
import ai.prova.tryon.engine.ProviderRegistry
import ai.prova.tryon.engine.ProviderRouter
import ai.prova.tryon.engine.RetryPolicy
import ai.prova.tryon.engine.SetAvailability
import ai.prova.tryon.engine.TestPreferences
import ai.prova.tryon.engine.TryOnEngine
import ai.prova.tryon.provider.fake.FakeBackend
import ai.prova.tryon.provider.fake.FakeBehavior
import ai.prova.tryon.provider.fake.FakeTryOnProvider
import android.content.Context
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import androidx.work.testing.WorkManagerTestInitHelper
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TryOnJobRunnerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val data by lazy { DataTestHarness(File(tmp.root, "images")) }
    private val notifier = RecordingNotifier()

    @After
    fun close() = data.close()

    /** A fresh "process": new provider and engine instances on the same backend and storage. */
    private fun runner(
        backend: FakeBackend,
        capture: MutableList<TryOnRequest>? = null,
        completion: CompletionMode = CompletionMode.POLL,
        wrap: (TryOnProvider) -> TryOnProvider = { it },
    ): TryOnJobRunner {
        val fake: TryOnProvider = FakeTryOnProvider(backend, completion)
        val provider = wrap(capture?.let { Capturing(fake, it) } ?: fake)
        val registry = ProviderRegistry(setOf(provider), SetAvailability(setOf(FakeTryOnProvider.ID)))
        val router = ProviderRouter(registry, TestPreferences(selected = FakeTryOnProvider.ID))
        val engine = TryOnEngine(router, registry, EngineConfig(retry = RetryPolicy(jitter = 0.0), random = Random(0)))
        val inputs = TryOnInputs(data.photos, data.garments, registry, ImagePreparer())
        return TryOnJobRunner(data.jobs, inputs, engine, notifier)
    }

    private suspend fun newJob(): String {
        val personBytes = TestImages.jpegWithExif(64, 96, ExifInterface.ORIENTATION_NORMAL, tmp.root)
        val photo = data.photos.add(personBytes, QualityScore(1f))
        val garment = data.garments.add(
            TestImages.jpeg(40, 40, 2),
            TestImages.jpeg(30, 50, 3), // Cutout: a different size than the original.
            GarmentCategory.TOP,
            SourceType.FLAT_LAY,
        )
        return data.jobs.create(photo.id, listOf(garment.id)).id
    }

    @Test
    fun success_storesResultSavesHandleAndNotifies() = runTest {
        val backend = FakeBackend()
        val id = newJob()

        assertThat(runner(backend).run(id, 0)).isEqualTo(JobOutcome.FINISHED)

        val job = data.jobs.get(id)!!
        assertThat(job.status).isEqualTo(JobStatus.SUCCEEDED)
        assertThat(job.providerJobHandle).isEqualTo(ProviderJobHandle("fake-job-$id"))
        assertThat(data.jobs.readResult(job)).isNotEmpty()
        assertThat(job.costUnits).isEqualTo(1.0)
        assertThat(backend.submitCount()).isEqualTo(1)
        assertThat(notifier.calls).containsExactly(id to true)
    }

    @Test
    fun finishedJob_isNeverSubmittedAgain() = runTest {
        val backend = FakeBackend()
        val id = newJob()
        runner(backend).run(id, 0)

        runner(backend).run(id, 0)

        assertThat(backend.submitCount()).isEqualTo(1)
        assertThat(notifier.calls).hasSize(1)
    }

    @Test
    fun lostContact_thenRestart_resumesFromSavedHandleWithoutSubmittingAgain() = runTest {
        val offlineOnce = FakeBehavior.Succeed(failingStatusCalls = 1, statusCallError = TryOnError.NETWORK_OFFLINE)
        val backend = FakeBackend(offlineOnce)
        val id = newJob()

        assertThat(runner(backend).run(id, 0)).isEqualTo(JobOutcome.RETRY_LATER)
        val waiting = data.jobs.get(id)!!
        assertThat(waiting.status).isEqualTo(JobStatus.RUNNING)
        assertThat(waiting.providerJobHandle).isNotNull()
        assertThat(notifier.calls).isEmpty()

        // New process: new runner, engine and provider instances.
        assertThat(runner(backend).run(id, 0)).isEqualTo(JobOutcome.FINISHED)

        assertThat(data.jobs.get(id)!!.status).isEqualTo(JobStatus.SUCCEEDED)
        assertThat(backend.submitCount()).isEqualTo(1)
    }

    @Test
    fun blockedContent_isRecordedAsBlocked() = runTest {
        val id = newJob()

        runner(FakeBackend(FakeBehavior.FailOnSubmit(TryOnError.CONTENT_BLOCKED))).run(id, 0)

        val job = data.jobs.get(id)!!
        assertThat(job.status).isEqualTo(JobStatus.BLOCKED)
        assertThat(job.error).isEqualTo(TryOnError.CONTENT_BLOCKED)
        assertThat(notifier.calls).containsExactly(id to false)
    }

    @Test
    fun deletedPhoto_failsWithoutCallingTheProvider() = runTest {
        val backend = FakeBackend()
        val id = newJob()
        data.photos.delete(data.jobs.get(id)!!.personPhotoId)

        runner(backend).run(id, 0)

        assertThat(data.jobs.get(id)!!.error).isEqualTo(TryOnError.INVALID_PERSON_IMAGE)
        assertThat(backend.submitCount()).isEqualTo(0)
    }

    @Test
    fun uploadedImagesAreStrippedJpegs_andGarmentIsTheCutout() = runTest {
        val sent = mutableListOf<TryOnRequest>()
        val id = newJob()

        runner(FakeBackend(), sent).run(id, 0)

        val request = sent.single()
        assertThat(request.requestId).isEqualTo(id)
        assertThat(TestImages.exif(request.person.bytes()).getAttribute(ExifInterface.TAG_MAKE)).isNull()
        assertThat(TestImages.exif(request.person.bytes()).latLong).isNull()
        assertThat(request.person.mimeType).isEqualTo("image/jpeg")
        val garment = request.garments.single()
        assertThat(garment.category).isEqualTo(GarmentCategory.TOP)
        assertThat(TestImages.size(garment.image.bytes())).isEqualTo(30 to 50) // The cutout, not the original.
        assertThat(TestImages.exif(garment.image.bytes()).getAttribute(ExifInterface.TAG_MAKE)).isNull()
    }

    @Test
    fun throughWorkManager_waitsForNetwork_thenRunsTheJob() = runTest {
        val backend = FakeBackend(FakeBehavior.Succeed(pendingPolls = 0))
        val id = newJob()
        val realRunner = runner(backend)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val factory = object : WorkerFactory() {
            override fun createWorker(
                appContext: Context,
                workerClassName: String,
                workerParameters: WorkerParameters,
            ): ListenableWorker = TryOnWorker(appContext, workerParameters, realRunner)
        }
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).setWorkerFactory(factory).build(),
        )
        val workManager = WorkManager.getInstance(context)
        TryOnScheduler(workManager).enqueue(id)
        val work = workManager.getWorkInfosForUniqueWork(TryOnScheduler.uniqueName(id)).get().single()
        assertThat(data.jobs.get(id)!!.status).isEqualTo(JobStatus.QUEUED) // Offline: still waiting.

        WorkManagerTestInitHelper.getTestDriver(context)!!.setAllConstraintsMet(work.id)
        val finished = waitFor { workManager.getWorkInfoById(work.id).get()!!.state.isFinished }

        assertThat(finished).isTrue()
        assertThat(workManager.getWorkInfoById(work.id).get()!!.state).isEqualTo(WorkInfo.State.SUCCEEDED)
        assertThat(data.jobs.get(id)!!.status).isEqualTo(JobStatus.SUCCEEDED)
        assertThat(backend.submitCount()).isEqualTo(1)
    }

    /** The worker runs on real threads (and the engine polls in real time): wait for it. */
    private fun waitFor(condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(50)
        }
        return condition()
    }

    // ---- Review findings: never drop a paid job, never leave a job stuck ----------------------

    private val offlineOnce = FakeBehavior.Succeed(failingStatusCalls = 1, statusCallError = TryOnError.NETWORK_OFFLINE)

    @Test
    fun resumedJobWhosePhotoWasDeleted_isStillPolledToTheEnd() = runTest {
        val backend = FakeBackend(offlineOnce)
        val id = newJob()
        assertThat(runner(backend).run(id, 0)).isEqualTo(JobOutcome.RETRY_LATER)
        data.photos.delete(data.jobs.get(id)!!.personPhotoId)

        assertThat(runner(backend).run(id, 1)).isEqualTo(JobOutcome.FINISHED)

        assertThat(data.jobs.get(id)!!.status).isEqualTo(JobStatus.SUCCEEDED)
        assertThat(backend.submitCount()).isEqualTo(1)
    }

    @Test
    fun resultCannotBeStored_afterProviderAccepted_retriesThenResumes() = runTest {
        val backend = FakeBackend()
        val id = newJob()
        readOnlyImages { // e.g. disk full
            assertThat(runner(backend).run(id, 0)).isEqualTo(JobOutcome.RETRY_LATER)
            assertThat(data.jobs.get(id)!!.providerJobHandle).isNotNull()
        }

        assertThat(runner(backend).run(id, 1)).isEqualTo(JobOutcome.FINISHED)
        assertThat(data.jobs.get(id)!!.status).isEqualTo(JobStatus.SUCCEEDED)
        assertThat(backend.submitCount()).isEqualTo(1)
    }

    @Test
    fun unexpectedError_givesUpAfterLimitedRetries() = runTest {
        val id = newJob()

        readOnlyImages { assertThat(runner(FakeBackend()).run(id, 4)).isEqualTo(JobOutcome.FINISHED) }

        assertThat(data.jobs.get(id)!!.error).isEqualTo(TryOnError.UNKNOWN)
        assertThat(notifier.calls).containsExactly(id to false)
    }

    @Test
    fun unexpectedError_beforeAnyProviderHoldsTheJob_failsIt() = runTest {
        val id = newJob()

        // SYNC: no handle is ever saved, so there is nothing to resume.
        readOnlyImages {
            assertThat(runner(FakeBackend(), completion = CompletionMode.SYNC).run(id, 0))
                .isEqualTo(JobOutcome.FINISHED)
        }

        assertThat(data.jobs.get(id)!!.status).isEqualTo(JobStatus.FAILED)
        assertThat(data.jobs.get(id)!!.error).isEqualTo(TryOnError.UNKNOWN)
    }

    /** Makes storing images fail (like a full disk) while [block] runs. */
    private suspend fun readOnlyImages(block: suspend () -> Unit) {
        val dir = File(tmp.root, "images")
        check(dir.setWritable(false))
        try {
            block()
        } finally {
            dir.setWritable(true)
        }
    }

    @Test
    fun jobDeletedWhileRunning_isNotAnnounced() = runTest {
        val id = newJob()
        val deletesJob: (TryOnProvider) -> TryOnProvider = { provider ->
            object : TryOnProvider by provider {
                override suspend fun status(handle: ProviderJobHandle): ProviderJobState {
                    data.jobs.delete(id) // The user deletes the history item meanwhile.
                    return provider.status(handle)
                }
            }
        }

        runner(FakeBackend(), wrap = deletesJob).run(id, 0)

        assertThat(data.jobs.get(id)).isNull()
        assertThat(notifier.calls).isEmpty()
        // Photo + garment original + cutout; no orphan result file.
        assertThat(File(tmp.root, "images").listFiles().orEmpty().filter { it.name.endsWith(".enc") }).hasSize(3)
    }

    @Test
    fun throughWorkManager_lostContact_isRetried_andResumesWithoutResubmitting() = runTest {
        val backend = FakeBackend(offlineOnce)
        val id = newJob()
        val realRunner = runner(backend)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val factory = object : WorkerFactory() {
            override fun createWorker(
                appContext: Context,
                workerClassName: String,
                workerParameters: WorkerParameters,
            ): ListenableWorker = TryOnWorker(appContext, workerParameters, realRunner)
        }
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).setWorkerFactory(factory).build(),
        )
        val workManager = WorkManager.getInstance(context)
        val driver = WorkManagerTestInitHelper.getTestDriver(context)!!
        TryOnScheduler(workManager).enqueue(id)
        val workId = workManager.getWorkInfosForUniqueWork(TryOnScheduler.uniqueName(id)).get().single().id

        driver.setAllConstraintsMet(workId)
        // WorkManager keeps the work and schedules it again (with backoff).
        assertThat(
            waitFor {
                val info = workManager.getWorkInfoById(workId).get()!!
                info.runAttemptCount == 1 && info.state == WorkInfo.State.ENQUEUED
            },
        ).isTrue()
        assertThat(data.jobs.get(id)!!.status).isEqualTo(JobStatus.RUNNING)

        // The test driver can't skip a retry backoff, so run the second attempt directly,
        // as WorkManager would: same worker class, attempt count 1, a fresh runner ("process").
        val secondRun = TestListenableWorkerBuilder<TryOnWorker>(context)
            .setInputData(workDataOf(TryOnWorker.KEY_JOB_ID to id))
            .setRunAttemptCount(1)
            .setWorkerFactory(factoryFor(runner(backend)))
            .build()

        assertThat(secondRun.doWork()).isEqualTo(ListenableWorker.Result.success())
        assertThat(data.jobs.get(id)!!.status).isEqualTo(JobStatus.SUCCEEDED)
        assertThat(backend.submitCount()).isEqualTo(1)
    }

    private fun factoryFor(runner: JobRunner) = object : WorkerFactory() {
        override fun createWorker(
            appContext: Context,
            workerClassName: String,
            workerParameters: WorkerParameters,
        ): ListenableWorker = TryOnWorker(appContext, workerParameters, runner)
    }

    @Test
    fun uploadLimit_isTheStrictestUsableProvider_withinSaneBounds() = runTest {
        fun provider(id: String, maxBytes: Long): TryOnProvider {
            val fake = FakeTryOnProvider(id = ProviderId(id))
            return object : TryOnProvider by fake {
                override val capabilities = fake.capabilities.copy(maxInputBytes = maxBytes)
            }
        }
        fun limitFor(vararg providers: TryOnProvider) = runBlocking {
            val registry = ProviderRegistry(providers.toSet(), SetAvailability(providers.map { it.id }.toSet()))
            TryOnInputs(data.photos, data.garments, registry, ImagePreparer()).inputLimits().maxBytes
        }

        assertThat(limitFor(provider("a", 900_000), provider("b", 500_000))).isEqualTo(500_000)
        assertThat(limitFor(provider("a", 100L * 1024 * 1024))).isEqualTo(InputLimits.DEFAULT_MAX_BYTES)
        assertThat(limitFor(provider("a", 1_000))).isEqualTo(InputLimits.MIN_BYTES)
        assertThat(limitFor()).isEqualTo(InputLimits.DEFAULT_MAX_BYTES)
    }

    @Test
    fun deletedJob_isIgnored() = runTest {
        assertThat(runner(FakeBackend()).run("no-such-job", 0)).isEqualTo(JobOutcome.FINISHED)
    }

    private class RecordingNotifier : TryOnNotifier {
        val calls = mutableListOf<Pair<String, Boolean>>()
        override fun notifyFinished(jobId: String, succeeded: Boolean) {
            calls += jobId to succeeded
        }
    }

    private class Capturing(
        private val delegate: TryOnProvider,
        private val sent: MutableList<TryOnRequest>,
    ) : TryOnProvider by delegate {
        override suspend fun submit(request: TryOnRequest): SubmitResult =
            delegate.submit(request).also { sent += request }
        override suspend fun status(handle: ProviderJobHandle): ProviderJobState = delegate.status(handle)
    }
}
