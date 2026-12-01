package ai.prova.tryon.api.contract

import ai.prova.tryon.api.CompletionMode
import ai.prova.tryon.api.TryOnError

/** Where a failure must surface (design §5.1). */
enum class FailureStage {
    /** [ai.prova.tryon.api.TryOnProvider.submit] throws: the job was never started. */
    SUBMIT,

    /**
     * [ai.prova.tryon.api.TryOnProvider.status] throws: the call failed, the job may still
     * run. Adapters must not retry internally and return `Pending` instead: retries and
     * backoff belong to the engine (`:tryon:engine`).
     */
    STATUS_CALL,

    /** `status` returns `ProviderJobState.Failed`: the accepted job itself failed (final). */
    JOB,
}

/**
 * Backend behaviors every adapter must handle. The adapter's contract test sets up its
 * backend (a fake, or MockWebServer with recorded fixtures) to behave as described.
 *
 * Scenarios at the [FailureStage.SUBMIT] stage about the account or the network
 * (AUTH_FAILED, QUOTA_EXCEEDED, RATE_LIMITED, PROVIDER_UNAVAILABLE, TIMEOUT, OFFLINE)
 * mean *every* request to the backend fails that way, including the credential check.
 * Input scenarios (invalid images, category, content, unexpected response) affect only
 * the try-on submit; the credential check still succeeds.
 */
enum class ContractScenario(
    /** The error the adapter must report, or null for a successful try-on. */
    val expectedError: TryOnError?,
    /** Where that error must surface. */
    val stage: FailureStage? = null,
    /** Only meaningful for providers with this completion mode (null = all). */
    val onlyFor: CompletionMode? = null,
    /**
     * True if whether the backend can produce this depends on the vendor's API, so an
     * adapter may declare it impossible (with a reason). HTTP-level scenarios (401, 429,
     * 503, timeouts, no connection, garbage body) can always be simulated and are never
     * skippable.
     */
    val vendorSpecific: Boolean = false,
) {
    SUCCESS(expectedError = null),

    INVALID_PERSON_IMAGE(TryOnError.INVALID_PERSON_IMAGE, FailureStage.SUBMIT, vendorSpecific = true),
    INVALID_GARMENT_IMAGE(TryOnError.INVALID_GARMENT_IMAGE, FailureStage.SUBMIT, vendorSpecific = true),
    UNSUPPORTED_CATEGORY(TryOnError.UNSUPPORTED_CATEGORY, FailureStage.SUBMIT, vendorSpecific = true),
    CONTENT_BLOCKED(TryOnError.CONTENT_BLOCKED, FailureStage.SUBMIT, vendorSpecific = true),
    AUTH_FAILED(TryOnError.AUTH_FAILED, FailureStage.SUBMIT),
    QUOTA_EXCEEDED(TryOnError.QUOTA_EXCEEDED, FailureStage.SUBMIT, vendorSpecific = true),
    RATE_LIMITED(TryOnError.RATE_LIMITED, FailureStage.SUBMIT),
    PROVIDER_UNAVAILABLE(TryOnError.PROVIDER_UNAVAILABLE, FailureStage.SUBMIT),
    TIMEOUT(TryOnError.TIMEOUT, FailureStage.SUBMIT),
    OFFLINE(TryOnError.NETWORK_OFFLINE, FailureStage.SUBMIT),

    /** The backend answers the submit with something the adapter can't parse. */
    UNEXPECTED_RESPONSE(TryOnError.UNKNOWN, FailureStage.SUBMIT),

    /** The job is accepted, then the provider's safety check blocks the result. */
    CONTENT_BLOCKED_WHILE_RUNNING(
        TryOnError.CONTENT_BLOCKED,
        FailureStage.JOB,
        CompletionMode.POLL,
        vendorSpecific = true,
    ),

    /** The job is accepted; the first status call is rate limited, later ones work. */
    STATUS_CALL_RATE_LIMITED(TryOnError.RATE_LIMITED, FailureStage.STATUS_CALL, CompletionMode.POLL),

    /** The job is accepted; the first status call can't reach the backend, later ones work. */
    STATUS_CALL_OFFLINE(TryOnError.NETWORK_OFFLINE, FailureStage.STATUS_CALL, CompletionMode.POLL),
}
