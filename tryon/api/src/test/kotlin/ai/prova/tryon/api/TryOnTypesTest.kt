package ai.prova.tryon.api

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

class TryOnTypesTest {

    private val person = ImageInput(byteArrayOf(1, 2, 3), "image/jpeg")
    private val garment = GarmentInput(ImageInput(byteArrayOf(4, 5), "image/png"), GarmentCategory.TOP)

    @Test
    fun imageInput_toStringNeverContainsBytes() {
        val image = ImageInput(byteArrayOf(42, 43, 44), "image/jpeg")
        assertThat(image.toString()).isEqualTo("ImageInput(mimeType=image/jpeg, sizeBytes=3)")
    }

    @Test
    fun imageOutput_toStringNeverContainsBytes() {
        val image = ImageOutput(byteArrayOf(42, 43), "image/webp")
        assertThat(image.toString()).isEqualTo("ImageOutput(mimeType=image/webp, sizeBytes=2)")
    }

    @Test
    fun imageInput_isImmutable() {
        val source = byteArrayOf(1, 2, 3)
        val image = ImageInput(source, "image/jpeg")
        source[0] = 9
        image.bytes()[1] = 9

        assertThat(image.bytes()).isEqualTo(byteArrayOf(1, 2, 3))
    }

    @Test
    fun imageInput_equalityIsByContent() {
        assertThat(ImageInput(byteArrayOf(1, 2), "image/jpeg"))
            .isEqualTo(ImageInput(byteArrayOf(1, 2), "image/jpeg"))
        assertThat(ImageInput(byteArrayOf(1, 2), "image/jpeg"))
            .isNotEqualTo(ImageInput(byteArrayOf(1, 2), "image/png"))
    }

    @Test
    fun request_requiresIdAndGarment() {
        assertThrows(IllegalArgumentException::class.java) {
            TryOnRequest(requestId = " ", person = person, garments = listOf(garment))
        }
        assertThrows(IllegalArgumentException::class.java) {
            TryOnRequest(requestId = "job-1", person = person, garments = emptyList())
        }
    }

    @Test
    fun handleAndId_rejectBlankValues() {
        assertThrows(IllegalArgumentException::class.java) { ProviderJobHandle("") }
        assertThrows(IllegalArgumentException::class.java) { ProviderId("") }
    }

    @Test
    fun capabilities_supportsChecksCategoryAndGarmentCount() {
        val caps = ProviderCapabilities(
            categories = setOf(GarmentCategory.TOP),
            maxGarmentsPerCall = 1,
            completion = CompletionMode.POLL,
            maxInputBytes = 1_000,
            maxOutputResolution = 1_024,
            acceptsWornGarmentPhotos = false,
        )
        val bottom = garment.copy(category = GarmentCategory.BOTTOM)

        assertThat(caps.supports(TryOnRequest("a", person, listOf(garment)))).isTrue()
        assertThat(caps.supports(TryOnRequest("b", person, listOf(bottom)))).isFalse()
        assertThat(caps.supports(TryOnRequest("c", person, listOf(garment, garment)))).isFalse()
    }

    @Test
    fun capabilities_exposeWhatTheAdapterDeclared() {
        val caps = ProviderCapabilities(
            categories = setOf(GarmentCategory.TOP, GarmentCategory.DRESS),
            maxGarmentsPerCall = 2,
            completion = CompletionMode.SYNC,
            maxInputBytes = 5_000,
            maxOutputResolution = 1_536,
            acceptsWornGarmentPhotos = true,
        )

        // The router and worker read these to filter providers and size uploads.
        assertThat(caps.categories).containsExactly(GarmentCategory.TOP, GarmentCategory.DRESS)
        assertThat(caps.maxGarmentsPerCall).isEqualTo(2)
        assertThat(caps.maxInputBytes).isEqualTo(5_000L)
        assertThat(caps.maxOutputResolution).isEqualTo(1_536)
        assertThat(caps.acceptsWornGarmentPhotos).isTrue()
        assertThat(caps.copy(acceptsWornGarmentPhotos = false).acceptsWornGarmentPhotos).isFalse()
    }

    @Test
    fun idsAndHandles_keepTheirValue_andPrintIt() {
        // Handles are stored in Room as their string value and rebuilt from it.
        assertThat(ProviderId("pixelapi").value).isEqualTo("pixelapi")
        assertThat(ProviderId("pixelapi").toString()).isEqualTo("pixelapi")
        assertThat(ProviderJobHandle("job-42").value).isEqualTo("job-42")
        assertThat(ProviderJobHandle("job-42").toString()).isEqualTo("job-42")
    }

    @Test
    fun request_keepsItsIdAndImageTypes() {
        val request = TryOnRequest("job-7", person, listOf(garment))

        assertThat(request.requestId).isEqualTo("job-7")
        assertThat(request.person.mimeType).isEqualTo("image/jpeg")
        assertThat(ImageOutput(byteArrayOf(1), "image/webp").mimeType).isEqualTo("image/webp")
    }

    @Test
    fun options_defaultToProviderChoices_andKeepExplicitValues() {
        assertThat(TryOnOptions().maxResolution).isNull()
        assertThat(TryOnOptions().seed).isNull()
        assertThat(TryOnOptions().quality).isEqualTo(QualityPreset.BALANCED)

        val custom = TryOnOptions(maxResolution = 1_024, quality = QualityPreset.FAST, seed = 7L)
        assertThat(custom.maxResolution).isEqualTo(1_024)
        assertThat(custom.seed).isEqualTo(7L)
    }

    @Test
    fun cancel_isANoOpByDefault() = kotlinx.coroutines.test.runTest {
        val provider = object : TryOnProvider {
            override val id = ProviderId("p")
            override val displayName = "P"
            override val capabilities = ProviderCapabilities(
                setOf(GarmentCategory.TOP), 1, CompletionMode.SYNC, 1, 1, acceptsWornGarmentPhotos = false,
            )
            override suspend fun verifyCredentials() = CredentialCheck.Valid
            override suspend fun submit(request: TryOnRequest): SubmitResult = error("not used")
            override suspend fun status(handle: ProviderJobHandle): ProviderJobState = error("not used")
        }

        assertThat(provider.cancel(ProviderJobHandle("h"))).isEqualTo(Unit)
    }

    @Test
    fun exception_carriesError() {
        val e = TryOnException(TryOnError.RATE_LIMITED)
        assertThat(e.error).isEqualTo(TryOnError.RATE_LIMITED)
        assertThat(e.message).isEqualTo("RATE_LIMITED")
    }
}
