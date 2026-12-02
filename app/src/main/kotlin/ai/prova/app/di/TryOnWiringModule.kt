package ai.prova.app.di

import ai.prova.core.data.SettingsStore
import ai.prova.core.security.SecretNames
import ai.prova.core.security.SecretStore
import ai.prova.tryon.api.ProviderId
import ai.prova.tryon.engine.ProviderAvailability
import ai.prova.tryon.engine.RoutingPreferences
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Connects the try-on engine to the app's local settings and stored keys. */
@Module
@InstallIn(SingletonComponent::class)
object TryOnWiringModule {
    @Provides
    fun providerAvailability(secrets: SecretStore): ProviderAvailability = KeyedProviderAvailability(secrets)

    @Provides
    fun routingPreferences(settings: SettingsStore): RoutingPreferences = SettingsRoutingPreferences(settings)
}

/** A provider is set up when the user stored its API key; keyless providers always are. */
class KeyedProviderAvailability(private val secrets: SecretStore) : ProviderAvailability {
    override suspend fun isConfigured(id: ProviderId): Boolean =
        id in KEYLESS_PROVIDERS || secrets.get(SecretNames.providerApiKey(id.value)) != null

    private companion object {
        /** The fake provider (debug builds only) needs no key. */
        val KEYLESS_PROVIDERS = setOf(ProviderId("fake"))
    }
}

class SettingsRoutingPreferences(private val settings: SettingsStore) : RoutingPreferences {
    override suspend fun selectedProvider(): ProviderId? = settings.selectedProvider()?.let(::ProviderId)
    override suspend fun fallbackProvider(): ProviderId? = settings.fallbackProvider()?.let(::ProviderId)
}
