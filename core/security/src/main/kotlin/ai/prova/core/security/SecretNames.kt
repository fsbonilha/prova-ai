package ai.prova.core.security

/** Names of entries in the [SecretStore], shared by the app and provider adapters. */
object SecretNames {
    /** The user's API key for a provider, e.g. `provider_api_key.pixelapi`. */
    fun providerApiKey(providerId: String): String = "provider_api_key.$providerId"
}
