package ai.prova.core.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "person_photo")
data class PersonPhotoEntity(
    @PrimaryKey val id: String,
    val imageId: String,
    val poseQuality: Float,
    val createdAtMillis: Long,
)

@Entity(tableName = "garment")
data class GarmentEntity(
    @PrimaryKey val id: String,
    val originalImageId: String,
    val cutoutImageId: String,
    /** GarmentCategory name. */
    val category: String,
    /** SourceType name. */
    val sourceType: String,
    val tags: List<String>,
    val createdAtMillis: Long,
)

/**
 * A try-on job. Rows are kept when their photo or garment is deleted (history stays),
 * so there are no foreign keys to them; [personPhotoId] and garment ids may dangle.
 */
@Entity(tableName = "tryon_job", indices = [Index("personPhotoId"), Index("createdAtMillis")])
data class TryOnJobEntity(
    @PrimaryKey val id: String,
    val personPhotoId: String,
    val providerId: String?,
    val providerJobHandle: String?,
    /** JobStatus name. */
    val status: String,
    val resultImageId: String?,
    /** TryOnError name. */
    val error: String?,
    val costUnits: Double?,
    val createdAtMillis: Long,
)

/** Garments of a job, in order (one in v1, top + bottom in v1.1). */
@Entity(
    tableName = "tryon_job_garment",
    primaryKeys = ["jobId", "position"],
    foreignKeys = [
        ForeignKey(
            entity = TryOnJobEntity::class,
            parentColumns = ["id"],
            childColumns = ["jobId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("garmentId")],
)
data class TryOnJobGarmentEntity(
    val jobId: String,
    val position: Int,
    val garmentId: String,
)
