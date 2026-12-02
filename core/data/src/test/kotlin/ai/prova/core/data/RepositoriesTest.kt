package ai.prova.core.data

import ai.prova.core.data.model.JobStatus
import ai.prova.core.data.model.QualityScore
import ai.prova.core.data.testing.DataTestHarness
import ai.prova.core.data.model.SourceType
import ai.prova.core.data.repository.IdGenerator
import ai.prova.core.data.repository.TryOnJobRepository
import ai.prova.core.security.ImageStore
import ai.prova.core.security.LocalImage
import ai.prova.tryon.api.GarmentCategory
import ai.prova.tryon.api.ProviderId
import ai.prova.tryon.api.ProviderJobHandle
import ai.prova.tryon.api.TryOnError
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class RepositoriesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val imagesDir by lazy { File(tmp.root, "images") }
    private val data by lazy { DataTestHarness(imagesDir) }

    private val photo = ByteArray(2_000) { it.toByte() }
    private val original = ByteArray(1_500) { (it * 3).toByte() }
    private val cutout = ByteArray(1_000) { (it * 7).toByte() }

    @After
    fun close() = data.close()

    private fun imageFiles(): List<String> = imagesDir.listFiles().orEmpty().map { it.name }

    // ---- Person photos ------------------------------------------------------------------

    @Test
    fun personPhoto_addReadObserveDelete() = runTest {
        val added = data.photos.add(photo, QualityScore(0.9f))

        assertThat(data.photos.readImage(added)).isEqualTo(photo)
        assertThat(data.photos.observeAll().first()).containsExactly(added)
        assertThat(added.createdAt).isEqualTo(data.clock.instant())

        data.photos.delete(added.id)

        assertThat(data.photos.observeAll().first()).isEmpty()
        assertThat(imageFiles()).isEmpty()
    }

    @Test
    fun failedInsert_removesTheImageAgain() = runTest {
        val sameId = DataTestHarness(File(tmp.root, "dup"), ids = IdGenerator { "always-the-same" })
        sameId.photos.add(photo, QualityScore(0.5f))

        val error = runCatching { sameId.photos.add(photo, QualityScore(0.5f)) }.exceptionOrNull()

        assertThat(error).isNotNull()
        assertThat(File(tmp.root, "dup").listFiles().orEmpty()).hasLength(1)
        sameId.close()
    }

    // ---- Garments -----------------------------------------------------------------------

    @Test
    fun garment_storesBothImagesAndCleansTags() = runTest {
        val tags = listOf(" red ", "", "silk")
        val added = data.garments.add(original, cutout, GarmentCategory.DRESS, SourceType.HANGER, tags)

        val stored = data.garments.get(added.id)!!
        assertThat(stored.tags).containsExactly("red", "silk").inOrder()
        assertThat(stored.category).isEqualTo(GarmentCategory.DRESS)
        assertThat(stored.sourceType).isEqualTo(SourceType.HANGER)
        assertThat(data.garments.readOriginal(stored)).isEqualTo(original)
        assertThat(data.garments.readCutout(stored)).isEqualTo(cutout)
    }

    @Test
    fun garment_rejectsMultiLineTags() = runTest {
        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking {
                data.garments.add(original, cutout, GarmentCategory.TOP, SourceType.FLAT_LAY, listOf("a\nb"))
            }
        }
        assertThat(imageFiles()).isEmpty()
    }

    @Test
    fun garment_deleteRemovesBothImages() = runTest {
        val added = data.garments.add(original, cutout, GarmentCategory.TOP, SourceType.FLAT_LAY)
        assertThat(imageFiles()).hasSize(2)

        data.garments.delete(added.id)

        assertThat(data.garments.observeAll().first()).isEmpty()
        assertThat(imageFiles()).isEmpty()
    }

    // ---- Try-on jobs --------------------------------------------------------------------

    @Test
    fun job_lifecycle_queuedRunningSucceeded() = runTest {
        val job = data.jobs.create("photo-1", listOf("garment-b", "garment-a"))
        assertThat(job.status).isEqualTo(JobStatus.QUEUED)
        assertThat(job.garmentIds).containsExactly("garment-b", "garment-a").inOrder()

        data.jobs.saveHandle(job.id, ProviderId("pixelapi"), ProviderJobHandle("h-1"))
        val running = data.jobs.get(job.id)!!
        assertThat(running.status).isEqualTo(JobStatus.RUNNING)
        assertThat(running.providerId).isEqualTo(ProviderId("pixelapi"))
        assertThat(running.providerJobHandle).isEqualTo(ProviderJobHandle("h-1"))

        data.jobs.markSucceeded(job.id, ProviderId("pixelapi"), result = photo, costUnits = 50.0)
        val done = data.jobs.get(job.id)!!
        assertThat(done.status).isEqualTo(JobStatus.SUCCEEDED)
        assertThat(done.costUnits).isEqualTo(50.0)
        assertThat(data.jobs.readResult(done)).isEqualTo(photo)
    }

    @Test
    fun job_failures_blockedIsSeparateStatus() = runTest {
        val blocked = data.jobs.create("p", listOf("g"))
        val failed = data.jobs.create("p", listOf("g"))

        data.jobs.markFailed(blocked.id, TryOnError.CONTENT_BLOCKED, ProviderId("pixelapi"))
        data.jobs.markFailed(failed.id, TryOnError.TIMEOUT, providerId = null)

        assertThat(data.jobs.get(blocked.id)!!.status).isEqualTo(JobStatus.BLOCKED)
        assertThat(data.jobs.get(failed.id)!!.status).isEqualTo(JobStatus.FAILED)
        assertThat(data.jobs.get(failed.id)!!.error).isEqualTo(TryOnError.TIMEOUT)
    }

    @Test
    fun markSucceededTwice_replacesTheResult_withoutOrphans() = runTest {
        val job = data.jobs.create("p", listOf("g"))

        data.jobs.markSucceeded(job.id, ProviderId("fake"), photo, costUnits = null)
        data.jobs.markSucceeded(job.id, ProviderId("fake"), original, costUnits = null)

        assertThat(imageFiles()).hasSize(1)
        assertThat(data.jobs.readResult(data.jobs.get(job.id)!!)).isEqualTo(original)
    }

    @Test
    fun markSucceededOnDeletedJob_storesNothing() = runTest {
        val job = data.jobs.create("p", listOf("g"))
        data.jobs.delete(job.id)

        val stored = data.jobs.markSucceeded(job.id, ProviderId("fake"), photo, costUnits = null)

        assertThat(stored).isFalse()
        assertThat(imageFiles()).isEmpty()
    }

    @Test
    fun unknownIds_readAsMissing_andDeletingThemIsHarmless() = runTest {
        assertThat(data.photos.get("nope")).isNull()
        assertThat(data.garments.get("nope")).isNull()
        assertThat(data.jobs.get("nope")).isNull()

        data.photos.delete("nope")
        data.garments.delete("nope")
        data.jobs.delete("nope")

        assertThat(imageFiles()).isEmpty()
    }

    @Test
    fun job_needsAGarment() = runTest {
        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking { data.jobs.create("photo-1", emptyList()) }
        }
    }

    @Test
    fun readResult_isNullUntilTheJobSucceeded() = runTest {
        val job = data.jobs.create("p", listOf("g"))

        assertThat(data.jobs.readResult(job)).isNull()
    }

    @Test
    fun jobDeletedWhileItsResultIsBeingStored_storesNothing() = runTest {
        val job = data.jobs.create("p", listOf("g"))
        // The user deletes the job after the existence check, while the image is written.
        val deletesJobDuringWrite = object : ImageStore by data.images {
            override suspend fun write(bytes: ByteArray): LocalImage =
                data.images.write(bytes).also { data.jobs.delete(job.id) }
        }
        val dao = data.database.tryOnJobDao()
        val jobs = TryOnJobRepository(dao, deletesJobDuringWrite, data.clock, IdGenerator.Random)

        val stored = jobs.markSucceeded(job.id, ProviderId("fake"), photo, costUnits = null)

        assertThat(stored).isFalse()
        assertThat(imageFiles()).isEmpty()
    }

    @Test
    fun qualityScore_acceptsZeroToOne() {
        assertThat(QualityScore(0f).value).isEqualTo(0f)
        assertThat(QualityScore(1f).value).isEqualTo(1f)
        assertThrows(IllegalArgumentException::class.java) { QualityScore(-0.01f) }
        assertThrows(IllegalArgumentException::class.java) { QualityScore(1.01f) }
    }

    @Test
    fun deletingJob_removesItsGarmentRows() = runTest {
        val job = data.jobs.create("p", listOf("g1", "g2"))

        data.jobs.delete(job.id)

        assertThat(data.database.tryOnJobDao().countJobGarmentRows()).isEqualTo(0)
    }

    @Test
    fun job_historyIncludesGarmentIds_andDeleteRemovesResult() = runTest {
        val job = data.jobs.create("p", listOf("g1"))
        data.jobs.markSucceeded(job.id, ProviderId("fake"), photo, costUnits = null)

        assertThat(data.jobs.observeAll().first().single().garmentIds).containsExactly("g1")

        data.jobs.delete(job.id)
        assertThat(data.jobs.observeAll().first()).isEmpty()
        assertThat(imageFiles()).isEmpty()
    }
}
