package ai.prova.tryon.api.contract

import ai.prova.tryon.api.CompletionMode
import ai.prova.tryon.api.CredentialCheck
import ai.prova.tryon.api.GarmentCategory
import ai.prova.tryon.api.ImageOutput
import ai.prova.tryon.api.ProviderJobHandle
import ai.prova.tryon.api.SubmitResult
import ai.prova.tryon.api.TryOnError
import ai.prova.tryon.api.TryOnException
import ai.prova.tryon.api.TryOnProvider
import ai.prova.tryon.api.TryOnRequest
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.test.runTest
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Shared contract every [TryOnProvider] adapter must pass (design §5.4).
 *
 * Subclass it in the adapter's unit tests. Tests must never hit the network: back the
 * provider with a fake or with MockWebServer serving recorded fixtures.
 *
 * Each test calls [setUpBackend] once, then [newProvider] one or more times. Two
 * providers from [newProvider] must share the backend but no in-memory state, like the
 * adapter before and after an app restart.
 */
@Suppress("TooManyFunctions") // One test per scenario keeps failures easy to read.
abstract class TryOnProviderContractTest {

    /** How the adapter completes jobs; must match its declared capabilities. */
    protected abstract val completionMode: CompletionMode

    /** The image the backend returns in [ContractScenario.SUCCESS]. */
    protected abstract val expectedResult: ImageOutput

    /** Makes the backend behave as [scenario] describes. */
    protected abstract fun setUpBackend(scenario: ContractScenario)

    /** A new adapter instance talking to the backend set up by [setUpBackend]. */
    protected abstract fun newProvider(): TryOnProvider

    /**
     * Called after a successful try-on: check what the backend received (e.g. with
     * MockWebServer.takeRequest): the person and garment in the right fields, the
     * category, and [TryOnRequest.requestId] as the idempotency key if the vendor has one.
     */
    protected open fun assertBackendReceived(request: TryOnRequest) {
        // Default: nothing to check (the fake has no wire format).
    }

    /** The API key the adapter uses in tests; must never appear in error messages. */
    protected open val testApiKey: String? = null

    /**
     * Scenarios the vendor's API can't produce (per its docs), mapped to the reason. Only
     * [ContractScenario.vendorSpecific] scenarios may be listed, each with a non-blank
     * reason; [skippedScenariosAreVendorSpecificWithReason] enforces this.
     */
    protected open val scenariosNotProducedByBackend: Map<ContractScenario, String> = emptyMap()

    /** Runs a test body. Override if the adapter does real I/O that virtual time breaks. */
    protected open fun runContract(block: suspend () -> Unit) = runTest { block() }

    // ---- Identity and capabilities ------------------------------------------------------

    @Test
    fun declaresIdentityAndSaneCapabilities() {
        setUpBackend(ContractScenario.SUCCESS)
        val provider = newProvider()
        val caps = provider.capabilities

        assertThat(provider.id.value).isNotEmpty()
        assertThat(provider.displayName).isNotEmpty()
        assertThat(caps.categories).isNotEmpty()
        assertThat(caps.maxGarmentsPerCall).isAtLeast(1)
        assertThat(caps.maxInputBytes).isGreaterThan(0L)
        assertThat(caps.maxOutputResolution).isGreaterThan(0)
        assertThat(caps.completion).isEqualTo(completionMode)
    }

    @Test
    fun skippedScenariosAreVendorSpecificWithReason() {
        for ((scenario, reason) in scenariosNotProducedByBackend) {
            assertWithMessage("$scenario can always be simulated and must not be skipped")
                .that(scenario.vendorSpecific).isTrue()
            assertWithMessage("reason for skipping $scenario").that(reason.isNotBlank()).isTrue()
        }
    }

    // ---- Success ------------------------------------------------------------------------

