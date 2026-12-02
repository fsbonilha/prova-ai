package ai.prova.tryon.engine

import ai.prova.tryon.api.CompletionMode
import ai.prova.tryon.api.CredentialCheck
import ai.prova.tryon.api.GarmentCategory
import ai.prova.tryon.api.ImageOutput
import ai.prova.tryon.api.ProviderCapabilities
import ai.prova.tryon.api.ProviderId
import ai.prova.tryon.api.ProviderJobHandle
import ai.prova.tryon.api.ProviderJobState
import ai.prova.tryon.api.SubmitResult
import ai.prova.tryon.api.TryOnError
import ai.prova.tryon.api.TryOnException
import ai.prova.tryon.api.TryOnProvider
import ai.prova.tryon.api.TryOnRequest
import ai.prova.tryon.provider.fake.FakeBackend
import ai.prova.tryon.provider.fake.FakeBehavior
import ai.prova.tryon.provider.fake.FakeTryOnProvider
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Test
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random

@Suppress("TooManyFunctions") // One test per rule.
@OptIn(ExperimentalCoroutinesApi::class) // currentTime: checks backoff timings in virtual time.
class TryOnEngineTest {

    private val result = ImageOutput(PERSON.bytes(), PERSON.mimeType)

    /** No jitter, so virtual time is exact. */
    private val config = EngineConfig(retry = RetryPolicy(jitter = 0.0), random = Random(0))

    private fun harness(primary: TryOnProvider, fallback: TryOnProvider? = null) = EngineHarness(
        providers = listOfNotNull(primary, fallback),
        preferences = TestPreferences(selected = primary.id, fallback = fallback?.id),
        config = config,
    )

    // ---- Success ------------------------------------------------------------------------

    @Test
    fun syncProvider_succeedsWithoutSavingHandle() = runTest {
        val h = harness(fake(PIXELAPI, completion = CompletionMode.SYNC))

        assertThat(h.run()).isEqualTo(EngineResult.Succeeded(PIXELAPI, result, 1.0))
        assertThat(h.saved).isEmpty()
    }

    @Test
    fun pollProvider_savesHandleOnceThenSucceeds() = runTest {
        val provider = fake(PIXELAPI)
        val h = harness(provider)

        assertThat(h.run()).isEqualTo(EngineResult.Succeeded(PIXELAPI, result, 1.0))
        assertThat(h.saved).containsExactly(SavedJob(PIXELAPI, ProviderJobHandle("fake-job-job-1")))
        assertThat(provider.submits).isEqualTo(1)
    }

    @Test
    fun polling_backsOffTwoFourEightThenEight() = runTest {
        val h = harness(fake(PIXELAPI, FakeBehavior.Succeed(pendingPolls = 3)))

        h.run()

        // 4 polls: waits of 2 + 4 + 8 + 8 seconds.
        assertThat(currentTime).isEqualTo(22_000)
    }

    // ---- Fallback rules -----------------------------------------------------------------

    @Test
    fun fallsBack_onUnavailableTimeoutAndRateLimit() {
        for (error in listOf(TryOnError.PROVIDER_UNAVAILABLE, TryOnError.TIMEOUT, TryOnError.RATE_LIMITED)) {
            runTest {
                val primary = fake(PIXELAPI, FakeBehavior.FailOnSubmit(error))
                val fallback = fake(SECOND)

                assertWithMessage("$error").that(harness(primary, fallback).run())
                    .isEqualTo(EngineResult.Succeeded(SECOND, result, 1.0))
                assertWithMessage("$error").that(fallback.submits).isEqualTo(1)
            }
        }
    }

