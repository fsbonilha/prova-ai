package ai.prova.tryon.engine

import ai.prova.tryon.api.ProviderId
import ai.prova.tryon.api.TryOnError
import ai.prova.tryon.api.TryOnProvider
import ai.prova.tryon.api.TryOnRequest
import javax.inject.Inject

/** The user's provider choices, stored locally (no remote config in v1). */
interface RoutingPreferences {
    /** The provider the user picked, or null if they never changed it. */
    suspend fun selectedProvider(): ProviderId?

    /** Optional second provider to try when the first is unavailable. */
    suspend fun fallbackProvider(): ProviderId?
}

/** Which providers to use for one job, in order. */
sealed interface Route {
    data class Ready(val primary: TryOnProvider, val fallback: TryOnProvider?) : Route

    /** No provider can run this job. [error] says why (shown to the user). */
    data class Unavailable(val error: TryOnError) : Route
}

/**
 * Picks the provider for each job (design §5.2):
 * 1. Filter usable providers by capability (category, number of garments).
 * 2. Use the user's selected provider, PixelAPI by default.
 * 3. Add the user's fallback provider, if one is set up and can handle the job.
 *
 * It never picks a provider the user did not choose as selected or fallback, because
 * each provider spends the user's own credits.
 */
class ProviderRouter @Inject constructor(
    private val registry: ProviderRegistry,
    private val preferences: RoutingPreferences,
) {
    suspend fun route(request: TryOnRequest): Route {
        val usable = registry.usable()
        val capable = usable.filter { it.capabilities.supports(request) }

        val selectedId = preferences.selectedProvider() ?: DEFAULT_PROVIDER
        val fallbackId = preferences.fallbackProvider()?.takeIf { it != selectedId }

        val selected = capable.firstOrNull { it.id == selectedId }
        val fallback = fallbackId?.let { id -> capable.firstOrNull { it.id == id } }

        return when {
            selected != null -> Route.Ready(selected, fallback)
            // The selected provider can't run this job, but the user's fallback can.
            fallback != null -> Route.Ready(fallback, fallback = null)
            else -> Route.Unavailable(whyUnavailable(usable, selectedId, fallbackId))
        }
    }

    private fun whyUnavailable(
        usable: List<TryOnProvider>,
        selectedId: ProviderId,
        fallbackId: ProviderId?,
    ): TryOnError {
        val chosen = listOfNotNull(selectedId, fallbackId)
        return when {
            // Set up but can't handle the request: the garment category/count is the problem.
            usable.firstOrNull { it.id in chosen } != null -> TryOnError.UNSUPPORTED_CATEGORY
            // In the build but not set up: there is no working key.
            chosen.firstOrNull { registry.find(it) != null } != null -> TryOnError.AUTH_FAILED
            // Not in this build at all (e.g. a stale stored choice).
            else -> TryOnError.PROVIDER_UNAVAILABLE
        }
    }

    companion object {
        /** Design §5.2: PixelAPI is the default provider. */
        val DEFAULT_PROVIDER = ProviderId("pixelapi")
    }
}
