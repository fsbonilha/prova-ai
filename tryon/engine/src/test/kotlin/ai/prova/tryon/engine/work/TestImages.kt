package ai.prova.tryon.engine.work

import androidx.core.graphics.createBitmap
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.random.Random

/** Real JPEGs for tests, optionally with EXIF that must never be uploaded. */
object TestImages {
    const val CAMERA_MAKE = "SecretPhoneMaker"

    /** A noisy (hard to compress) JPEG of the given size. */
    fun jpeg(width: Int, height: Int, seed: Int = 1): ByteArray {
        val random = Random(seed)
        val pixels = IntArray(width * height) { random.nextInt() or (0xFF shl 24) }
        val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()
    }

    /** [jpeg] plus GPS position, camera make and an orientation tag. */
    fun jpegWithExif(width: Int, height: Int, orientation: Int, dir: File): ByteArray {
        val file = File(dir, "exif-${System.nanoTime()}.jpg")
        file.writeBytes(jpeg(width, height))
        ExifInterface(file.path).apply {
            setAttribute(ExifInterface.TAG_MAKE, CAMERA_MAKE)
            setLatLong(-23.5505, -46.6333)
            setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
            saveAttributes()
        }
        return file.readBytes().also { file.delete() }
    }

    /**
     * A blue [width]×[height] JPEG with a red square in its top-left corner, tagged with
     * the EXIF [orientation], so tests can see where that corner ends up.
     */
    fun markedJpeg(width: Int, height: Int, orientation: Int, dir: File): ByteArray {
        val bitmap = createBitmap(width, height)
        Canvas(bitmap).apply {
            drawColor(Color.BLUE)
            drawRect(0f, 0f, width / 4f, height / 4f, Paint().apply { color = Color.RED })
        }
        val file = File(dir, "marked-${System.nanoTime()}.jpg")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        ExifInterface(file.path).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
            saveAttributes()
        }
        return file.readBytes().also { file.delete() }
    }

    /** A PNG that is fully transparent except for a red square in the middle (a garment cutout). */
    fun transparentPng(size: Int): ByteArray {
        val bitmap = createBitmap(size, size)
        val red = Paint().apply { color = Color.RED }
        Canvas(bitmap).drawRect(size / 4f, size / 4f, size * 3 / 4f, size * 3 / 4f, red)
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    fun decode(bytes: ByteArray): Bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)

    fun size(bytes: ByteArray): Pair<Int, Int> {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        return options.outWidth to options.outHeight
    }

    fun exif(bytes: ByteArray) = ExifInterface(ByteArrayInputStream(bytes))
}