    @Test
    fun neverFallsBackOrRetries_onContentInputAuthOrQuota() {
        val final = listOf(
            TryOnError.CONTENT_BLOCKED,
            TryOnError.INVALID_PERSON_IMAGE,
            TryOnError.INVALID_GARMENT_IMAGE,
            TryOnError.AUTH_FAILED,
            TryOnError.QUOTA_EXCEEDED,
            TryOnError.UNKNOWN,
        )
        for (error in final) {
            runTest {
                val primary = fake(PIXELAPI, FakeBehavior.FailOnSubmit(error))
                val fallback = fake(SECOND)

                assertWithMessage("$error").that(harness(primary, fallback).run())
                    .isEqualTo(EngineResult.Failed(error, PIXELAPI))
                assertWithMessage("$error retried").that(primary.submits).isEqualTo(1)
                assertWithMessage("$error fell back").that(fallback.submits).isEqualTo(0)
            }
        }
    }

    @Test
    fun jobBlockedWhileRunning_doesNotFallBack() = runTest {
        val fallback = fake(SECOND)
        val h = harness(fake(PIXELAPI, FakeBehavior.FailWhileRunning(TryOnError.CONTENT_BLOCKED)), fallback)

        assertThat(h.run()).isEqualTo(EngineResult.Failed(TryOnError.CONTENT_BLOCKED, PIXELAPI))
        assertThat(fallback.submits).isEqualTo(0)
    }

    @Test
    fun noFallbackConfigured_reportsPrimaryError() = runTest {
        val h = harness(fake(PIXELAPI, FakeBehavior.FailOnSubmit(TryOnError.PROVIDER_UNAVAILABLE)))

        assertThat(h.run()).isEqualTo(EngineResult.Failed(TryOnError.PROVIDER_UNAVAILABLE, PIXELAPI))
    }

    @Test
    fun noUsableProvider_failsWithoutCallingAnyone() = runTest {
        val provider = fake(PIXELAPI)
        val h = EngineHarness(listOf(provider), configured = emptySet(), config = config)

        assertThat(h.run()).isEqualTo(EngineResult.Failed(TryOnError.AUTH_FAILED, providerId = null))
        assertThat(provider.submits).isEqualTo(0)
    }

    // ---- Retries ------------------------------------------------------------------------

    @Test
    fun transientSubmitError_isRetriedWithBackoff() = runTest {
        val primary = fake(PIXELAPI, FakeBehavior.FailOnSubmit(TryOnError.RATE_LIMITED))

        harness(primary).run()

        // 3 attempts, waiting 1 s and 2 s between them.
        assertThat(primary.submits).isEqualTo(3)
        assertThat(currentTime).isEqualTo(3_000)
    }

    @Test
    fun submitTimeout_isNotRetriedOnSameProvider() = runTest {
        val primary = fake(PIXELAPI, FakeBehavior.FailOnSubmit(TryOnError.TIMEOUT))

        harness(primary, fake(SECOND)).run()

        assertThat(primary.submits).isEqualTo(1)
    }

    @Test
    fun failedStatusCall_isRetriedAndJobContinues() = runTest {
        val primary = fake(PIXELAPI, FakeBehavior.Succeed(failingStatusCalls = 2, statusCallError = TryOnError.TIMEOUT))
        val fallback = fake(SECOND)

        assertThat(harness(primary, fallback).run()).isEqualTo(EngineResult.Succeeded(PIXELAPI, result, 1.0))
        assertThat(primary.submits).isEqualTo(1)
        assertThat(fallback.submits).isEqualTo(0)
    }

    // ---- Timeout ------------------------------------------------------------------------

    @Test
    fun jobStillPendingAfterTimeout_isCancelledAndFallsBack() = runTest {
        val slow = fake(PIXELAPI, FakeBehavior.Succeed(pendingPolls = 1_000))
        val fallback = fake(SECOND)

        assertThat(harness(slow, fallback).run()).isEqualTo(EngineResult.Succeeded(SECOND, result, 1.0))
        assertThat(slow.cancels).isEqualTo(1)
    }

