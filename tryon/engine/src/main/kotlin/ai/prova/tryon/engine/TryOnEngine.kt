package ai.prova.tryon.engine

import ai.prova.tryon.api.ImageOutput
import ai.prova.tryon.api.ProviderId
import ai.prova.tryon.api.ProviderJobHandle
import ai.prova.tryon.api.ProviderJobState
import ai.prova.tryon.api.SubmitResult
import ai.prova.tryon.api.TryOnError
import ai.prova.tryon.api.TryOnException
import ai.prova.tryon.api.TryOnProvider
import ai.prova.tryon.api.TryOnRequest
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.milliseconds

/** End result of one engine run. */
sealed interface EngineResult {
    data class Succeeded(
        val providerId: ProviderId,
        val result: ImageOutput,
        val costUnits: Double?,
    ) : EngineResult

    /**
     * The try-on failed and no job of ours is still running at a provider (a job still
     * pending at the polling deadline was cancelled, best effort). Running it again means
     * a new submit. [providerId] is null when no provider could take the job.
     */
    data class Failed(val error: TryOnError, val providerId: ProviderId?) : EngineResult

    /**
     * Contact with an accepted job was lost (the device went offline while polling).
     * The job may still be running and charged: do **not** submit again; run the engine
     * later with `resumeFrom = job`.
     */
    data class Interrupted(val error: TryOnError, val job: SavedJob) : EngineResult
}

/** A job a provider already accepted, saved so polling can resume after a restart. */
data class SavedJob(val providerId: ProviderId, val handle: ProviderJobHandle)

/**
 * Runs one try-on through the router: submit (or resume), poll, retry, fall back
 * (design §5.2).
 *
 * The engine stores nothing itself. It calls `onAccepted` each time a provider accepts
 * the job; the caller must **replace** its saved job with the new one (after a fallback
 * there is a new provider and handle) and pass it back as `resumeFrom` after a restart,
 * so the job is polled instead of submitted and paid for again.
 */
