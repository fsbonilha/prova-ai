package ai.prova.tryon.engine.work

import ai.prova.core.data.model.JobStatus
import ai.prova.core.data.model.TryOnJob
import ai.prova.core.data.repository.GarmentRepository
import ai.prova.core.data.repository.PersonPhotoRepository
import ai.prova.core.data.repository.TryOnJobRepository
import ai.prova.core.security.ImageNotFoundException
import ai.prova.tryon.api.GarmentInput
import ai.prova.tryon.api.ImageInput
import ai.prova.tryon.api.TryOnError
import ai.prova.tryon.api.TryOnRequest
import ai.prova.tryon.engine.EngineResult
import ai.prova.tryon.engine.ProviderRegistry
import ai.prova.tryon.engine.SavedJob
import ai.prova.tryon.engine.TryOnEngine
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.GeneralSecurityException
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException

/** Runs one try-on job; [TryOnWorker] depends on this so it can be tested alone. */
fun interface JobRunner {
    /** [runAttempt] counts earlier runs of this job's work (0 the first time). */
    suspend fun run(jobId: String, runAttempt: Int): JobOutcome
}

enum class JobOutcome {
    /** The job is finished (succeeded, failed or gone). */
    FINISHED,

    /** Lost contact with a running job; run again later (it will resume). */
    RETRY_LATER,
}

/**
 * One run of a try-on job (design §4.6, §5.5): load and prepare the inputs, run the
 * engine (submit, or resume from the saved handle), store the encrypted result, notify.
 *
 * Never submits a job twice: finished jobs are skipped, and the provider's handle is
 * saved in Room as soon as the job is accepted (even if the worker is being stopped), so
 * a later run polls that handle instead. Only if the process dies in the instant between
 * the provider accepting the job and the handle being saved can a second submit happen;
 * the job id is sent as the request id, which prevents a second charge only if the
 * provider supports idempotency keys.
 *
 * Every run ends with the job finished or with work scheduled to resume it: an
 * unexpected error fails a job that no provider holds yet, and retries (a few times) one
 * that a provider already holds, so its paid result isn't lost.
 */
class TryOnJobRunner @Inject constructor(
    private val jobs: TryOnJobRepository,
    private val inputs: TryOnInputs,
    private val engine: TryOnEngine,
    private val notifier: TryOnNotifier,
) : JobRunner {

    // Unexpected errors must end in a recorded state, not a stuck job. They are not logged:
    // messages may contain response bodies or paths (CLAUDE.md).
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    override suspend fun run(jobId: String, runAttempt: Int): JobOutcome {
        // Deleted by the user meanwhile, or already done: nothing to do, nothing to pay.
        val job = jobs.get(jobId)?.takeUnless { it.status in FINISHED_STATUSES } ?: return JobOutcome.FINISHED

        var saved = job.savedJob()
        return try {
            finish(jobId, execute(job, saved) { saved = it })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            finish(jobId, unexpectedFailure(saved, runAttempt))
        }
    }

    private suspend fun execute(job: TryOnJob, saved: SavedJob?, onSaved: (SavedJob) -> Unit): EngineResult {
        val request = try {
            inputs.requestFor(job)
        } catch (e: InvalidInputException) {
            // Inputs gone or unreadable. A job a provider already holds is still polled.
            return saved?.let { engine.pollSaved(it) } ?: EngineResult.Failed(e.error, providerId = null)
        }
        return engine.run(
            request,
            onAccepted = { accepted ->
                // Saved even if the worker is being stopped: losing the handle means paying twice.
                withContext(NonCancellable) { jobs.saveHandle(job.id, accepted.providerId, accepted.handle) }
                onSaved(accepted)
            },
            resumeFrom = saved,
        )
    }

    private fun unexpectedFailure(saved: SavedJob?, runAttempt: Int): EngineResult =
        if (saved != null && runAttempt + 1 < MAX_RUN_ATTEMPTS) {
            EngineResult.Interrupted(TryOnError.UNKNOWN, saved)
        } else {
            EngineResult.Failed(TryOnError.UNKNOWN, saved?.providerId)
        }

    private suspend fun finish(jobId: String, result: EngineResult): JobOutcome = when (result) {
        is EngineResult.Succeeded -> {
            // Non-cancellable: a half-finished store would leave an unreferenced result file.
            val stored = withContext(NonCancellable) {
                jobs.markSucceeded(jobId, result.providerId, result.result.bytes(), result.costUnits)
            }
            // False if the user deleted the job while it ran: then there's nothing to announce.
            if (stored) notifier.notifyFinished(jobId, succeeded = true)
            JobOutcome.FINISHED
        }
        is EngineResult.Failed -> {
            val recorded = withContext(NonCancellable) { jobs.markFailed(jobId, result.error, result.providerId) }
            if (recorded) notifier.notifyFinished(jobId, succeeded = false)
            JobOutcome.FINISHED
        }
        is EngineResult.Interrupted -> JobOutcome.RETRY_LATER
    }

    private fun TryOnJob.savedJob(): SavedJob? =
        providerJobHandle?.let { handle -> providerId?.let { SavedJob(it, handle) } }

    private companion object {

        /**
         * Total runs of a job (WorkManager's attempt count, which also counts offline
         * retries) after which an unexpected error ends it instead of retrying.
         */
        const val MAX_RUN_ATTEMPTS = 5
    }
}

