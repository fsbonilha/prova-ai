package ai.prova.tryon.engine

import ai.prova.tryon.api.TryOnError

/** Which errors the engine retries or hands to the fallback provider (design §5.2). */
object ErrorPolicy {

    /** "This provider can't do it right now". Only these fall back to another provider. */
    private val FALLBACK_ERRORS = setOf(
        TryOnError.PROVIDER_UNAVAILABLE,
        TryOnError.TIMEOUT,
        TryOnError.RATE_LIMITED,
    )

    /**
     * Status-call errors that don't end a running job: the engine keeps polling until the
     * deadline. NETWORK_OFFLINE interrupts the run instead (see TryOnEngine); other
     * errors (auth, quota, unknown, ...) end it and cancel the job.
     */
    private val STATUS_RETRY_ERRORS = FALLBACK_ERRORS

    /**
     * Submit is retried only when the provider certainly did not start the job (it
     * refused, or we never reached it). A submit TIMEOUT is ambiguous (the job may be
     * running and charged), so it is not retried on the same provider.
     */
    private val SUBMIT_RETRY_ERRORS = setOf(
        TryOnError.PROVIDER_UNAVAILABLE,
        TryOnError.RATE_LIMITED,
        TryOnError.NETWORK_OFFLINE,
    )

    fun shouldFallBack(error: TryOnError): Boolean = error in FALLBACK_ERRORS

    fun shouldRetrySubmit(error: TryOnError): Boolean = error in SUBMIT_RETRY_ERRORS

    fun shouldRetryStatus(error: TryOnError): Boolean = error in STATUS_RETRY_ERRORS
}
