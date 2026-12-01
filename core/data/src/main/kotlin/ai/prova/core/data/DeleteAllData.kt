package ai.prova.core.data

import ai.prova.core.data.db.ProvaDatabase
import ai.prova.core.security.CryptoKeys
import ai.prova.core.security.ImageStore
import ai.prova.core.security.IoDispatcher
import ai.prova.core.security.SecretStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * "Delete all my data" (design §2.5, §7.1): wipes stored API keys, every image, the
 * database and the encryption keys, right away.
 *
 * - Once started it always runs to the end, even if the caller is cancelled (e.g. the
 *   user leaves the screen); cancellation is reported afterwards.
 * - Every step runs even if an earlier one fails, so as much as possible is deleted; the
 *   first failure is rethrown afterwards so the UI can tell the user.
 * - The keys go last: anything a failed step left behind can't be decrypted any more.
 */
class DeleteAllData @Inject constructor(
    private val database: ProvaDatabase,
    private val images: ImageStore,
    private val secrets: SecretStore,
    private val keys: CryptoKeys,
    @param:IoDispatcher private val io: CoroutineDispatcher,
) {
    @Suppress("TooGenericExceptionCaught") // Keep deleting; rethrown below.
    suspend operator fun invoke() {
        val firstError = withContext(NonCancellable) {
            val steps: List<suspend () -> Unit> = listOf(
                { secrets.clear() },
                { images.deleteAll() },
                { withContext(io) { wipeDatabase() } },
                { keys.destroy() },
            )
            var firstError: Exception? = null
            for (step in steps) {
                try {
                    step()
                } catch (e: Exception) {
                    if (firstError == null) firstError = e else firstError.addSuppressed(e)
                }
            }
            firstError
        }
        currentCoroutineContext().ensureActive()
        firstError?.let { throw it }
    }

    private fun wipeDatabase() {
        database.clearAllTables()
        // clearAllTables checkpoints and vacuums, but old pages of deleted rows can stay at
        // the end of the write-ahead log; truncate it too.
        database.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").close()
    }
}