/** Jobs in these states never run again. */
private val FINISHED_STATUSES = setOf(JobStatus.SUCCEEDED, JobStatus.FAILED, JobStatus.BLOCKED)

/** A job's stored inputs are missing or unreadable. */
class InvalidInputException(val error: TryOnError) : Exception(error.name)

/**
 * Builds the provider request for a job from the encrypted local images (design §5.5
 * step 3): decrypt, resize to the providers' limits, strip EXIF.
 */
class TryOnInputs @Inject constructor(
    private val photos: PersonPhotoRepository,
    private val garments: GarmentRepository,
    private val registry: ProviderRegistry,
    private val preparer: ImagePreparer,
) {
    suspend fun requestFor(job: TryOnJob): TryOnRequest {
        val limits = inputLimits()
        val person = prepare(TryOnError.INVALID_PERSON_IMAGE, limits) {
            photos.readImage(photos.get(job.personPhotoId) ?: throw ImageNotFoundException())
        }
        val garmentInputs = job.garmentIds.map { id ->
            val garment = garments.get(id) ?: throw InvalidInputException(TryOnError.INVALID_GARMENT_IMAGE)
            // The cutout (background removed) is what providers work best with.
            val image = prepare(TryOnError.INVALID_GARMENT_IMAGE, limits) { garments.readCutout(garment) }
            GarmentInput(image, garment.category)
        }
        return TryOnRequest(requestId = job.id, person = person, garments = garmentInputs)
    }

    private suspend fun prepare(error: TryOnError, limits: InputLimits, read: suspend () -> ByteArray): ImageInput =
        try {
            preparer.prepare(read(), limits)
        } catch (_: IOException) {
            // Missing (ImageNotFoundException) or unreadable file.
            throw InvalidInputException(error)
        } catch (_: GeneralSecurityException) {
            // Can't be decrypted (e.g. keys lost).
            throw InvalidInputException(error)
        } catch (_: UnreadableImageException) {
            throw InvalidInputException(error)
        } catch (_: OutOfMemoryError) {
            // A photo too large for this device: fail the job rather than crash the worker.
            throw InvalidInputException(TryOnError.UNKNOWN)
        }

    /** The strictest byte limit of the providers that could run the job. */
    internal suspend fun inputLimits(): InputLimits {
        val providerMax = registry.usable().minOfOrNull { it.capabilities.maxInputBytes } ?: Long.MAX_VALUE
        return InputLimits(maxBytes = providerMax.coerceIn(InputLimits.MIN_BYTES, InputLimits.DEFAULT_MAX_BYTES))
    }
}
