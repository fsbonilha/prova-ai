package ai.prova.tryon.engine

import ai.prova.tryon.api.CompletionMode
import ai.prova.tryon.api.GarmentCategory
import ai.prova.tryon.api.GarmentInput
import ai.prova.tryon.api.ImageInput
import ai.prova.tryon.api.ProviderId
import ai.prova.tryon.api.ProviderJobHandle
import ai.prova.tryon.api.ProviderJobState
import ai.prova.tryon.api.SubmitResult
import ai.prova.tryon.api.TryOnProvider
import ai.prova.tryon.api.TryOnRequest
import ai.prova.tryon.provider.fake.FakeBackend
import ai.prova.tryon.provider.fake.FakeBehavior
import ai.prova.tryon.provider.fake.FakeTryOnProvider

val PIXELAPI = ProviderId("pixelapi")
val SECOND = ProviderId("second")
val THIRD = ProviderId("third")

val PERSON = ImageInput(byteArrayOf(1, 2, 3), "image/jpeg")
private val GARMENT = ImageInput(byteArrayOf(4, 5, 6), "image/jpeg")

fun request(
    category: GarmentCategory = GarmentCategory.TOP,
    garments: Int = 1,
    requestId: String = "job-1",
): TryOnRequest = TryOnRequest(requestId, PERSON, List(garments) { GarmentInput(GARMENT, category) })

fun fake(
    id: ProviderId,
    behavior: FakeBehavior = FakeBehavior.Succeed(),
    completion: CompletionMode = CompletionMode.POLL,
    categories: Set<GarmentCategory> = GarmentCategory.entries.toSet(),
    backend: FakeBackend = FakeBackend(behavior),
): CountingProvider = CountingProvider(FakeTryOnProvider(backend, completion, categories, id))

class TestPreferences(
    var selected: ProviderId? = null,
    var fallback: ProviderId? = null,
) : RoutingPreferences {
    override suspend fun selectedProvider() = selected
    override suspend fun fallbackProvider() = fallback
}

/**
 * Every provider in [configured] has a key. A named class rather than a SAM lambda:
 * Android Lint's ExperimentalDetector (AGP 9.5.3) crashes on lambdas for suspend fun
 * interfaces.
 */
class SetAvailability(private val configured: Set<ProviderId>) : ProviderAvailability {
    override suspend fun isConfigured(id: ProviderId): Boolean = id in configured
}

fun availability(configured: Set<ProviderId>): ProviderAvailability = SetAvailability(configured)

/** Wraps a provider and counts calls, so tests can prove what was (not) sent. */
class CountingProvider(private val delegate: TryOnProvider) : TryOnProvider by delegate {
    var submits = 0
        private set
    var statusCalls = 0
        private set
    var cancels = 0
        private set

    override suspend fun submit(request: TryOnRequest): SubmitResult {
        submits++
        return delegate.submit(request)
    }

    override suspend fun status(handle: ProviderJobHandle): ProviderJobState {
        statusCalls++
        return delegate.status(handle)
    }

    override suspend fun cancel(handle: ProviderJobHandle) {
        cancels++
        delegate.cancel(handle)
    }
}

class EngineHarness(
    providers: List<TryOnProvider>,
    configured: Set<ProviderId> = providers.map { it.id }.toSet(),
    val preferences: TestPreferences = TestPreferences(),
    config: EngineConfig = EngineConfig(),
) {
    val registry = ProviderRegistry(providers.toSet(), SetAvailability(configured))
    val router = ProviderRouter(registry, preferences)
    val engine = TryOnEngine(router, registry, config)
    val saved = mutableListOf<SavedJob>()

    suspend fun run(request: TryOnRequest = request(), resumeFrom: SavedJob? = null): EngineResult =
        engine.run(request, onAccepted = { saved += it }, resumeFrom = resumeFrom)
}
