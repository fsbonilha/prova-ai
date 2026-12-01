package ai.prova.tryon.api

/**
 * A try-on generation backend (design §5.1). Each vendor is an adapter in its own
 * `:tryon:provider-*` module; everything else in the app uses only this interface.
 *
 * Errors are reported in one of two ways, both carrying a [TryOnError]:
 * - [submit] and [status] throw [TryOnException] when a call fails (bad input, auth,
 *   network, rate limit, ...);
 * - [status] returns [ProviderJobState.Failed] when the provider accepted the job but
 *   the job itself failed later.
 */
interface TryOnProvider {
    val id: ProviderId
    val displayName: String
    val capabilities: ProviderCapabilities

    /** Check that the API key works (used in onboarding and settings). */
    suspend fun verifyCredentials(): CredentialCheck

    /** Start a try-on. Sync providers may return a finished result right away. */
    suspend fun submit(request: TryOnRequest): SubmitResult

    /** Fetch the current state of a job started by this provider. */
    suspend fun status(handle: ProviderJobHandle): ProviderJobState

    /** Cancel a running job, if the provider supports it. Default: no-op. */
    suspend fun cancel(handle: ProviderJobHandle) {
        // Most providers can't cancel; the job simply finishes and is ignored.
    }
}