// One cohesive state machine (submit, poll, retry, fall back); splitting it would scatter
// the double-charge rules across classes.
@Suppress("TooManyFunctions")
@Singleton
class TryOnEngine @Inject constructor(
    private val router: ProviderRouter,
    private val registry: ProviderRegistry,
    private val config: EngineConfig,
) {
    private val permits = ConcurrentHashMap<ProviderId, Semaphore>()

    /**
     * Polls a job a provider already accepted, when its inputs are no longer available
     * (e.g. the user deleted the photo meanwhile). Without inputs it can't fall back, but
     * the job, already paid for, still finishes or is cancelled instead of being dropped.
     */
    suspend fun pollSaved(job: SavedJob): EngineResult {
        val provider = registry.find(job.providerId)
            ?: return EngineResult.Failed(TryOnError.PROVIDER_UNAVAILABLE, job.providerId)
        return attempt(provider, request = null, onAccepted = {}, existingHandle = job.handle)
    }

    suspend fun run(
        request: TryOnRequest,
        onAccepted: suspend (SavedJob) -> Unit,
        resumeFrom: SavedJob? = null,
    ): EngineResult {
        val route = router.route(request)
        if (resumeFrom != null) return resume(request, resumeFrom, route, onAccepted)

        return when (route) {
            is Route.Unavailable -> EngineResult.Failed(route.error, providerId = null)
            is Route.Ready -> {
                val first = attempt(route.primary, request, onAccepted, existingHandle = null)
                fallBackIfAllowed(first, route.fallback, request, onAccepted)
            }
        }
    }

    private suspend fun resume(
        request: TryOnRequest,
        saved: SavedJob,
        route: Route,
        onAccepted: suspend (SavedJob) -> Unit,
    ): EngineResult {
        val provider = registry.find(saved.providerId)
            // The adapter is no longer in the build. Its job may have been charged, so
            // don't start another one elsewhere.
            ?: return EngineResult.Failed(TryOnError.PROVIDER_UNAVAILABLE, saved.providerId)
        val first = attempt(provider, request, onAccepted, existingHandle = saved.handle)
        // Fall back only from the primary: a job resumed on the fallback (or on a provider
        // no longer selected) has used up its one fallback.
        val fallback = (route as? Route.Ready)?.takeIf { it.primary.id == saved.providerId }?.fallback
        return fallBackIfAllowed(first, fallback, request, onAccepted)
    }

    private suspend fun fallBackIfAllowed(
        first: EngineResult,
        fallback: TryOnProvider?,
        request: TryOnRequest,
        onAccepted: suspend (SavedJob) -> Unit,
    ): EngineResult =
        if (first is EngineResult.Failed && fallback != null && ErrorPolicy.shouldFallBack(first.error)) {
            // Never start a paid job on a run that is being cancelled.
            currentCoroutineContext().ensureActive()
            attempt(fallback, request, onAccepted, existingHandle = null)
        } else {
            first
        }

    // Adapter bugs must end the job (as UNKNOWN), not crash the worker. The exception is
    // not logged: adapter messages may contain response bodies or keys (CLAUDE.md).
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private suspend fun attempt(
        provider: TryOnProvider,
        request: TryOnRequest?,
        onAccepted: suspend (SavedJob) -> Unit,
        existingHandle: ProviderJobHandle?,
    ): EngineResult = permitsFor(provider.id).withPermit {
        // Set as soon as the provider holds a job of ours, so every failure path below can
        // cancel it: `Failed` promises that nothing of ours is still running.
        var accepted: ProviderJobHandle? = existingHandle
        try {
            val handle = accepted ?: when (val submitted = submit(provider, checkNotNull(request))) {
                is SubmitResult.Completed ->
                    return@withPermit EngineResult.Succeeded(provider.id, submitted.result, submitted.costUnits)
                is SubmitResult.Accepted -> submitted.handle.also {
                    accepted = it
                    onAccepted(SavedJob(provider.id, it))
                }
            }
            poll(provider, handle)
        } catch (e: TimeoutCancellationException) {
            // Our caller's own timeout: we are being cancelled, so propagate it.
            currentCoroutineContext().ensureActive()
            // Otherwise an adapter's withTimeout leaked out: a timeout, not a cancelled worker.
            failAndCancel(provider, accepted, TryOnError.TIMEOUT)
        } catch (e: CancellationException) {
            throw e
        } catch (e: TryOnException) {
            failAndCancel(provider, accepted, e.error)
        } catch (e: Exception) {
            failAndCancel(provider, accepted, TryOnError.UNKNOWN)
        }
    }

    /** Ends an attempt that failed by an exception, cancelling the provider's job if it has one. */
    private suspend fun failAndCancel(
        provider: TryOnProvider,
        handle: ProviderJobHandle?,
        error: TryOnError,
    ): EngineResult.Failed {
        handle?.let { cancelQuietly(provider, it) }
        return EngineResult.Failed(error, provider.id)
    }

    private suspend fun submit(provider: TryOnProvider, request: TryOnRequest): SubmitResult {
        var retry = 0
        while (true) {
            try {
                return provider.submit(request)
            } catch (e: TryOnException) {
                retry++
                if (!ErrorPolicy.shouldRetrySubmit(e.error) || retry >= config.retry.maxAttempts) throw e
                delay(config.retry.delayBefore(retry, config.random))
            }
        }
    }

    /**
     * Polls until the job finishes or the deadline passes. A failed status call doesn't
     * end the job (it may still be running and charged): transient errors are polled
     * through, going offline interrupts the run, other errors end it.
     */
    private suspend fun poll(provider: TryOnProvider, handle: ProviderJobHandle): EngineResult {
        val polling = config.polling
        val outcome = withTimeoutOrNull(polling.timeout) {
            var poll = 1
            var result: EngineResult? = null
            while (result == null) {
                delay(polling.intervalBefore(poll++))
                result = pollOnce(provider, handle)
            }
            result
        }
        return outcome ?: run {
            cancelQuietly(provider, handle)
            EngineResult.Failed(TryOnError.TIMEOUT, provider.id)
        }
    }

    /** One status call; null while the job is (or may be) still running. */
    private suspend fun pollOnce(provider: TryOnProvider, handle: ProviderJobHandle): EngineResult? =
        try {
            when (val state = provider.status(handle)) {
                ProviderJobState.Pending -> null
                is ProviderJobState.Succeeded -> EngineResult.Succeeded(provider.id, state.result, state.costUnits)
                is ProviderJobState.Failed -> EngineResult.Failed(state.error, provider.id)
            }
        } catch (e: TryOnException) {
            when {
                e.error == TryOnError.NETWORK_OFFLINE ->
                    EngineResult.Interrupted(e.error, SavedJob(provider.id, handle))
                ErrorPolicy.shouldRetryStatus(e.error) -> null
                else -> throw e
            }
        }

    @Suppress("TooGenericExceptionCaught", "SwallowedException") // Best effort only.
    private suspend fun cancelQuietly(provider: TryOnProvider, handle: ProviderJobHandle) {
        try {
            withTimeoutOrNull(CANCEL_TIMEOUT_MS.milliseconds) { provider.cancel(handle) }
        } catch (e: CancellationException) {
            // Propagate only if we are really being cancelled; an adapter's leaked
            // timeout from cancel() is just a failed courtesy call.
            currentCoroutineContext().ensureActive()
        } catch (e: Exception) {
            // Cancelling is a courtesy to the provider; the job already failed with TIMEOUT.
        }
    }

    private fun permitsFor(id: ProviderId): Semaphore =
        permits.getOrPut(id) { Semaphore(config.maxConcurrentJobsPerProvider) }

    private companion object {
        const val CANCEL_TIMEOUT_MS = 10_000L
    }
}