    @Test
    fun jobStillPendingAfterTimeout_withoutFallback_isTimeout() = runTest {
        val slow = fake(PIXELAPI, FakeBehavior.Succeed(pendingPolls = 1_000))

        assertThat(harness(slow).run()).isEqualTo(EngineResult.Failed(TryOnError.TIMEOUT, PIXELAPI))
        assertThat(currentTime).isEqualTo(90_000)
    }

    // ---- Resume -------------------------------------------------------------------------

    @Test
    fun resume_pollsSavedHandleWithoutSubmittingAgain() = runTest {
        val backend = FakeBackend(FakeBehavior.Succeed(pendingPolls = 1))
        val beforeRestart = FakeTryOnProvider(backend, id = PIXELAPI)
        val handle = (beforeRestart.submit(request()) as SubmitResult.Accepted).handle
        val afterRestart = fake(PIXELAPI, backend = backend)
        val h = harness(afterRestart)

        val outcome = h.run(resumeFrom = SavedJob(PIXELAPI, handle))

        assertThat(outcome).isEqualTo(EngineResult.Succeeded(PIXELAPI, result, 1.0))
        assertThat(afterRestart.submits).isEqualTo(0)
        assertThat(backend.submitCount()).isEqualTo(1)
        assertThat(h.saved).isEmpty()
    }

    @Test
    fun resume_providerRemovedFromBuild_failsWithoutStartingAnotherJob() = runTest {
        val remaining = fake(SECOND)
        val h = harness(remaining)

        val outcome = h.run(resumeFrom = SavedJob(ProviderId("removed"), ProviderJobHandle("x")))

        assertThat(outcome).isEqualTo(EngineResult.Failed(TryOnError.PROVIDER_UNAVAILABLE, ProviderId("removed")))
        assertThat(remaining.submits).isEqualTo(0)
    }

    @Test
    fun resume_onPrimary_jobUnavailable_fallsBack() = runTest {
        val backend = FakeBackend(FakeBehavior.FailWhileRunning(TryOnError.PROVIDER_UNAVAILABLE))
        val handle = submitDirectly(backend, PIXELAPI)
        val fallback = fake(SECOND)
        val h = harness(fake(PIXELAPI, backend = backend), fallback)

        val outcome = h.run(resumeFrom = SavedJob(PIXELAPI, handle))

        assertThat(outcome).isEqualTo(EngineResult.Succeeded(SECOND, result, 1.0))
        assertThat(h.saved.map { it.providerId }).containsExactly(SECOND)
    }

    @Test
    fun resume_onFallback_timesOut_primaryIsNotSubmittedAgain() = runTest {
        val fallbackBackend = FakeBackend(FakeBehavior.Succeed(pendingPolls = 1_000))
        val handle = submitDirectly(fallbackBackend, SECOND)
        val primary = fake(PIXELAPI)
        val h = harness(primary, fake(SECOND, backend = fallbackBackend))

        val outcome = h.run(resumeFrom = SavedJob(SECOND, handle))

        assertThat(outcome).isEqualTo(EngineResult.Failed(TryOnError.TIMEOUT, SECOND))
        assertThat(primary.submits).isEqualTo(0)
    }

    // ---- Status-call failures while a job runs --------------------------------------------

    @Test
    fun manyFailedStatusCalls_keepPolling_neverFallBack() = runTest {
        val primary = fake(PIXELAPI, FakeBehavior.Succeed(failingStatusCalls = 5))
        val fallback = fake(SECOND)

        assertThat(harness(primary, fallback).run()).isEqualTo(EngineResult.Succeeded(PIXELAPI, result, 1.0))
        assertThat(primary.submits).isEqualTo(1)
        assertThat(fallback.submits).isEqualTo(0)
    }

    @Test
    fun offlineWhilePolling_interruptsWithSavedJob() = runTest {
        val offlineOnce = FakeBehavior.Succeed(failingStatusCalls = 1, statusCallError = TryOnError.NETWORK_OFFLINE)
        val primary = fake(PIXELAPI, offlineOnce)
        val fallback = fake(SECOND)

        val outcome = harness(primary, fallback).run()

        val saved = SavedJob(PIXELAPI, ProviderJobHandle("fake-job-job-1"))
        assertThat(outcome).isEqualTo(EngineResult.Interrupted(TryOnError.NETWORK_OFFLINE, saved))
        assertThat(fallback.submits).isEqualTo(0)
        assertThat(primary.cancels).isEqualTo(0)
    }

