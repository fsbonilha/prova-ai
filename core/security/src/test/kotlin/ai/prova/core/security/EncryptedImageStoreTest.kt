package ai.prova.core.security

import ai.prova.core.security.testing.InMemoryCryptoKeys
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException

class EncryptedImageStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val keys = InMemoryCryptoKeys()
    private val directory by lazy { File(tmp.root, "images") }
    private val store by lazy { EncryptedImageStore(directory, keys, Dispatchers.Unconfined) }

    /** Recognizable bytes, so we can check they never appear on disk. */
    private val photo = ByteArray(10_000) { (it % 251).toByte() }

    @Test
    fun writeThenRead_roundTrips() = runTest {
        val image = store.write(photo)

        assertThat(store.read(image)).isEqualTo(photo)
    }

    @Test
    fun bytesOnDiskAreEncrypted() = runTest {
        store.write(photo)

        val files = directory.listFiles().orEmpty()
        assertThat(files).hasLength(1)
        val onDisk = files.single().readBytes()
        assertThat(onDisk.size).isAtLeast(photo.size)
        assertThat(containsSlice(onDisk, photo.copyOfRange(0, 64))).isFalse()
    }

    @Test
    fun swappedFiles_failToDecrypt() = runTest {
        val first = store.write(photo)
        val second = store.write(byteArrayOf(1, 2, 3))
        File(directory, "${first.id}.enc").copyTo(File(directory, "${second.id}.enc"), overwrite = true)

        val error = runCatching { runBlocking { store.read(second) } }.exceptionOrNull()

        assertThat(error is IOException || error is GeneralSecurityException).isTrue()
    }

    @Test
    fun deleteAndDeleteAll_removeFiles() = runTest {
        val a = store.write(photo)
        val b = store.write(photo)

        store.delete(a)
        assertThat(directory.listFiles().orEmpty().map { it.name }).containsExactly("${b.id}.enc")

        store.deleteAll()
        assertThat(directory.exists()).isFalse()
        assertThat(store.usedBytes()).isEqualTo(0L)
    }

    @Test
    fun usedBytes_sumsFiles() = runTest {
        store.write(photo)
        store.write(photo)

        assertThat(store.usedBytes()).isAtLeast(2L * photo.size)
    }

    @Test
    fun readingMissingImage_throwsWithoutAnyPath() = runTest {
        val missing = LocalImage("123e4567-e89b-12d3-a456-426614174000")

        val error = runCatching { runBlocking { store.read(missing) } }.exceptionOrNull()

        assertThat(error).isInstanceOf(ImageNotFoundException::class.java)
        assertThat(error!!.cause).isNull()
        assertThat(error.toString()).doesNotContain(tmp.root.path)
    }

    @Test
    fun corruptImage_errorHasNoPath() = runTest {
        val image = store.write(photo)
        File(directory, "${image.id}.enc").writeBytes(byteArrayOf(1, 2, 3))

        val error = runCatching { runBlocking { store.read(image) } }.exceptionOrNull()!!

        generateSequence(error) { it.cause }.forEach { assertThat(it.toString()).doesNotContain(tmp.root.path) }
    }

    @Test
    fun stalePartialFiles_areSwept_recentOnesKept() = runTest {
        var clock = 10_000_000L
        val timed = EncryptedImageStore(directory, keys, Dispatchers.Unconfined) { clock }
        directory.mkdirs()
        val stale = File(directory, "stale.partial").apply { writeBytes(ByteArray(10)); setLastModified(1_000L) }
        val recent = File(directory, "recent.partial").apply { writeBytes(ByteArray(10)); setLastModified(clock) }
        clock += 60_000 // One minute later: "recent" may still be in progress.

        timed.usedBytes()

        assertThat(stale.exists()).isFalse()
        assertThat(recent.exists()).isTrue()
    }

    @Test
    fun deletingAMissingImage_orAnEmptyStore_isFine() = runTest {
        store.delete(LocalImage("123e4567-e89b-12d3-a456-426614174000"))
        store.deleteAll()

        assertThat(directory.exists()).isFalse()
    }

    @Test
    fun deleteThatCannotRemoveTheFile_failsLoudly_withoutPath() = runTest {
        val image = store.write(photo)
        readOnly(directory) {
            val error = runCatching { runBlocking { store.delete(image) } }.exceptionOrNull()
            assertThat(error).isInstanceOf(IOException::class.java)
            assertThat(error.toString()).doesNotContain(tmp.root.path)
        }
    }

    @Test
    fun deleteAllThatCannotRemoveFiles_failsLoudly() = runTest {
        store.write(photo)
        readOnly(directory) {
            val error = runCatching { runBlocking { store.deleteAll() } }.exceptionOrNull()
            assertThat(error).isInstanceOf(IOException::class.java)
        }
    }

    private suspend fun readOnly(dir: File, block: suspend () -> Unit) {
        check(dir.setWritable(false))
        try {
            block()
        } finally {
            dir.setWritable(true)
        }
    }

    @Test
    fun localImage_rejectsIdsThatAreNotUuids() {
        assertThrows(IllegalArgumentException::class.java) { LocalImage("../../databases/prova.db") }
        assertThat(LocalImage("123e4567-e89b-12d3-a456-426614174000").toString())
            .isEqualTo("LocalImage(123e4567-e89b-12d3-a456-426614174000)")
    }

    private fun containsSlice(haystack: ByteArray, needle: ByteArray): Boolean =
        (0..haystack.size - needle.size).any { start ->
            needle.indices.all { haystack[start + it] == needle[it] }
        }
}
