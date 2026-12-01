package ai.prova.tryon.engine

import ai.prova.tryon.api.TryOnError
import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds

class PoliciesTest {

    @Test
    fun fallback_onlyOnUnavailableTimeoutAndRateLimit() {
        val fallsBack = TryOnError.entries.filter(ErrorPolicy::shouldFallBack)

        assertThat(fallsBack).containsExactly(
            TryOnError.PROVIDER_UNAVAILABLE,
            TryOnError.TIMEOUT,
            TryOnError.RATE_LIMITED,
        )
    }

    @Test
    fun neverRetriedOrFallenBack_contentInputAndAuth() {
        val final = listOf(
            TryOnError.CONTENT_BLOCKED,
            TryOnError.INVALID_PERSON_IMAGE,
            TryOnError.INVALID_GARMENT_IMAGE,
            TryOnError.AUTH_FAILED,
        )
        for (error in final) {
            assertThat(ErrorPolicy.shouldFallBack(error)).isFalse()
            assertThat(ErrorPolicy.shouldRetrySubmit(error)).isFalse()
            assertThat(ErrorPolicy.shouldRetryStatus(error)).isFalse()
        }
    }

    @Test
    fun submitTimeout_isNotRetried_butStatusTimeoutIs() {
        // A timed-out submit may have started (and charged) a job.
        assertThat(ErrorPolicy.shouldRetrySubmit(TryOnError.TIMEOUT)).isFalse()
        assertThat(ErrorPolicy.shouldRetryStatus(TryOnError.TIMEOUT)).isTrue()
        assertThat(ErrorPolicy.shouldRetrySubmit(TryOnError.NETWORK_OFFLINE)).isTrue()
        // Offline while polling interrupts the run (resume later) instead of polling through.
        assertThat(ErrorPolicy.shouldRetryStatus(TryOnError.NETWORK_OFFLINE)).isFalse()
    }

    @Test
    fun retryDelays_growExponentiallyUpToCap() {
        val policy = RetryPolicy(initialDelay = 1.seconds, maxDelay = 10.seconds, factor = 2.0, jitter = 0.0)

        val delays = (1..5).map { policy.delayBefore(it, Random(0)) }

        assertThat(delays).containsExactly(1.seconds, 2.seconds, 4.seconds, 8.seconds, 10.seconds).inOrder()
    }

    @Test
    fun retryJitter_staysWithinBounds() {
        val policy = RetryPolicy(initialDelay = 10.seconds, maxDelay = 10.seconds, jitter = 0.2)
        val random = Random(42)

        val delays = List(500) { policy.delayBefore(1, random) }

        assertThat(delays.min()).isAtLeast(8.seconds)
        assertThat(delays.max()).isAtMost(12.seconds)
        assertThat(delays.distinct().size).isGreaterThan(1)
    }

    @Test
    fun defaults_matchDesign() {
        // Design §5.2: retries with exponential backoff and jitter; polling 2 s → 4 s → 8 s, ~90 s cap.
        val retry = RetryPolicy()
        assertThat(retry.maxAttempts).isEqualTo(3)
        assertThat(retry.initialDelay).isEqualTo(1.seconds)
        assertThat(retry.maxDelay).isEqualTo(10.seconds)
        assertThat(retry.factor).isEqualTo(2.0)
        assertThat(retry.jitter).isEqualTo(0.2)

        val polling = PollingPolicy()
        assertThat(polling.initialInterval).isEqualTo(2.seconds)
        assertThat(polling.maxInterval).isEqualTo(8.seconds)
        assertThat(polling.timeout).isEqualTo(90.seconds)
    }

    @Test
    fun retryPolicy_acceptsLimits_rejectsOutOfRange() {
        // Edges are valid: one attempt (no retry), no growth, no jitter, full jitter.
        RetryPolicy(maxAttempts = 1, factor = 1.0, jitter = 0.0)
        RetryPolicy(jitter = 1.0)

        assertThrows(IllegalArgumentException::class.java) { RetryPolicy(maxAttempts = 0) }
        assertThrows(IllegalArgumentException::class.java) { RetryPolicy(factor = 0.99) }
        assertThrows(IllegalArgumentException::class.java) { RetryPolicy(jitter = -0.01) }
        assertThrows(IllegalArgumentException::class.java) { RetryPolicy(jitter = 1.01) }
    }

    @Test
    fun retryJitter_isExactForAGivenRandomValue() {
        val policy = RetryPolicy(initialDelay = 10.seconds, maxDelay = 10.seconds, jitter = 0.2)

        // nextDouble 0.75 → spread 1 + 0.2 × (0.75 × 2 − 1) = 1.1; 0.25 → 0.9.
        assertThat(policy.delayBefore(1, fixedRandom(0.75))).isEqualTo(11.seconds)
        assertThat(policy.delayBefore(1, fixedRandom(0.25))).isEqualTo(9.seconds)
    }

    private fun fixedRandom(value: Double) = object : Random() {
        override fun nextBits(bitCount: Int): Int = error("not used")
        override fun nextDouble(): Double = value
    }

    @Test
    fun pollingIntervals_twoFourEightThenEight() {
        val policy = PollingPolicy()

        assertThat((1..5).map(policy::intervalBefore))
            .containsExactly(2.seconds, 4.seconds, 8.seconds, 8.seconds, 8.seconds).inOrder()
    }
}
