package ai.prova.core.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters

/**
 * Metadata only (wardrobe, jobs, history). Images are never stored here: they live in the
 * encrypted ImageStore, referenced by id (design §4.5).
 */
@Database(
    entities = [
        PersonPhotoEntity::class,
        GarmentEntity::class,
        TryOnJobEntity::class,
        TryOnJobGarmentEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class ProvaDatabase : RoomDatabase() {
    abstract fun personPhotoDao(): PersonPhotoDao
    abstract fun garmentDao(): GarmentDao
    abstract fun tryOnJobDao(): TryOnJobDao

    companion object {
        const val NAME = "prova.db"
    }
}

class Converters {
    /** Tags are short user words; a newline can't appear in them (see GarmentRepository). */
    @TypeConverter
    fun tagsToString(tags: List<String>): String = tags.joinToString(TAG_SEPARATOR)

    @TypeConverter
    fun stringToTags(value: String): List<String> = if (value.isEmpty()) emptyList() else value.split(TAG_SEPARATOR)

    private companion object {
        const val TAG_SEPARATOR = "\n"
    }
}
