package ai.prova.core.data.db

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface PersonPhotoDao {
    @Insert
    suspend fun insert(photo: PersonPhotoEntity)

    @Query("SELECT * FROM person_photo ORDER BY createdAtMillis DESC")
    fun observeAll(): Flow<List<PersonPhotoEntity>>

    @Query("SELECT * FROM person_photo WHERE id = :id")
    suspend fun get(id: String): PersonPhotoEntity?

    @Query("DELETE FROM person_photo WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface GarmentDao {
    @Insert
    suspend fun insert(garment: GarmentEntity)

    @Query("SELECT * FROM garment ORDER BY createdAtMillis DESC")
    fun observeAll(): Flow<List<GarmentEntity>>

    @Query("SELECT * FROM garment WHERE id = :id")
    suspend fun get(id: String): GarmentEntity?

    @Query("DELETE FROM garment WHERE id = :id")
    suspend fun delete(id: String)
}

/** A job row with its garment ids. */
data class TryOnJobWithGarments(
    val job: TryOnJobEntity,
    val garmentIds: List<String>,
)

/** Room relation for [TryOnJobDao.observeJobsWithGarments]. */
data class TryOnJobWithGarmentRows(
    @Embedded val job: TryOnJobEntity,
    @Relation(parentColumn = "id", entityColumn = "jobId")
    val garments: List<TryOnJobGarmentEntity>,
)

// A DAO is a list of queries; splitting it would only hide that.
@Suppress("TooManyFunctions")
@Dao
abstract class TryOnJobDao {
    @Insert
    protected abstract suspend fun insertJob(job: TryOnJobEntity)

    @Insert
    protected abstract suspend fun insertGarments(garments: List<TryOnJobGarmentEntity>)

    @Transaction
    open suspend fun insert(job: TryOnJobEntity, garmentIds: List<String>) {
        insertJob(job)
        insertGarments(garmentIds.mapIndexed { position, id -> TryOnJobGarmentEntity(job.id, position, id) })
    }

    @Query("SELECT * FROM tryon_job WHERE id = :id")
    abstract suspend fun getJob(id: String): TryOnJobEntity?

    @Query("SELECT garmentId FROM tryon_job_garment WHERE jobId = :jobId ORDER BY position")
    abstract suspend fun garmentIds(jobId: String): List<String>

    /** Jobs with their garments, read in one transaction (a consistent snapshot). */
    @Transaction
    @Query("SELECT * FROM tryon_job ORDER BY createdAtMillis DESC")
    abstract fun observeJobsWithGarments(): Flow<List<TryOnJobWithGarmentRows>>

    @Query("SELECT COUNT(*) FROM tryon_job_garment")
    abstract suspend fun countJobGarmentRows(): Int

    @Query(
        "UPDATE tryon_job SET providerId = :providerId, providerJobHandle = :handle, status = :status " +
            "WHERE id = :id",
    )
    abstract suspend fun saveHandle(id: String, providerId: String, handle: String, status: String)

    @Query(
        "UPDATE tryon_job SET status = :status, resultImageId = :resultImageId, providerId = :providerId, " +
            "costUnits = :costUnits, error = NULL WHERE id = :id",
    )
    abstract suspend fun markSucceeded(
        id: String,
        status: String,
        resultImageId: String,
        providerId: String,
        costUnits: Double?,
    ): Int

    @Query("UPDATE tryon_job SET status = :status, error = :error, providerId = :providerId WHERE id = :id")
    abstract suspend fun markFailed(id: String, status: String, error: String, providerId: String?): Int

    @Query("DELETE FROM tryon_job WHERE id = :id")
    abstract suspend fun delete(id: String)

    @Transaction
    open suspend fun get(id: String): TryOnJobWithGarments? =
        getJob(id)?.let { TryOnJobWithGarments(it, garmentIds(id)) }
}
