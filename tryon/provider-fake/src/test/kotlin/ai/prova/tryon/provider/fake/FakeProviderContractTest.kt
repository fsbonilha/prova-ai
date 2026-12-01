package ai.prova.tryon.provider.fake

import ai.prova.tryon.api.CompletionMode
import ai.prova.tryon.api.GarmentCategory
import ai.prova.tryon.api.ImageOutput
import ai.prova.tryon.api.TryOnProvider
import ai.prova.tryon.api.contract.ContractFixtures
import ai.prova.tryon.api.contract.ContractScenario
import ai.prova.tryon.api.contract.TryOnProviderContractTest

/**
 * Runs the shared contract against the fake in POLL mode, without OUTERWEAR so the
 * "category outside capabilities" check runs too.
 */
class FakeProviderPollContractTest : FakeProviderContractTestBase(
    CompletionMode.POLL,
    GarmentCategory.entries.toSet() - GarmentCategory.OUTERWEAR,
)

/** Runs the shared contract against the fake in SYNC mode. */
class FakeProviderSyncContractTest : FakeProviderContractTestBase(CompletionMode.SYNC, GarmentCategory.entries.toSet())

abstract class FakeProviderContractTestBase(
    override val completionMode: CompletionMode,
    private val categories: Set<GarmentCategory>,
) : TryOnProviderContractTest() {

    private lateinit var backend: FakeBackend

    /** The fake returns the person image. */
    override val expectedResult =
        ImageOutput(ContractFixtures.personImage.bytes(), ContractFixtures.personImage.mimeType)

    override fun setUpBackend(scenario: ContractScenario) {
        val error = scenario.expectedError
        backend = FakeBackend(
            when (scenario) {
                ContractScenario.SUCCESS -> FakeBehavior.Succeed()
                ContractScenario.CONTENT_BLOCKED_WHILE_RUNNING -> FakeBehavior.FailWhileRunning(checkNotNull(error))
                ContractScenario.STATUS_CALL_RATE_LIMITED, ContractScenario.STATUS_CALL_OFFLINE ->
                    FakeBehavior.Succeed(failingStatusCalls = 1, statusCallError = checkNotNull(error))
                else -> FakeBehavior.FailOnSubmit(checkNotNull(error))
            },
        )
    }

    override fun newProvider(): TryOnProvider = FakeTryOnProvider(backend, completionMode, categories)
}