    @Test
    fun successReturnsBackendImageInDeclaredMode() = runContract {
        setUpBackend(ContractScenario.SUCCESS)
        val request = ContractFixtures.request()

        val outcome = runToCompletion(newProvider(), request)

        assertThat(outcome).isInstanceOf(ContractOutcome.Success::class.java)
        val success = outcome as ContractOutcome.Success
        assertThat(success.result).isEqualTo(expectedResult)
        success.costUnits?.let { assertThat(it).isAtLeast(0.0) }
        when (completionMode) {
            CompletionMode.SYNC -> assertWithMessage("SYNC providers complete in submit").that(success.handle).isNull()
            CompletionMode.POLL -> assertWithMessage("POLL providers return a handle").that(success.handle).isNotNull()
        }
        assertBackendReceived(request)
    }

    @Test
    fun pollJobResumesInNewAdapterInstance() = runContract {
        assumeTrue(completionMode == CompletionMode.POLL)
        setUpBackend(ContractScenario.SUCCESS)
        val accepted = newProvider().submit(ContractFixtures.request()) as SubmitResult.Accepted

        // After a restart only the handle's string, saved in Room, is left.
        val outcome = pollUntilDone(newProvider(), ProviderJobHandle(accepted.handle.value))

        assertThat(outcome).isInstanceOf(ContractOutcome.Success::class.java)
        assertThat((outcome as ContractOutcome.Success).result).isEqualTo(expectedResult)
    }

    // ---- Errors -------------------------------------------------------------------------

    @Test
    fun invalidPersonImage() = assertFailure(ContractScenario.INVALID_PERSON_IMAGE)

    @Test
    fun invalidGarmentImage() = assertFailure(ContractScenario.INVALID_GARMENT_IMAGE)

    @Test
    fun unsupportedCategory() = assertFailure(ContractScenario.UNSUPPORTED_CATEGORY)

    @Test
    fun contentBlocked() = assertFailure(ContractScenario.CONTENT_BLOCKED)

    @Test
    fun contentBlockedWhileRunning() = assertFailure(ContractScenario.CONTENT_BLOCKED_WHILE_RUNNING)

    @Test
    fun authFailed() = assertFailure(ContractScenario.AUTH_FAILED)

    @Test
    fun quotaExceeded() = assertFailure(ContractScenario.QUOTA_EXCEEDED)

    @Test
    fun rateLimited() = assertFailure(ContractScenario.RATE_LIMITED)

    @Test
    fun providerUnavailable() = assertFailure(ContractScenario.PROVIDER_UNAVAILABLE)

    @Test
    fun timeout() = assertFailure(ContractScenario.TIMEOUT)

    @Test
    fun offline() = assertFailure(ContractScenario.OFFLINE)

    @Test
    fun unexpectedResponse() = assertFailure(ContractScenario.UNEXPECTED_RESPONSE)

    @Test
    fun statusCallRateLimitedIsThrownAndJobContinues() =
        assertStatusCallFailsThenRecovers(ContractScenario.STATUS_CALL_RATE_LIMITED)

    @Test
    fun statusCallOfflineIsThrownAndJobContinues() =
        assertStatusCallFailsThenRecovers(ContractScenario.STATUS_CALL_OFFLINE)

    @Test
    fun categoryOutsideCapabilitiesIsRejectedAtSubmit() = runContract {
        setUpBackend(ContractScenario.SUCCESS)
        val provider = newProvider()
        val unsupported = GarmentCategory.entries.firstOrNull { it !in provider.capabilities.categories }
        assumeTrue("provider supports every category", unsupported != null)

        val outcome = runToCompletion(provider, ContractFixtures.request(category = checkNotNull(unsupported)))

        assertThat(outcome).isInstanceOf(ContractOutcome.Failure::class.java)
        val failure = outcome as ContractOutcome.Failure
        assertThat(failure.error).isEqualTo(TryOnError.UNSUPPORTED_CATEGORY)
        assertThat(failure.stage).isEqualTo(FailureStage.SUBMIT)
    }

