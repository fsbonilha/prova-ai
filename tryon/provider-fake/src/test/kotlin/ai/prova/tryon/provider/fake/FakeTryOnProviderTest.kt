package ai.prova.tryon.provider.fake

import ai.prova.tryon.api.CompletionMode
import ai.prova.tryon.api.CredentialCheck
import ai.prova.tryon.api.GarmentCategory
import ai.prova.tryon.api.ProviderJobHandle
import ai.prova.tryon.api.ProviderJobState
import ai.prova.tryon.api.SubmitResult
import ai.prova.tryon.api.TryOnError
import ai.prova.tryon.api.TryOnException
import ai.prova.tryon.api.contract.ContractFixtures
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** Fake-specific behavior that the engine and worker tests rely on. */
class FakeTryOnProviderTest {

    @Test
    fun sameRequestId_isOneJob() = runTest {
        val fake = FakeTryOnProvider()

        val first = fake.submit(ContractFixtures.request(requestId = "job-1"))
        val again = fake.submit(ContractFixtures.request(requestId = "job-1"))
        fake.submit(ContractFixtures.request(requestId = "job-2"))

        assertThat(again).isEqualTo(first)
        assertThat(fake.submitCount()).isEqualTo(2)
    }

    @Test
    fun pollMode_staysPendingForConfiguredPolls() = runTest {
        val fake = FakeTryOnProvider(FakeBehavior.Succeed(pendingPolls = 2, costUnits = 3.0))
        val handle = (fake.submit(ContractFixtures.request()) as SubmitResult.Accepted).handle

        assertThat(fake.status(handle)).isEqualTo(ProviderJobState.Pending)
        assertThat(fake.status(handle)).isEqualTo(ProviderJobState.Pending)
        val done = fake.status(handle) as ProviderJobState.Succeeded
        assertThat(done.costUnits).isEqualTo(3.0)
    }

    @Test
    fun result_isPersonImage() = runTest {
        val fake = FakeTryOnProvider(FakeBehavior.Succeed(), completion = CompletionMode.SYNC)

        val completed = fake.submit(ContractFixtures.request()) as SubmitResult.Completed

        assertThat(completed.result.bytes()).isEqualTo(ContractFixtures.personImage.bytes())
        assertThat(completed.result.mimeType).isEqualTo(ContractFixtures.personImage.mimeType)
    }

    @Test
    fun failWhileRunning_failsAfterAcceptance() = runTest {
        val fake = FakeTryOnProvider(FakeBehavior.FailWhileRunning(TryOnError.CONTENT_BLOCKED, pendingPolls = 1))
        val handle = (fake.submit(ContractFixtures.request()) as SubmitResult.Accepted).handle

        assertThat(fake.status(handle)).isEqualTo(ProviderJobState.Pending)
        assertThat(fake.status(handle)).isEqualTo(ProviderJobState.Failed(TryOnError.CONTENT_BLOCKED))
    }

    @Test
    fun unknownHandle_throwsUnknown() = runTest {
        val error = runCatching { FakeTryOnProvider().status(ProviderJobHandle("nope")) }.exceptionOrNull()

        assertThat((error as TryOnException).error).isEqualTo(TryOnError.UNKNOWN)
    }

    @Test
    fun handleMustBeOneTheFakeIssued() = runTest {
        val fake = FakeTryOnProvider()
        fake.submit(ContractFixtures.request(requestId = "job-1"))

        // A caller that stored the request id instead of the handle must fail here too.
        val error = runCatching { fake.status(ProviderJobHandle("job-1")) }.exceptionOrNull()

        assertThat((error as TryOnException).error).isEqualTo(TryOnError.UNKNOWN)
    }

    @Test
    fun syncMode_repeatedRequestIdReturnsStoredResult() = runTest {
        val fake = FakeTryOnProvider(FakeBehavior.Succeed(), completion = CompletionMode.SYNC)
        val first = fake.submit(ContractFixtures.request(requestId = "job-1")) as SubmitResult.Completed
        val otherPerson = ContractFixtures.request(requestId = "job-1").copy(person = ContractFixtures.garmentImage)

        val again = fake.submit(otherPerson) as SubmitResult.Completed

        assertThat(again.result).isEqualTo(first.result)
        assertThat(fake.submitCount()).isEqualTo(1)
    }

    @Test
    fun syncMode_failedSubmitIsNotCounted() = runTest {
        val fake = FakeTryOnProvider(FakeBehavior.FailWhileRunning(TryOnError.CONTENT_BLOCKED), CompletionMode.SYNC)

        runCatching { fake.submit(ContractFixtures.request()) }

        assertThat(fake.submitCount()).isEqualTo(0)
    }

    @Test
    fun newInstanceOnSameBackend_seesExistingJobs() = runTest {
        val backend = FakeBackend(FakeBehavior.Succeed(pendingPolls = 0))
        val handle = (FakeTryOnProvider(backend).submit(ContractFixtures.request()) as SubmitResult.Accepted).handle

        assertThat(FakeTryOnProvider(backend).status(handle)).isInstanceOf(ProviderJobState.Succeeded::class.java)
        assertThat(backend.submitCount()).isEqualTo(1)
    }

    @Test
    fun unsupportedCategory_isRejectedBeforeAnyJob() = runTest {
        val fake = FakeTryOnProvider(categories = setOf(GarmentCategory.TOP))

        val error = runCatching {
            fake.submit(ContractFixtures.request(category = GarmentCategory.DRESS))
        }.exceptionOrNull()

        assertThat((error as TryOnException).error).isEqualTo(TryOnError.UNSUPPORTED_CATEGORY)
        assertThat(fake.submitCount()).isEqualTo(0)
    }

    @Test
    fun verifyCredentials_mapsErrors() = runTest {
        assertThat(FakeTryOnProvider(FakeBehavior.FailOnSubmit(TryOnError.TIMEOUT)).verifyCredentials())
            .isEqualTo(CredentialCheck.Unverified(TryOnError.TIMEOUT))
        assertThat(FakeTryOnProvider(FakeBehavior.FailOnSubmit(TryOnError.CONTENT_BLOCKED)).verifyCredentials())
            .isEqualTo(CredentialCheck.Valid)
    }
}
