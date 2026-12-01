package ai.prova.core.data.repository

import ai.prova.core.data.db.GarmentDao
import ai.prova.core.data.db.GarmentEntity
import ai.prova.core.data.db.PersonPhotoDao
import ai.prova.core.data.db.PersonPhotoEntity
import ai.prova.core.data.db.TryOnJobDao
import ai.prova.core.data.db.TryOnJobEntity
import ai.prova.core.data.model.Garment
import ai.prova.core.data.model.JobStatus
import ai.prova.core.data.model.PersonPhoto
import ai.prova.core.data.model.QualityScore
import ai.prova.core.data.model.SourceType
import ai.prova.core.data.model.TryOnJob
import ai.prova.core.security.ImageStore
import ai.prova.core.security.LocalImage
import ai.prova.tryon.api.GarmentCategory
import ai.prova.tryon.api.ProviderId
import ai.prova.tryon.api.ProviderJobHandle
import ai.prova.tryon.api.TryOnError
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.time.Clock
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** Creates ids for new rows. Replaced in tests for predictable ids. */
fun interface IdGenerator {
    fun newId(): String

    companion object {
        val Random = IdGenerator { UUID.randomUUID().toString() }
    }
}

/**
 * Runs [insert] for images already [written]; if it doesn't complete (error or
 * cancellation), the images are removed again so no orphan file stays on disk.
 */
private suspend fun <T> withImages(images: ImageStore, written: List<LocalImage>, insert: suspend () -> T): T {
    var completed = false
    try {
        return insert().also { completed = true }
    } finally {
        if (!completed) withContext(NonCancellable) { written.forEach { images.delete(it) } }
    }
}

@Singleton
class PersonPhotoRepository @Inject constructor(
    private val dao: PersonPhotoDao,
    private val images: ImageStore,
    private val clock: Clock,
    private val ids: IdGenerator,
) {
    fun observeAll(): Flow<List<PersonPhoto>> = dao.observeAll().map { rows -> rows.map { it.toModel() } }

    suspend fun get(id: String): PersonPhoto? = dao.get(id)?.toModel()

    suspend fun add(bytes: ByteArray, poseQuality: QualityScore): PersonPhoto {
        val image = images.write(bytes)
        return withImages(images, listOf(image)) {
            val photo = PersonPhoto(ids.newId(), image, poseQuality, clock.instant())
            dao.insert(PersonPhotoEntity(photo.id, image.id, poseQuality.value, photo.createdAt.toEpochMilli()))
            photo
        }
    }

    suspend fun readImage(photo: PersonPhoto): ByteArray = images.read(photo.file)

    suspend fun delete(id: String) = withContext(NonCancellable) {
        val row = dao.get(id) ?: return@withContext
        dao.delete(id)
        images.delete(LocalImage(row.imageId))
    }

    private fun PersonPhotoEntity.toModel() =
        PersonPhoto(id, LocalImage(imageId), QualityScore(poseQuality), Instant.ofEpochMilli(createdAtMillis))
}

@Singleton
class GarmentRepository @Inject constructor(
    private val dao: GarmentDao,
    private val images: ImageStore,
    private val clock: Clock,
    private val ids: IdGenerator,
) {
    fun observeAll(): Flow<List<Garment>> = dao.observeAll().map { rows -> rows.map { it.toModel() } }

    suspend fun get(id: String): Garment? = dao.get(id)?.toModel()

    suspend fun add(
        original: ByteArray,
        cutout: ByteArray,
        category: GarmentCategory,
        sourceType: SourceType,
        tags: List<String> = emptyList(),
    ): Garment {
        val cleanTags = tags.map { it.trim() }.filter { it.isNotEmpty() }
        require(cleanTags.none { '\n' in it }) { "Tags must be single-line" }
        val originalImage = images.write(original)
        val cutoutImage = withImages(images, listOf(originalImage)) { images.write(cutout) }
        return withImages(images, listOf(originalImage, cutoutImage)) {
            val garment = Garment(
                ids.newId(), originalImage, cutoutImage, category, sourceType, cleanTags, clock.instant(),
            )
            dao.insert(
                GarmentEntity(
                    id = garment.id,
                    originalImageId = originalImage.id,
                    cutoutImageId = cutoutImage.id,
                    category = category.name,
                    sourceType = sourceType.name,
                    tags = cleanTags,
                    createdAtMillis = garment.createdAt.toEpochMilli(),
                ),
            )
            garment
        }
    }

    suspend fun readCutout(garment: Garment): ByteArray = images.read(garment.cutout)

    suspend fun readOriginal(garment: Garment): ByteArray = images.read(garment.original)

    suspend fun delete(id: String) = withContext(NonCancellable) {
        val row = dao.get(id) ?: return@withContext
        dao.delete(id)
        images.delete(LocalImage(row.originalImageId))
        images.delete(LocalImage(row.cutoutImageId))
    }

    private fun GarmentEntity.toModel() = Garment(
        id = id,
        original = LocalImage(originalImageId),
        cutout = LocalImage(cutoutImageId),
        category = GarmentCategory.valueOf(category),
        sourceType = SourceType.valueOf(sourceType),
        tags = tags,
        createdAt = Instant.ofEpochMilli(createdAtMillis),
    )
}

