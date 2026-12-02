package ai.prova.tryon.engine.work

import androidx.core.graphics.get
import android.graphics.Bitmap
import android.graphics.Color
import androidx.exifinterface.media.ExifInterface
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImagePreparerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val preparer = ImagePreparer()

    @Test
    fun stripsAllExif_includingLocationAndDevice() {
        val input = TestImages.jpegWithExif(300, 200, ExifInterface.ORIENTATION_NORMAL, tmp.root)
        assertThat(TestImages.exif(input).latLong).isNotNull() // Sanity check of the fixture.

        val prepared = preparer.prepare(input, InputLimits()).bytes()

        val exif = TestImages.exif(prepared)
        assertThat(exif.latLong).isNull()
        assertThat(exif.getAttribute(ExifInterface.TAG_MAKE)).isNull()
        assertThat(String(prepared, Charsets.ISO_8859_1)).doesNotContain(TestImages.CAMERA_MAKE)
    }

    @Test
    fun appliesOrientationToPixels() {
        val sideways = TestImages.jpegWithExif(400, 200, ExifInterface.ORIENTATION_ROTATE_90, tmp.root)

        val prepared = preparer.prepare(sideways, InputLimits()).bytes()

        assertThat(TestImages.size(prepared)).isEqualTo(200 to 400)
    }

    /** Where the stored image's top-left corner must appear after applying each orientation. */
    @Test
    fun allEightOrientations_putTheTopLeftCornerInTheRightPlace() {
        val expected = mapOf(
            ExifInterface.ORIENTATION_NORMAL to Corner.TOP_LEFT,
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL to Corner.TOP_RIGHT,
            ExifInterface.ORIENTATION_ROTATE_180 to Corner.BOTTOM_RIGHT,
            ExifInterface.ORIENTATION_FLIP_VERTICAL to Corner.BOTTOM_LEFT,
            ExifInterface.ORIENTATION_TRANSPOSE to Corner.TOP_LEFT,
            ExifInterface.ORIENTATION_ROTATE_90 to Corner.TOP_RIGHT,
            ExifInterface.ORIENTATION_TRANSVERSE to Corner.BOTTOM_RIGHT,
            ExifInterface.ORIENTATION_ROTATE_270 to Corner.BOTTOM_LEFT,
        )
        for ((orientation, corner) in expected) {
            val input = TestImages.markedJpeg(160, 80, orientation, tmp.root)

            val output = TestImages.decode(preparer.prepare(input, InputLimits()).bytes())

            val swapsSides = orientation >= ExifInterface.ORIENTATION_TRANSPOSE
            assertWithMessage("size for orientation $orientation")
                .that(output.width to output.height).isEqualTo(if (swapsSides) 80 to 160 else 160 to 80)
            assertWithMessage("red corner for orientation $orientation").that(redCorner(output)).isEqualTo(corner)
        }
    }

    @Test
    fun transparentCutout_isFlattenedOntoWhite_notBlack() {
        val output = TestImages.decode(preparer.prepare(TestImages.transparentPng(100), InputLimits()).bytes())

        val corner = output[2, 2]
        assertThat(Color.red(corner)).isAtLeast(240)
        assertThat(Color.green(corner)).isAtLeast(240)
        assertThat(Color.blue(corner)).isAtLeast(240)
        // The garment itself stays red (not white).
        assertThat(Color.red(output[50, 50])).isAtLeast(200)
        assertThat(Color.blue(output[50, 50])).isAtMost(60)
    }

    @Test
    fun limitsBelowAUsableSize_areRejected() {
        assertThrows(IllegalArgumentException::class.java) { InputLimits(maxBytes = 100) }
        assertThrows(IllegalArgumentException::class.java) { InputLimits(maxLongSide = 8) }
    }

    @Test
    fun tightestAllowedLimits_stillTerminate() {
        val prepared = preparer.prepare(TestImages.jpeg(1500, 1500), InputLimits(maxBytes = InputLimits.MIN_BYTES))

        assertThat(prepared.sizeBytes.toLong()).isAtMost(InputLimits.MIN_BYTES)
    }

    private enum class Corner { TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }

    private fun redCorner(bitmap: Bitmap): Corner? {
        val inset = 4
        val corners = mapOf(
            Corner.TOP_LEFT to bitmap[inset, inset],
            Corner.TOP_RIGHT to bitmap[bitmap.width - 1 - inset, inset],
            Corner.BOTTOM_LEFT to bitmap[inset, bitmap.height - 1 - inset],
            Corner.BOTTOM_RIGHT to bitmap[bitmap.width - 1 - inset, bitmap.height - 1 - inset],
        )
        return corners.entries.singleOrNull { (_, pixel) -> Color.red(pixel) > 180 && Color.blue(pixel) < 80 }?.key
    }

    @Test
    fun shrinksToMaxLongSide_keepingAspectRatio() {
        val big = TestImages.jpeg(3000, 1500)

        val prepared = preparer.prepare(big, InputLimits(maxLongSide = 1024)).bytes()

        assertThat(TestImages.size(prepared)).isEqualTo(1024 to 512)
    }

    @Test
    fun neverUpscales() {
        val small = TestImages.jpeg(320, 240)

        assertThat(TestImages.size(preparer.prepare(small, InputLimits()).bytes())).isEqualTo(320 to 240)
    }

    @Test
    fun fitsMaxBytes() {
        val noisy = TestImages.jpeg(1200, 1200)

        val prepared = preparer.prepare(noisy, InputLimits(maxBytes = 30_000))

        assertThat(prepared.sizeBytes).isAtMost(30_000)
        assertThat(prepared.mimeType).isEqualTo("image/jpeg")
    }

    @Test
    fun rejectsBytesThatAreNotAnImage() {
        assertThrows(UnreadableImageException::class.java) {
            preparer.prepare(byteArrayOf(1, 2, 3, 4), InputLimits())
        }
    }
}
