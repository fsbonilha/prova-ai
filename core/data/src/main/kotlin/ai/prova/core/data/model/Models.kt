package ai.prova.core.data.model

import ai.prova.core.security.LocalImage
import ai.prova.tryon.api.GarmentCategory
import ai.prova.tryon.api.ProviderId
import ai.prova.tryon.api.ProviderJobHandle
import ai.prova.tryon.api.TryOnError
import java.time.Instant

/** How usable a photo is for try-on, from 0 (unusable) to 1 (ideal). */
@JvmInline
value class QualityScore(val value: Float) {
    init {
        require(value in 0f..1f) { "QualityScore must be between 0 and 1" }
    }
}

enum class SourceType { FLAT_LAY, HANGER, WORN, SCREENSHOT }

enum class JobStatus { QUEUED, RUNNING, SUCCEEDED, FAILED, BLOCKED }

/** A photo of the user (design §4.3). */
data class PersonPhoto(
    val id: String,
    val file: LocalImage,
    val poseQuality: QualityScore,
    val createdAt: Instant,
)

/** A garment in the wardrobe (design §4.3). */
data class Garment(
    val id: String,
    val original: LocalImage,
    /** Background removed. */
    val cutout: LocalImage,
    val category: GarmentCategory,
    val sourceType: SourceType,
    val tags: List<String>,
    val createdAt: Instant,
)

/** One try-on and its outcome (design §4.3). */
data class TryOnJob(
    val id: String,
    val personPhotoId: String,
    val garmentIds: List<String>,
    /** Which adapter ran (or runs) the job. */
    val providerId: ProviderId?,
    /** Saved so polling resumes after a restart instead of submitting again. */
    val providerJobHandle: ProviderJobHandle?,
    val status: JobStatus,
    val result: LocalImage?,
    val error: TryOnError?,
    /** Credits reported by the provider, if any. */
    val costUnits: Double?,
    val createdAt: Instant,
)