@Singleton
class TryOnJobRepository @Inject constructor(
    private val dao: TryOnJobDao,
    private val images: ImageStore,
    private val clock: Clock,
    private val ids: IdGenerator,
) {
    /** All jobs, newest first (history). */
    fun observeAll(): Flow<List<TryOnJob>> =
        dao.observeJobsWithGarments().map { rows ->
            rows.map { row -> row.job.toModel(row.garments.sortedBy { it.position }.map { it.garmentId }) }
        }

    suspend fun get(id: String): TryOnJob? = dao.get(id)?.let { it.job.toModel(it.garmentIds) }

    /** Records a new job in the queue. */
    suspend fun create(personPhotoId: String, garmentIds: List<String>): TryOnJob {
        require(garmentIds.isNotEmpty()) { "A job needs at least one garment" }
        val row = TryOnJobEntity(
            id = ids.newId(),
            personPhotoId = personPhotoId,
            providerId = null,
            providerJobHandle = null,
            status = JobStatus.QUEUED.name,
            resultImageId = null,
            error = null,
            costUnits = null,
            createdAtMillis = clock.instant().toEpochMilli(),
        )
        dao.insert(row, garmentIds)
        return row.toModel(garmentIds)
    }

    /** The provider accepted the job: save its handle so polling can resume after a restart. */
    suspend fun saveHandle(id: String, providerId: ProviderId, handle: ProviderJobHandle) {
        dao.saveHandle(id, providerId.value, handle.value, JobStatus.RUNNING.name)
    }

    /**
     * Stores the result image (encrypted) and marks the job succeeded, replacing any
     * earlier result. Returns false (and stores nothing) if the job was deleted meanwhile.
     */
    suspend fun markSucceeded(id: String, providerId: ProviderId, result: ByteArray, costUnits: Double?): Boolean {
        val previous = (dao.getJob(id) ?: return false).resultImageId
        val image = images.write(result)
        val rows = withImages(images, listOf(image)) {
            dao.markSucceeded(id, JobStatus.SUCCEEDED.name, image.id, providerId.value, costUnits)
        }
        // Deleted between the check and the update: remove the new image, not the old one.
        val orphan = if (rows == 1) previous else image.id
        orphan?.let { withContext(NonCancellable) { images.delete(LocalImage(it)) } }
        return rows == 1
    }

    /** Records the failure. Returns false if the job was deleted meanwhile. */
    suspend fun markFailed(id: String, error: TryOnError, providerId: ProviderId?): Boolean {
        val status = if (error == TryOnError.CONTENT_BLOCKED) JobStatus.BLOCKED else JobStatus.FAILED
        return dao.markFailed(id, status.name, error.name, providerId?.value) == 1
    }

    suspend fun readResult(job: TryOnJob): ByteArray? = job.result?.let { images.read(it) }

    suspend fun delete(id: String) = withContext(NonCancellable) {
        val row = dao.getJob(id) ?: return@withContext
        dao.delete(id)
        row.resultImageId?.let { images.delete(LocalImage(it)) }
    }

    private fun TryOnJobEntity.toModel(garmentIds: List<String>) = TryOnJob(
        id = id,
        personPhotoId = personPhotoId,
        garmentIds = garmentIds,
        providerId = providerId?.let(::ProviderId),
        providerJobHandle = providerJobHandle?.let(::ProviderJobHandle),
        status = JobStatus.valueOf(status),
        result = resultImageId?.let(::LocalImage),
        error = error?.let(TryOnError::valueOf),
        costUnits = costUnits,
        createdAt = Instant.ofEpochMilli(createdAtMillis),
    )
}
