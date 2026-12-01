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
    fun exception_carriesError() {
        val e = TryOnException(TryOnError.RATE_LIMITED)
        assertThat(e.error).isEqualTo(TryOnError.RATE_LIMITED)
        assertThat(e.message).isEqualTo("RATE_LIMITED")
    }
}