    @Test
    fun nonRetryableStatusError_endsJobWithoutFallback() = runTest {
        val authFails = FakeBehavior.Succeed(failingStatusCalls = 1, statusCallError = TryOnError.AUTH_FAILED)
        val primary = fake(PIXELAPI, authFails)
        val fallback = fake(SECOND)

        assertThat(harness(primary, fallback).run()).isEqualTo(EngineResult.Failed(TryOnError.AUTH_FAILED, PIXELAPI))
        assertThat(fallback.submits).isEqualTo(0)
    }

    @Test
    fun jobFailedAsUnavailable_fallsBack() = runTest {
        val primary = fake(PIXELAPI, FakeBehavior.FailWhileRunning(TryOnError.PROVIDER_UNAVAILABLE))

        assertThat(harness(primary, fake(SECOND)).run()).isEqualTo(EngineResult.Succeeded(SECOND, result, 1.0))
    }

    @Test
    fun success_doesNotCancel() = runTest {
        val primary = fake(PIXELAPI)

        harness(primary).run()

        assertThat(primary.cancels).isEqualTo(0)
    }

    @Test
    fun concurrencyLimit_isPerProvider() = runTest {
        val a = ScriptedProvider(PIXELAPI) { delay(1_000); SubmitResult.Completed(result) }
        val b = ScriptedProvider(SECOND) { delay(1_000); SubmitResult.Completed(result) }
        val h = EngineHarness(
            listOf(a, b),
            preferences = TestPreferences(selected = PIXELAPI),
            config = config.copy(maxConcurrentJobsPerProvider = 1),
        )

        val onA = async { h.run(request(requestId = "a")) }
        runCurrent() // job "a" is now running on PIXELAPI
        h.preferences.selected = SECOND
        val onB = async { h.run(request(requestId = "b")) }
        val results = listOf(onA, onB).awaitAll()

        // Limit 1 per provider, but different providers run in parallel.
        assertThat(currentTime).isEqualTo(1_000)
        assertThat(results.map { (it as EngineResult.Succeeded).providerId }).containsExactly(PIXELAPI, SECOND)
    }

    // ---- Timeouts and cancellation ----------------------------------------------------------

    @Test
    fun adapterLeakingItsOwnTimeout_isTimeout() = runTest {
        val leaky = ScriptedProvider(PIXELAPI) { withTimeout(1) { delay(10) }; SubmitResult.Completed(result) }

        assertThat(harness(leaky).run()).isEqualTo(EngineResult.Failed(TryOnError.TIMEOUT, PIXELAPI))
    }

    @Test
    fun callersOwnTimeout_propagates_andNeverStartsTheFallback() = runTest {
        val slow = fake(PIXELAPI, FakeBehavior.Succeed(pendingPolls = 1_000))
        val fallback = fake(SECOND)
        val h = harness(slow, fallback)

        val error = runCatching { withTimeout(5_000) { h.run() } }.exceptionOrNull()

        assertThat(error).isInstanceOf(TimeoutCancellationException::class.java)
        assertThat(fallback.submits).isEqualTo(0)
    }

    @Test
    fun callersOwnTimeout_withoutFallback_propagatesInsteadOfBecomingAResult() = runTest {
        val h = harness(fake(PIXELAPI, FakeBehavior.Succeed(pendingPolls = 1_000)))

        // A caller's timeout must not turn into Failed(TIMEOUT): the worker would record the
        // job as failed while it is only being stopped.
        val error = runCatching { withTimeout(5_000) { h.run() } }.exceptionOrNull()

        assertThat(error).isInstanceOf(TimeoutCancellationException::class.java)
    }

