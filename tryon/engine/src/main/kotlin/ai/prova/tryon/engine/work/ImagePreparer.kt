package ai.prova.tryon.engine.work

import androidx.core.graphics.createBitmap
import ai.prova.tryon.api.ImageInput
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import kotlin.math.max
import kotlin.math.roundToInt

/** JPEG qualities tried, best first, until the image fits the byte limit. */
private const val BEST_JPEG_QUALITY = 90
private const val LOWEST_JPEG_QUALITY = 60
private const val JPEG_QUALITY_STEP = 10
private val QUALITIES = BEST_JPEG_QUALITY downTo LOWEST_JPEG_QUALITY step JPEG_QUALITY_STEP

/** Size limits for images sent to a provider. */
data class InputLimits(
    /** Longest side in pixels. */
    val maxLongSide: Int = DEFAULT_MAX_LONG_SIDE,
    val maxBytes: Long = DEFAULT_MAX_BYTES,
) {
    init {
        require(maxLongSide >= MIN_LONG_SIDE) { "maxLongSide must be at least $MIN_LONG_SIDE" }
        require(maxBytes >= MIN_BYTES) { "maxBytes must be at least $MIN_BYTES" }
    }

    companion object {
        const val DEFAULT_MAX_LONG_SIDE = 2048
        const val DEFAULT_MAX_BYTES = 4L * 1024 * 1024
        const val MIN_LONG_SIDE = 64
        const val MIN_BYTES = 16L * 1024
    }
}

/** The image could not be decoded, or can't be made to fit the limits. */
class UnreadableImageException : Exception("Image could not be prepared")

/**
 * Prepares a stored photo for upload (design §5.5 step 3, §7.2): applies the EXIF
 * orientation to the pixels, shrinks it to [InputLimits], flattens transparency onto
 * white (garment cutouts) and re-encodes it as JPEG. Re-encoding writes no metadata, so
 * EXIF (location, device, time) never leaves the phone.
 *
 * Memory: the photo is decoded subsampled, then scaled and rotated in one step, so at
 * most two bitmaps exist at a time.
 */
class ImagePreparer @Inject constructor() {

    fun prepare(bytes: ByteArray, limits: InputLimits): ImageInput {
        val orientation = ExifInterface(ByteArrayInputStream(bytes))
            .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        val decoded = decodeSubsampled(bytes, limits.maxLongSide)
        var bitmap = transform(decoded, orientation, scaleToFit(decoded, limits.maxLongSide))
        bitmap = onWhiteIfTransparent(bitmap)

        var encoded = encode(bitmap, limits.maxBytes)
        while (encoded == null) {
            // Even the lowest quality is too big: shrink and try again, but not forever.
            if (max(bitmap.width, bitmap.height) * SHRINK_FACTOR < InputLimits.MIN_LONG_SIDE) {
                throw UnreadableImageException()
            }
            bitmap = transform(bitmap, ExifInterface.ORIENTATION_NORMAL, SHRINK_FACTOR)
            encoded = encode(bitmap, limits.maxBytes)
        }
        bitmap.recycle()
        return ImageInput(encoded, MIME_JPEG)
    }

    private fun decodeSubsampled(bytes: ByteArray, maxLongSide: Int): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw UnreadableImageException()
        // Largest power-of-two subsampling that keeps the long side >= the target.
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxLongSide) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: throw UnreadableImageException()
    }

    private fun scaleToFit(bitmap: Bitmap, maxLongSide: Int): Float =
        (maxLongSide.toFloat() / max(bitmap.width, bitmap.height)).coerceAtMost(1f)

    /** Scales by [scale] and applies the EXIF [orientation] in one step; recycles [source]. */
    private fun transform(source: Bitmap, orientation: Int, scale: Float): Bitmap {
        val matrix = orientationMatrix(orientation).apply { postScale(scale, scale) }
        if (matrix.isIdentity) return source
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
            .also { if (it !== source) source.recycle() }
    }

    private fun orientationMatrix(orientation: Int) = Matrix().apply {
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(DEGREES_180)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { setRotate(DEGREES_90); postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(DEGREES_90)
            ExifInterface.ORIENTATION_TRANSVERSE -> { setRotate(-DEGREES_90); postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(-DEGREES_90)
            else -> Unit // A new Matrix is the identity.
        }
    }

    /** JPEG has no alpha: transparent pixels would turn black, so draw onto white first. */
    private fun onWhiteIfTransparent(bitmap: Bitmap): Bitmap {
        if (!bitmap.hasAlpha()) return bitmap
        val opaque = createBitmap(bitmap.width, bitmap.height)
        Canvas(opaque).apply {
            drawColor(Color.WHITE)
            drawBitmap(bitmap, 0f, 0f, null)
        }
        bitmap.recycle()
        return opaque
    }

    /** JPEG at the highest quality that fits [maxBytes], or null if none does. */
    private fun encode(bitmap: Bitmap, maxBytes: Long): ByteArray? =
        QUALITIES.asSequence()
            .map { quality -> jpeg(bitmap, quality) }
            .firstOrNull { it.size <= maxBytes }

    private fun jpeg(bitmap: Bitmap, quality: Int): ByteArray =
        ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()

    private companion object {
        const val MIME_JPEG = "image/jpeg"
        const val SHRINK_FACTOR = 0.75f
        const val DEGREES_90 = 90f
        const val DEGREES_180 = 180f
    }
}
