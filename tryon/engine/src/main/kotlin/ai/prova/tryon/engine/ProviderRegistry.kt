package ai.prova.tryon.engine

import ai.prova.tryon.api.ProviderId
import ai.prova.tryon.api.TryOnProvider
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Tells whether the user has set up a provider (for example: an API key is stored).
 * Implemented on top of the SecretStore; providers that need no key return true.
 */
fun interface ProviderAvailability {
    suspend fun isConfigured(id: ProviderId): Boolean
}

/**
 * All provider adapters in this build, registered with Hilt multibindings (design §5.2).
 * An adapter is usable only if it is in the build **and** the user has set it up.
 */
@Singleton
class ProviderRegistry @Inject constructor(
    providers: Set<@JvmSuppressWildcards TryOnProvider>,
    private val availability: ProviderAvailability,
) {
    private val byId: Map<ProviderId, TryOnProvider> = providers.associateBy { it.id }

    init {
        require(byId.size == providers.size) { "Two providers share an id: ${providers.map { it.id }}" }
    }

    /** Every adapter in the build, set up or not (for Settings). */
    val all: List<TryOnProvider> get() = byId.values.sortedBy { it.id.value }

    fun find(id: ProviderId): TryOnProvider? = byId[id]

    /** Adapters in the build that the user has set up. */
    suspend fun usable(): List<TryOnProvider> = all.filter { availability.isConfigured(it.id) }
}
