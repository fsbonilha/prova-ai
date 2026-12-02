package ai.prova.core.security

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** An encrypted image in app-private storage. [id] is opaque (stored in Room). */
@JvmInline
value class LocalImage(val id: String) {
    init {
        require(ID_PATTERN.matches(id)) { "Invalid image id" }
    }

    override fun toString(): String = "LocalImage($id)"

    private companion object {
        /** UUIDs only, so an id can never point outside the image directory. */
        val ID_PATTERN = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    }
}

/** The image doesn't exist (any more). */
class ImageNotFoundException : IOException("Image not found")

/**
 * The only way images are written to disk (CLAUDE.md): person photos, garments and
 * results, each encrypted (design §4.5).
 *
 * Errors never carry file paths (CLAUDE.md: never log paths of user photos).
 */
interface ImageStore {
    suspend fun write(bytes: ByteArray): LocalImage

    /** @throws ImageNotFoundException if there is no such image. */
    suspend fun read(image: LocalImage): ByteArray

    /** Deletes the image; deleting a missing image is fine. */
    suspend fun delete(image: LocalImage)

    /** Deletes every stored image. */
    suspend fun deleteAll()

    /** Bytes used on disk, for the Settings screen. */
    suspend fun usedBytes(): Long
}

/**
 * [ImageStore] in `noBackupFilesDir/images`, one file per image, encrypted with streaming
 * AEAD. The image id is the associated data, so files can't be swapped undetected.
 *
 * Writes go to a `.partial` file that is synced to disk and then renamed, so a crash or
 * power loss never leaves a truncated image under a real id. Partial files left by a
 * killed process are swept later.
 */
@Singleton
class EncryptedImageStore(
    private val directory: File,
    private val keys: CryptoKeys,
    private val io: CoroutineDispatcher,
    private val now: () -> Long = System::currentTimeMillis,
) : ImageStore {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        keys: CryptoKeys,
        @IoDispatcher io: CoroutineDispatcher,
    ) : this(File(context.noBackupFilesDir, DIRECTORY), keys, io)

    // Exceptions are rethrown without their cause: file exceptions include the full path.
    @Suppress("SwallowedException")
    override suspend fun write(bytes: ByteArray): LocalImage = withContext(io) {
        sweepStalePartials()
        val image = LocalImage(UUID.randomUUID().toString())
        val partial = File(directory, "${image.id}$PARTIAL_SUFFIX")
        try {
            directory.mkdirs()
            FileOutputStream(partial).use { file ->
                keys.streamingAead().newEncryptingStream(KeepOpen(file), image.id.toByteArray()).use { it.write(bytes) }
                file.fd.sync()
            }
            if (!partial.renameTo(fileFor(image))) throw IOException("Could not store image")
        } catch (e: IOException) {
            throw IOException("Could not store image")
        } finally {
            partial.delete()
        }
        image
    }

    @Suppress("SwallowedException") // See write().
    override suspend fun read(image: LocalImage): ByteArray = withContext(io) {
        try {
            fileFor(image).inputStream().use { file ->
                keys.streamingAead().newDecryptingStream(file, image.id.toByteArray()).use { it.readBytes() }
            }
        } catch (e: FileNotFoundException) {
            throw ImageNotFoundException()
        } catch (e: IOException) {
            throw IOException("Could not read image")
        }
    }

    override suspend fun delete(image: LocalImage) {
        withContext(io) {
            val file = fileFor(image)
            if (file.exists() && !file.delete()) throw IOException("Could not delete image")
        }
    }

    override suspend fun deleteAll() {
        withContext(io) {
            if (directory.exists() && !directory.deleteRecursively()) throw IOException("Could not delete images")
        }
    }

    override suspend fun usedBytes(): Long = withContext(io) {
        sweepStalePartials()
        directory.listFiles()?.sumOf { it.length() } ?: 0L
    }

    /** Removes partial files old enough that no write in progress can own them. */
    private fun sweepStalePartials() {
        val cutoff = now() - STALE_PARTIAL_MS
        directory.listFiles { file -> file.name.endsWith(PARTIAL_SUFFIX) && file.lastModified() < cutoff }
            ?.forEach { it.delete() }
    }

    private fun fileFor(image: LocalImage) = File(directory, "${image.id}$SUFFIX")

    /** Lets the encrypting stream finish without closing the file, so it can be synced. */
    private class KeepOpen(out: OutputStream) : FilterOutputStream(out) {
        override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
        override fun close() = flush()
    }

    internal companion object {
        const val DIRECTORY = "images"
        const val SUFFIX = ".enc"
        const val PARTIAL_SUFFIX = ".partial"
        val STALE_PARTIAL_MS = TimeUnit.HOURS.toMillis(1)
    }
}