    @Test
    fun callerCancelledWhilePrimaryFails_neverStartsTheFallback() = runTest {
        // The primary fails with a fallback error just as the run is cancelled.
        val primary = ScriptedProvider(PIXELAPI) {
            currentCoroutineContext().cancel()
            throw TryOnException(TryOnError.TIMEOUT)
        }
        val fallback = fake(SECOND)
        val h = harness(primary, fallback)

        val run = launch { h.run() }
        run.join()

        assertThat(run.isCancelled).isTrue()
        assertThat(fallback.submits).isEqualTo(0)
    }

    @Test
    fun callerStoppingTheRun_neverCancelsThePaidProviderJob() = runTest {
        val primary = fake(PIXELAPI, FakeBehavior.Succeed(pendingPolls = 1_000))
        val h = harness(primary)

        // e.g. WorkManager stops the worker mid-poll: the job must keep running at the
        // provider so the next run can resume it from the saved handle.
        runCatching { withTimeout(5_000) { h.run() } }

        assertThat(h.saved).isNotEmpty()
        assertThat(primary.cancels).isEqualTo(0)
    }

    @Test
    fun runCancelledWhileCancellingATimedOutJob_endsCancelled_notFailed() = runTest {
        lateinit var run: Job
        var outcome: Result<EngineResult>? = null
        val slow = object : TryOnProvider by fake(PIXELAPI, FakeBehavior.Succeed(pendingPolls = 1_000)) {
            override suspend fun cancel(handle: ProviderJobHandle) {
                run.cancel() // The worker is stopped while we cancel at the polling deadline.
                delay(1)
            }
        }
        val h = harness(slow)

        run = launch { outcome = runCatching { h.run() } }
        run.join()

        // A Failed result here would make the worker record the job as failed.
        assertThat(outcome!!.exceptionOrNull()).isInstanceOf(CancellationException::class.java)
    }

    @Test
    fun cancelLeakingItsOwnTimeout_stillEndsAsTimeout() = runTest {
        val slow = object : TryOnProvider by fake(PIXELAPI, FakeBehavior.Succeed(pendingPolls = 1_000)) {
            override suspend fun cancel(handle: ProviderJobHandle) {
                withTimeout(1) { delay(10) } // An adapter whose cancel times out on its own.
            }
        }

        assertThat(harness(slow).run()).isEqualTo(EngineResult.Failed(TryOnError.TIMEOUT, PIXELAPI))
    }

    @Test
    fun pollSaved_providerNoLongerInBuild_isUnavailable() = runTest {
        val h = harness(fake(SECOND))
        val gone = ProviderId("removed")

        val outcome = h.engine.pollSaved(SavedJob(gone, ProviderJobHandle("x")))

        assertThat(outcome).isEqualTo(EngineResult.Failed(TryOnError.PROVIDER_UNAVAILABLE, gone))
    }

    @Test
    fun pollSaved_pollsWithoutSubmitting() = runTest {
        val backend = FakeBackend(FakeBehavior.Succeed(pendingPolls = 1))
        val handle = submitDirectly(backend, PIXELAPI)
        val provider = fake(PIXELAPI, backend = backend)

        val outcome = harness(provider).engine.pollSaved(SavedJob(PIXELAPI, handle))

        assertThat(outcome).isEqualTo(EngineResult.Succeeded(PIXELAPI, result, 1.0))
        assertThat(provider.submits).isEqualTo(0)
    }

    @Test
    fun results_exposeProviderAndCost() = runTest {
        val succeeded = harness(fake(PIXELAPI, FakeBehavior.Succeed(costUnits = 2.5))).run() as EngineResult.Succeeded
        val failed = harness(fake(SECOND, FakeBehavior.FailOnSubmit(TryOnError.AUTH_FAILED))).run()
            as EngineResult.Failed

        // The worker stores these in the job row (credits used per job, design §8).
        assertThat(succeeded.providerId).isEqualTo(PIXELAPI)
        assertThat(succeeded.costUnits).isEqualTo(2.5)
        assertThat(failed.providerId).isEqualTo(SECOND)
        assertThat(failed.error).isEqualTo(TryOnError.AUTH_FAILED)
    }

