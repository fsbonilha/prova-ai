package ai.prova.tryon.engine

import ai.prova.tryon.api.TryOnError
import com.google.common.truth.Truth.assertThat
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
    fun pollingIntervals_twoFourEightThenEight() {
        val policy = PollingPolicy()

        assertThat((1..5).map(policy::intervalBefore))
            .containsExactly(2.seconds, 4.seconds, 8.seconds, 8.seconds, 8.seconds).inOrder()
    }
}
