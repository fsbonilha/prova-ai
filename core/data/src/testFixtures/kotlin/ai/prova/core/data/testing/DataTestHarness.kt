package ai.prova.core.data.testing

import ai.prova.core.data.DataWipeHook
import ai.prova.core.data.DeleteAllData
import ai.prova.core.data.SettingsStore
import ai.prova.core.data.db.ProvaDatabase
import ai.prova.core.data.repository.GarmentRepository
import ai.prova.core.data.repository.IdGenerator
import ai.prova.core.data.repository.PersonPhotoRepository
import ai.prova.core.data.repository.TryOnJobRepository
import ai.prova.core.security.EncryptedImageStore
import ai.prova.core.security.EncryptedSecretStore
import ai.prova.core.security.ImageStore
import ai.prova.core.security.testing.InMemoryCryptoKeys
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicInteger

/**
 * Real storage for Robolectric tests: Room in memory, real encryption with in-memory
 * keys, image files in [imagesDir]. Shared with other modules' tests (test fixtures).
 */
class DataTestHarness(
    imagesDir: File,
    ids: IdGenerator = sequentialIds(),
) {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val io = Dispatchers.Unconfined

    val clock: Clock = Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"), ZoneOffset.UTC)
    val keys = InMemoryCryptoKeys()
    val database: ProvaDatabase = Room.inMemoryDatabaseBuilder(context, ProvaDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    val images: ImageStore = EncryptedImageStore(imagesDir, keys, io)
    val secrets = EncryptedSecretStore(context.getSharedPreferences("test_secrets", Context.MODE_PRIVATE), keys, io)
    val settings = SettingsStore(context.getSharedPreferences("test_settings", Context.MODE_PRIVATE), io)

    val photos = PersonPhotoRepository(database.personPhotoDao(), images, clock, ids)
    val garments = GarmentRepository(database.garmentDao(), images, clock, ids)
    val jobs = TryOnJobRepository(database.tryOnJobDao(), images, clock, ids)

    fun deleteAllData(
        imageStore: ImageStore = images,
        hooks: Set<DataWipeHook> = emptySet(),
    ) = DeleteAllData(database, imageStore, secrets, settings, keys, hooks)

    fun close() = database.close()

    companion object {
        fun sequentialIds(): IdGenerator {
            val next = AtomicInteger()
            return IdGenerator { "id-${next.incrementAndGet()}" }
        }
    }
}
