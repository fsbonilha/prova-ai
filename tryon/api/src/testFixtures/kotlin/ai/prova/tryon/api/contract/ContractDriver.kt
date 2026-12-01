package ai.prova.tryon.api.contract

import ai.prova.tryon.api.GarmentCategory
import ai.prova.tryon.api.GarmentInput
import ai.prova.tryon.api.ImageInput
import ai.prova.tryon.api.ImageOutput
import ai.prova.tryon.api.ProviderJobHandle
import ai.prova.tryon.api.ProviderJobState
import ai.prova.tryon.api.SubmitResult
import ai.prova.tryon.api.TryOnError
import ai.prova.tryon.api.TryOnException
import ai.prova.tryon.api.TryOnProvider
import ai.prova.tryon.api.TryOnRequest
import kotlinx.coroutines.delay

/** What happened when a request was run to the end. */
sealed interface ContractOutcome {
    data class Success(
        val result: ImageOutput,
        val costUnits: Double?,
        /** Null when the provider completed synchronously. */
        val handle: ProviderJobHandle?,
    ) : ContractOutcome

    data class Failure(
        val error: TryOnError,
        val stage: FailureStage,
        /** The thrown exception, if any (checked for leaked secrets). Not part of equality. */
        val thrown: Throwable? = null,
    ) : ContractOutcome {
        override fun equals(other: Any?): Boolean =
            other is Failure && error == other.error && stage == other.stage

        override fun hashCode(): Int = 31 * error.hashCode() + stage.hashCode()
    }
}

object ContractFixtures {
    private const val FIXTURE_SIZE = 8
    private const val GARMENT_BYTE_OFFSET = 100

    /** Small, distinct stand-ins for photos; adapters under test talk to a fake backend. */
    val personImage = ImageInput(ByteArray(FIXTURE_SIZE) { it.toByte() }, "image/jpeg")
    val garmentImage = ImageInput(ByteArray(FIXTURE_SIZE) { (it + GARMENT_BYTE_OFFSET).toByte() }, "image/jpeg")

    fun request(
        requestId: String = "contract-request-1",
        category: GarmentCategory = GarmentCategory.TOP,
    ): TryOnRequest = TryOnRequest(
        requestId = requestId,
        person = personImage,
        garments = listOf(GarmentInput(garmentImage, category)),
    )
}

/** Delay between polls, in virtual time (tests run under `runTest` by default). */
const val CONTRACT_POLL_INTERVAL_MS = 2_000L

/** Upper bound so a provider that never finishes fails the test instead of hanging. */
const val CONTRACT_MAX_POLLS = 100

/**
 * Submits [request] and polls until the job finishes or a call fails, recording at which
 * [FailureStage] a failure surfaced.
 */
suspend fun runToCompletion(provider: TryOnProvider, request: TryOnRequest): ContractOutcome {
    val submitted = try {
        provider.submit(request)
    } catch (e: TryOnException) {
        return ContractOutcome.Failure(e.error, FailureStage.SUBMIT, e)
    }
    return when (submitted) {
        is SubmitResult.Completed -> ContractOutcome.Success(submitted.result, submitted.costUnits, handle = null)
        is SubmitResult.Accepted -> pollUntilDone(provider, submitted.handle)
    }
}

/** Polls [handle] until the job finishes or a status call fails. */
suspend fun pollUntilDone(provider: TryOnProvider, handle: ProviderJobHandle): ContractOutcome {
    var outcome: ContractOutcome? = null
    var polls = 0
    while (outcome == null) {
        if (polls++ == CONTRACT_MAX_POLLS) {
            throw AssertionError("Job $handle still pending after $CONTRACT_MAX_POLLS polls")
        }
        outcome = pollOnce(provider, handle)
        if (outcome == null) delay(CONTRACT_POLL_INTERVAL_MS)
    }
    return outcome
}

/** One status call; null while the job is still pending. */
private suspend fun pollOnce(provider: TryOnProvider, handle: ProviderJobHandle): ContractOutcome? =
    try {
        when (val state = provider.status(handle)) {
            ProviderJobState.Pending -> null
            is ProviderJobState.Succeeded -> ContractOutcome.Success(state.result, state.costUnits, handle)
            is ProviderJobState.Failed -> ContractOutcome.Failure(state.error, FailureStage.JOB)
        }
    } catch (e: TryOnException) {
        ContractOutcome.Failure(e.error, FailureStage.STATUS_CALL, e)
    }
