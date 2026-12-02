package ai.prova.core.data

import ai.prova.core.data.model.QualityScore
import ai.prova.core.data.testing.DataTestHarness
import ai.prova.core.data.model.SourceType
import ai.prova.core.security.ImageStore
import ai.prova.core.security.LocalImage
import ai.prova.core.security.SecretStore
import ai.prova.tryon.api.GarmentCategory
import ai.prova.tryon.api.ProviderId
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class DeleteAllDataTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val imagesDir by lazy { File(tmp.root, "images") }
    private val data by lazy { DataTestHarness(imagesDir) }

    @After
    fun close() = data.close()

    private suspend fun fillEverything() {
        val photo = data.photos.add(ByteArray(100) { 1 }, QualityScore(1f))
        val garment = data.garments.add(ByteArray(100) { 2 }, ByteArray(50) { 3 }, GarmentCategory.TOP, SourceType.WORN)
        val job = data.jobs.create(photo.id, listOf(garment.id))
        data.jobs.markSucceeded(job.id, ProviderId("fake"), ByteArray(100) { 4 }, costUnits = 1.0)
        data.secrets.put("pixelapi", "sk-live-secret")
    }

    @Test
    fun wipesImagesDatabaseSecretsAndKeys() = runTest {
        fillEverything()
        assertThat(imagesDir.listFiles().orEmpty()).hasLength(4)

        data.deleteAllData().invoke()

        assertThat(imagesDir.exists()).isFalse()
        assertThat(data.photos.observeAll().first()).isEmpty()
        assertThat(data.garments.observeAll().first()).isEmpty()
        assertThat(data.jobs.observeAll().first()).isEmpty()
        assertThat(data.secrets.get("pixelapi")).isNull()
        assertThat(data.keys.destroyCount).isEqualTo(1)
    }

    @Test
    fun oneFailingStep_doesNotStopTheOthers_andIsReported() = runTest {
        fillEverything()
        val brokenImages = object : ImageStore by data.images {
            override suspend fun deleteAll() = throw IOException("disk error")
        }

        val error = runCatching { data.deleteAllData(imageStore = brokenImages).invoke() }.exceptionOrNull()

        assertThat(error).isInstanceOf(IOException::class.java)
        assertThat(data.photos.observeAll().first()).isEmpty()
        assertThat(data.secrets.get("pixelapi")).isNull()
        assertThat(data.keys.destroyCount).isEqualTo(1)
    }

    @Test
    fun hooksRunBeforeAnythingIsDeleted_andSettingsAreCleared() = runTest {
        fillEverything()
        data.settings.setSelectedProvider("pixelapi")
        var photosWhenHookRan = -1
        val hook = DataWipeHook { photosWhenHookRan = data.photos.observeAll().first().size }

        data.deleteAllData(hooks = setOf(hook)).invoke()

        assertThat(photosWhenHookRan).isEqualTo(1)
        assertThat(data.settings.selectedProvider()).isNull()
    }

    @Test
    fun keysAreDestroyedLast() = runTest {
        fillEverything()
        var keysDestroyedBeforeImages: Boolean? = null
        val recording = object : ImageStore by data.images {
            override suspend fun deleteAll() {
                keysDestroyedBeforeImages = data.keys.destroyCount > 0
                data.images.deleteAll()
            }
        }

        data.deleteAllData(imageStore = recording).invoke()

        assertThat(keysDestroyedBeforeImages).isFalse()
        assertThat(data.keys.destroyCount).isEqualTo(1)
    }

    @Test
    fun callerCancelledMidway_stillWipesEverything() = runTest {
        fillEverything()
        lateinit var caller: Job
        val cancelsCaller = object : ImageStore by data.images {
            override suspend fun deleteAll() {
                caller.cancel() // e.g. the user left the screen
                data.images.deleteAll()
            }
        }

        caller = launch { data.deleteAllData(imageStore = cancelsCaller).invoke() }
        caller.join()

        assertThat(caller.isCancelled).isTrue()
        assertThat(imagesDir.exists()).isFalse()
        assertThat(data.photos.observeAll().first()).isEmpty()
        assertThat(data.jobs.observeAll().first()).isEmpty()
        assertThat(data.secrets.get("pixelapi")).isNull()
        assertThat(data.keys.destroyCount).isEqualTo(1)
    }

    @Test
    fun severalFailingSteps_reportTheFirst_withTheOthersAttached() = runTest {
        fillEverything()
        val brokenImages = object : ImageStore by data.images {
            override suspend fun deleteAll() = throw IOException("disk error")
        }
        val brokenSecrets = object : SecretStore by data.secrets {
            override suspend fun clear() = throw IOException("prefs error")
        }
        val deleteAll = DeleteAllData(data.database, brokenImages, brokenSecrets, data.keys, Dispatchers.Unconfined)

        val error = runCatching { deleteAll() }.exceptionOrNull()

        // Secrets are cleared first, so that failure is reported; the image failure is attached.
        assertThat(error).hasMessageThat().isEqualTo("prefs error")
        assertThat(error!!.suppressed.map { it.message }).containsExactly("disk error")
        assertThat(data.keys.destroyCount).isEqualTo(1)
    }

    @Test
    fun imagesLeftOnDiskAfterKeyDeletion_cannotBeRead() = runTest {
        val photo = data.photos.add(ByteArray(100) { 1 }, QualityScore(1f))
        val brokenImages = object : ImageStore by data.images {
            override suspend fun deleteAll() = throw IOException("disk error")
        }

        runCatching { data.deleteAllData(imageStore = brokenImages).invoke() }

        val leftover = runCatching { data.images.read(LocalImage(photo.file.id)) }
        assertThat(leftover.isFailure).isTrue()
    }
}
