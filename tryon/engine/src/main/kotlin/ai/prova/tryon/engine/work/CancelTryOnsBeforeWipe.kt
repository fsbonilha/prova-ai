package ai.prova.tryon.engine.work

import ai.prova.core.data.DataWipeHook
import androidx.work.WorkManager
import androidx.work.await
import javax.inject.Inject

/**
 * "Delete all my data" first cancels every background try-on, so none can write a
 * result after the wipe.
 */
class CancelTryOnsBeforeWipe @Inject constructor(
    private val workManager: WorkManager,
) : DataWipeHook {
    override suspend fun beforeWipe() {
        workManager.cancelAllWorkByTag(TryOnScheduler.TAG).await()
    }
}