    @Test
    fun nonRetryableStatusError_cancelsTheRunningJob() = runTest {
        val primary = fake(PIXELAPI, FakeBehavior.Succeed(failingStatusCalls = 1, statusCallError = TryOnError.UNKNOWN))

        assertThat(harness(primary).run()).isEqualTo(EngineResult.Failed(TryOnError.UNKNOWN, PIXELAPI))
        assertThat(primary.cancels).isEqualTo(1)
    }

    @Test
    fun savingTheHandleFails_cancelsTheJob() = runTest {
        val primary = fake(PIXELAPI)
        val h = harness(primary)

        val outcome = h.engine.run(request(), onAccepted = { error("database full") })

        assertThat(outcome).isEqualTo(EngineResult.Failed(TryOnError.UNKNOWN, PIXELAPI))
        assertThat(primary.cancels).isEqualTo(1)
    }

    @Test
    fun hangingCancel_isAbandonedAfterTenSeconds() = runTest {
        val slow = HangingCancel(fake(PIXELAPI, FakeBehavior.Succeed(pendingPolls = 1_000)))

        assertThat(harness(slow).run()).isEqualTo(EngineResult.Failed(TryOnError.TIMEOUT, PIXELAPI))
        assertThat(currentTime).isEqualTo(100_000) // 90 s polling deadline + 10 s cancel limit.
    }

    /** A provider whose cancel never returns. */
    private class HangingCancel(private val delegate: TryOnProvider) : TryOnProvider by delegate {
        override suspend fun cancel(handle: ProviderJobHandle) = awaitCancellation()
    }

    private suspend fun submitDirectly(backend: FakeBackend, id: ProviderId): ProviderJobHandle =
        (FakeTryOnProvider(backend, id = id).submit(request()) as SubmitResult.Accepted).handle

    // ---- Robustness ---------------------------------------------------------------------

    @Test
    fun unexpectedAdapterException_becomesUnknown() = runTest {
        val broken = ScriptedProvider(PIXELAPI) { error("adapter bug") }

        assertThat(harness(broken).run()).isEqualTo(EngineResult.Failed(TryOnError.UNKNOWN, PIXELAPI))
    }

    @Test
    fun concurrentJobsPerProvider_areLimited() = runTest {
        var inFlight = 0
        var maxInFlight = 0
        val slow = ScriptedProvider(PIXELAPI) {
            inFlight++
            maxInFlight = maxOf(maxInFlight, inFlight)
            delay(1_000)
            inFlight--
            SubmitResult.Completed(result)
        }
        val h = harness(slow)

        (1..5).map { async { h.run(request(requestId = "job-$it")) } }.awaitAll()

        assertThat(maxInFlight).isEqualTo(2)
        assertThat(currentTime).isEqualTo(3_000) // 5 jobs, 2 at a time, 1 s each.
    }

    /** SYNC provider whose submit runs [onSubmit]. */
    private class ScriptedProvider(
        override val id: ProviderId,
        private val onSubmit: suspend () -> SubmitResult,
    ) : TryOnProvider {
        override val displayName = "Scripted"
        override val capabilities = ProviderCapabilities(
            categories = GarmentCategory.entries.toSet(),
            maxGarmentsPerCall = 1,
            completion = CompletionMode.SYNC,
            maxInputBytes = 1,
            maxOutputResolution = 1,
            acceptsWornGarmentPhotos = true,
        )

        override suspend fun verifyCredentials() = CredentialCheck.Valid
        override suspend fun submit(request: TryOnRequest) = onSubmit()
        override suspend fun status(handle: ProviderJobHandle): ProviderJobState = error("SYNC provider")
    }
}
