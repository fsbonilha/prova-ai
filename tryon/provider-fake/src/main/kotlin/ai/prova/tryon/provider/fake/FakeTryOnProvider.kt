package ai.prova.tryon.provider.fake

import ai.prova.tryon.api.CompletionMode
import ai.prova.tryon.api.CredentialCheck
import ai.prova.tryon.api.GarmentCategory
import ai.prova.tryon.api.ImageOutput
import ai.prova.tryon.api.ProviderCapabilities
import ai.prova.tryon.api.ProviderId
import ai.prova.tryon.api.ProviderJobHandle
import ai.prova.tryon.api.ProviderJobState
import ai.prova.tryon.api.SubmitResult
import ai.prova.tryon.api.TryOnError
import ai.prova.tryon.api.TryOnException
import ai.prova.tryon.api.TryOnProvider
import ai.prova.tryon.api.TryOnRequest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** How the fake backend behaves. */
sealed interface FakeBehavior {
    /**
     * Jobs succeed. In POLL mode they stay pending for [pendingPolls] polls. The first
     * [failingStatusCalls] status calls of each job throw [statusCallError] (the job keeps
     * running), like a flaky network or a rate-limited status endpoint.
     */
    data class Succeed(
        val pendingPolls: Int = 2,
        val costUnits: Double? = 1.0,
        val failingStatusCalls: Int = 0,
        val statusCallError: TryOnError = TryOnError.RATE_LIMITED,
    ) : FakeBehavior {
        init {
            require(pendingPolls >= 0) { "pendingPolls must not be negative" }
            require(failingStatusCalls >= 0) { "failingStatusCalls must not be negative" }
        }
    }

    /** Every request fails with [error] when submitted. */
    data class FailOnSubmit(val error: TryOnError) : FakeBehavior

    /** POLL: the job is accepted, then fails with [error]. SYNC: submit fails with [error]. */
    data class FailWhileRunning(val error: TryOnError, val pendingPolls: Int = 1) : FakeBehavior {
        init {
            require(pendingPolls >= 0) { "pendingPolls must not be negative" }
        }
    }
}

/**
 * The fake "server": job state lives here, not in [FakeTryOnProvider], so a new provider
 * instance on the same backend behaves like the app after a restart.
 */
class FakeBackend(val behavior: FakeBehavior = FakeBehavior.Succeed()) {
    internal class Job(val result: ImageOutput, var pollsLeft: Int, var statusFailuresLeft: Int)

    internal val mutex = Mutex()
    internal val jobs = mutableMapOf<String, Job>()
    internal var submitted = 0

    /** Number of distinct jobs started (repeated request ids and rejected requests don't count). */
    suspend fun submitCount(): Int = mutex.withLock { submitted }
}

/**
 * Deterministic in-memory provider for tests and UI development. No network, no randomness.
 *
 * - The result image is the person image's bytes (same MIME type), so it is predictable.
 * - Submitting the same `requestId` twice returns the same job (idempotent), so tests can
 *   prove nothing was charged twice with [FakeBackend.submitCount].
 */
class FakeTryOnProvider(
    private val backend: FakeBackend = FakeBackend(),
    completion: CompletionMode = CompletionMode.POLL,
    categories: Set<GarmentCategory> = GarmentCategory.entries.toSet(),
    override val id: ProviderId = ID,
) : TryOnProvider {

    constructor(
        behavior: FakeBehavior,
        completion: CompletionMode = CompletionMode.POLL,
        categories: Set<GarmentCategory> = GarmentCategory.entries.toSet(),
    ) : this(FakeBackend(behavior), completion, categories)

    override val displayName: String = "Fake provider"

    override val capabilities: ProviderCapabilities = ProviderCapabilities(
        categories = categories,
        maxGarmentsPerCall = 1,
        completion = completion,
        maxInputBytes = MAX_INPUT_BYTES,
        maxOutputResolution = MAX_OUTPUT_RESOLUTION,
        acceptsWornGarmentPhotos = true,
    )

    private val behavior get() = backend.behavior

    suspend fun submitCount(): Int = backend.submitCount()

    override suspend fun verifyCredentials(): CredentialCheck {
        val error = (behavior as? FakeBehavior.FailOnSubmit)?.error
        return when (error) {
            null -> CredentialCheck.Valid
            TryOnError.AUTH_FAILED -> CredentialCheck.Invalid
            in UNVERIFIABLE_ERRORS -> CredentialCheck.Unverified(error)
            // Errors about the images, content or quota say nothing about the key.
            else -> CredentialCheck.Valid
        }
    }

    override suspend fun submit(request: TryOnRequest): SubmitResult {
        // Also covers too many garments: TryOnError has no closer value for that.
        if (!capabilities.supports(request)) throw TryOnException(TryOnError.UNSUPPORTED_CATEGORY)
        val behavior = behavior
        if (behavior is FakeBehavior.FailOnSubmit) throw TryOnException(behavior.error)
        if (behavior is FakeBehavior.FailWhileRunning && capabilities.completion == CompletionMode.SYNC) {
            throw TryOnException(behavior.error)
        }

        return backend.mutex.withLock {
            val job = backend.jobs.getOrPut(request.requestId) {
                backend.submitted++
                FakeBackend.Job(
                    result = ImageOutput(request.person.bytes(), request.person.mimeType),
                    pollsLeft = pendingPolls(),
                    statusFailuresLeft = (behavior as? FakeBehavior.Succeed)?.failingStatusCalls ?: 0,
                )
            }
            when (capabilities.completion) {
                CompletionMode.SYNC -> SubmitResult.Completed(job.result, successCost())
                CompletionMode.POLL -> SubmitResult.Accepted(ProviderJobHandle(HANDLE_PREFIX + request.requestId))
            }
        }
    }

    override suspend fun status(handle: ProviderJobHandle): ProviderJobState = backend.mutex.withLock {
        val requestId = handle.value.takeIf { it.startsWith(HANDLE_PREFIX) }?.removePrefix(HANDLE_PREFIX)
        val job = requestId?.let { backend.jobs[it] } ?: throw TryOnException(TryOnError.UNKNOWN, "Unknown job handle")
        val behavior = behavior
        if (job.statusFailuresLeft > 0 && behavior is FakeBehavior.Succeed) {
            job.statusFailuresLeft--
            throw TryOnException(behavior.statusCallError)
        }
        if (job.pollsLeft > 0) {
            job.pollsLeft--
            return@withLock ProviderJobState.Pending
        }
        when (behavior) {
            is FakeBehavior.FailWhileRunning -> ProviderJobState.Failed(behavior.error)
            else -> ProviderJobState.Succeeded(job.result, successCost())
        }
    }

    private fun pendingPolls(): Int = when (val behavior = behavior) {
        is FakeBehavior.Succeed -> behavior.pendingPolls
        is FakeBehavior.FailWhileRunning -> behavior.pendingPolls
        is FakeBehavior.FailOnSubmit -> 0
    }

    private fun successCost(): Double? = (behavior as? FakeBehavior.Succeed)?.costUnits

    companion object {
        val ID = ProviderId("fake")
        private const val HANDLE_PREFIX = "fake-job-"
        private const val MAX_INPUT_BYTES = 10L * 1024 * 1024
        private const val MAX_OUTPUT_RESOLUTION = 2048
        private val UNVERIFIABLE_ERRORS = setOf(
            TryOnError.NETWORK_OFFLINE,
            TryOnError.TIMEOUT,
            TryOnError.PROVIDER_UNAVAILABLE,
            TryOnError.RATE_LIMITED,
        )
    }
}
