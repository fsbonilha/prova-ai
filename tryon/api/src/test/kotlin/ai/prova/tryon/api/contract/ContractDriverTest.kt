package ai.prova.tryon.api.contract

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
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertThrows
import org.junit.Test

/** Checks the contract suite's driver itself, with hand-written providers. */
class ContractDriverTest {

    private val result = ImageOutput(byteArrayOf(1), "image/jpeg")

    @Test
    fun syncCompletion_isSuccessWithoutHandle() = runTest {
        val provider = ScriptedProvider(submit = { SubmitResult.Completed(result, 2.0) })

        assertThat(runToCompletion(provider, ContractFixtures.request()))
            .isEqualTo(ContractOutcome.Success(result, 2.0, handle = null))
    }

    @Test
    fun pollCompletion_pollsUntilSucceeded() = runTest {
        var polls = 0
        val handle = ProviderJobHandle("h")
        val provider = ScriptedProvider(
            submit = { SubmitResult.Accepted(handle) },
            status = { if (++polls < 3) ProviderJobState.Pending else ProviderJobState.Succeeded(result, null) },
        )

        assertThat(runToCompletion(provider, ContractFixtures.request()))
            .isEqualTo(ContractOutcome.Success(result, null, handle))
        assertThat(polls).isEqualTo(3)
    }

    @Test
    fun failures_recordTheirStage() = runTest {
        val failsOnSubmit = ScriptedProvider(submit = { throw TryOnException(TryOnError.AUTH_FAILED, "bad key") })
        val failsOnStatus = ScriptedProvider(
            submit = { SubmitResult.Accepted(ProviderJobHandle("h")) },
            status = { throw TryOnException(TryOnError.TIMEOUT) },
        )
        val jobFails = ScriptedProvider(
            submit = { SubmitResult.Accepted(ProviderJobHandle("h")) },
            status = { ProviderJobState.Failed(TryOnError.CONTENT_BLOCKED) },
        )

        assertThat(runToCompletion(failsOnSubmit, ContractFixtures.request()))
            .isEqualTo(ContractOutcome.Failure(TryOnError.AUTH_FAILED, FailureStage.SUBMIT))
        assertThat(runToCompletion(failsOnStatus, ContractFixtures.request()))
            .isEqualTo(ContractOutcome.Failure(TryOnError.TIMEOUT, FailureStage.STATUS_CALL))
        assertThat(runToCompletion(jobFails, ContractFixtures.request()))
            .isEqualTo(ContractOutcome.Failure(TryOnError.CONTENT_BLOCKED, FailureStage.JOB))
    }

    @Test
    fun jobThatNeverFinishes_failsInsteadOfHanging() {
        val provider = ScriptedProvider(
            submit = { SubmitResult.Accepted(ProviderJobHandle("h")) },
            status = { ProviderJobState.Pending },
        )

        assertThrows(AssertionError::class.java) {
            runTest { runToCompletion(provider, ContractFixtures.request()) }
        }
    }

    private class ScriptedProvider(
        private val submit: (TryOnRequest) -> SubmitResult,
        private val status: (ProviderJobHandle) -> ProviderJobState = { ProviderJobState.Pending },
    ) : TryOnProvider {
        override val id = ProviderId("scripted")
        override val displayName = "Scripted"
        override val capabilities = ProviderCapabilities(
            categories = setOf(GarmentCategory.TOP),
            maxGarmentsPerCall = 1,
            completion = CompletionMode.POLL,
            maxInputBytes = 1,
            maxOutputResolution = 1,
            acceptsWornGarmentPhotos = false,
        )

        override suspend fun verifyCredentials() = CredentialCheck.Valid
        override suspend fun submit(request: TryOnRequest) = submit.invoke(request)
        override suspend fun status(handle: ProviderJobHandle) = status.invoke(handle)
    }
}
