package ai.prova.tryon.engine

import kotlin.math.pow
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Retries for one provider call: exponential backoff with jitter (design §5.2).
 * [maxAttempts] counts the first try.
 */
data class RetryPolicy(
    val maxAttempts: Int = 3,
    val initialDelay: Duration = 1.seconds,
    val maxDelay: Duration = 10.seconds,
    val factor: Double = 2.0,
    /** Each delay is moved randomly by up to this fraction, up or down. */
    val jitter: Double = 0.2,
) {
    init {
        require(maxAttempts >= 1) { "maxAttempts must be at least 1" }
        require(factor >= 1.0) { "factor must be at least 1" }
        require(jitter in 0.0..1.0) { "jitter must be between 0 and 1" }
    }

    /** Delay before retry number [retry] (1 = first retry). */
    fun delayBefore(retry: Int, random: Random): Duration {
        require(retry >= 1) { "retry starts at 1" }
        val base = (initialDelay * factor.pow(retry - 1)).coerceAtMost(maxDelay)
        val spread = 1.0 + jitter * (random.nextDouble() * 2 - 1)
        return base * spread
    }
}

/**
 * Polling for POLL providers: 2 s → 4 s → 8 s, then every 8 s, until [timeout]
 * (about 90 s for PixelAPI) (design §5.2).
 */
data class PollingPolicy(
    val initialInterval: Duration = 2.seconds,
    val maxInterval: Duration = 8.seconds,
    val timeout: Duration = 90.seconds,
) {
    /** Wait before poll number [poll] (1 = first poll after submit). */
    fun intervalBefore(poll: Int): Duration {
        require(poll >= 1) { "poll starts at 1" }
        return (initialInterval * 2.0.pow(poll - 1)).coerceAtMost(maxInterval)
    }
}

/** Tuning for [TryOnEngine]. */
data class EngineConfig(
    val retry: RetryPolicy = RetryPolicy(),
    val polling: PollingPolicy = PollingPolicy(),
    /** Jobs running at the same time on one provider. */
    val maxConcurrentJobsPerProvider: Int = 2,
    /** Source of jitter; tests pass a seeded one. */
    val random: Random = Random.Default,
) {
    init {
        require(maxConcurrentJobsPerProvider >= 1) { "maxConcurrentJobsPerProvider must be at least 1" }
    }
}