    // ---- Credentials --------------------------------------------------------------------

    @Test
    fun verifyCredentialsValidKey() = assertCredentials(ContractScenario.SUCCESS, CredentialCheck.Valid)

    @Test
    fun verifyCredentialsRejectedKey() = assertCredentials(ContractScenario.AUTH_FAILED, CredentialCheck.Invalid)

    @Test
    fun verifyCredentialsCannotCheckWhenOffline() = assertCredentials(
        ContractScenario.OFFLINE,
        CredentialCheck.Unverified(TryOnError.NETWORK_OFFLINE),
    )

    @Test
    fun verifyCredentialsCannotCheckOnTimeout() =
        assertCredentials(ContractScenario.TIMEOUT, CredentialCheck.Unverified(TryOnError.TIMEOUT))

    @Test
    fun verifyCredentialsCannotCheckWhenProviderDown() = assertCredentials(
        ContractScenario.PROVIDER_UNAVAILABLE,
        CredentialCheck.Unverified(TryOnError.PROVIDER_UNAVAILABLE),
    )

    @Test
    fun verifyCredentialsCannotCheckWhenRateLimited() = assertCredentials(
        ContractScenario.RATE_LIMITED,
        CredentialCheck.Unverified(TryOnError.RATE_LIMITED),
    )

    @Test
    fun verifyCredentialsIgnoresImageProblems() =
        assertCredentials(ContractScenario.INVALID_PERSON_IMAGE, CredentialCheck.Valid)

    // ---- Helpers ------------------------------------------------------------------------

    private fun assumeApplies(scenario: ContractScenario) {
        assumeTrue("only for ${scenario.onlyFor}", scenario.onlyFor == null || scenario.onlyFor == completionMode)
        // Listing a non-vendor-specific scenario fails skippedScenariosAreVendorSpecificWithReason.
        assumeTrue("backend can't produce $scenario", scenario !in scenariosNotProducedByBackend)
    }

    private fun assertFailure(scenario: ContractScenario) = runContract {
        assumeApplies(scenario)
        setUpBackend(scenario)

        val outcome = runToCompletion(newProvider(), ContractFixtures.request())

        assertThat(outcome).isInstanceOf(ContractOutcome.Failure::class.java)
        val failure = outcome as ContractOutcome.Failure
        assertThat(failure.error).isEqualTo(scenario.expectedError)
        assertWithMessage("stage of $scenario").that(failure.stage).isEqualTo(scenario.stage)
        assertNoSecretIn(failure.thrown)
    }

    private fun assertStatusCallFailsThenRecovers(scenario: ContractScenario) = runContract {
        assumeApplies(scenario)
        setUpBackend(scenario)
        val provider = newProvider()
        val accepted = provider.submit(ContractFixtures.request()) as SubmitResult.Accepted

        val error = try {
            provider.status(accepted.handle)
            null
        } catch (e: TryOnException) {
            assertNoSecretIn(e)
            e.error
        }
        assertWithMessage("a failed status call must throw, not return Failed").that(error)
            .isEqualTo(scenario.expectedError)

        val outcome = pollUntilDone(provider, accepted.handle)
        assertThat(outcome).isInstanceOf(ContractOutcome.Success::class.java)
        assertThat((outcome as ContractOutcome.Success).result).isEqualTo(expectedResult)
    }

    private fun assertCredentials(scenario: ContractScenario, expected: CredentialCheck) = runContract {
        assumeApplies(scenario)
        setUpBackend(scenario)
        assertThat(newProvider().verifyCredentials()).isEqualTo(expected)
    }

    /** The key must not appear anywhere a logged exception would print: message, toString, causes. */
    private fun assertNoSecretIn(thrown: Throwable?) {
        val key = testApiKey ?: return
        for (e in generateSequence(thrown) { it.cause }) {
            assertThat(e.toString()).doesNotContain(key)
            e.message?.let { assertThat(it).doesNotContain(key) }
        }
    }
}
