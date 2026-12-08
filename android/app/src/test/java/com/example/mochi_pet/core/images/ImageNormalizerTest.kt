package com.example.mochi_pet.core.images

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.util.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImageNormalizerTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun `small JPEG and text PNG retain compressed pixels`() {
        for (format in listOf(Bitmap.CompressFormat.JPEG, Bitmap.CompressFormat.PNG)) {
            val bytes = image(320, 200, format)
            val normalized = ImageNormalizer.normalize(bytes)
            assertArrayEquals(bytes, normalized.image.bytes)
            assertEquals(320, normalized.width)
            assertEquals(200, normalized.height)
        }
    }

    @Test fun `pixel limit applies even to highly compressed small images`() {
        val bytes = image(8192, 32, Bitmap.CompressFormat.PNG)
        assertTrue(bytes.size < ImageNormalizer.COMPRESSION_THRESHOLD)
        val result = ImageNormalizer.normalize(bytes)
        assertTrue(result.width <= 2048)
        assertTrue(result.height > 0)
        assertEquals("image/png", result.image.mimeType)
    }

    @Test fun `large photos are optimized without exceeding transport budget`() {
        val bitmap = Bitmap.createBitmap(1024, 1024, Bitmap.Config.ARGB_8888)
        val random = Random(42)
        val pixels = IntArray(1024 * 1024) { random.nextInt() or Color.BLACK }
        bitmap.setPixels(pixels, 0, 1024, 0, 0, 1024, 1024)
        bitmap.setHasAlpha(false)
        val source = encode(bitmap, Bitmap.CompressFormat.JPEG)
        bitmap.recycle()
        assertTrue(source.size > ImageNormalizer.COMPRESSION_THRESHOLD)
        val result = ImageNormalizer.normalize(source)
        assertTrue(result.image.bytes.size < source.size)
        assertTrue(result.image.bytes.size <= ImageNormalizer.MAX_MODEL_BYTES)
        assertEquals(1024, result.width)
    }

    @Test fun `orientation is applied and location metadata is removed`() {
        val file = temporary.newFile("orientation.jpg")
        file.writeBytes(image(320, 200, Bitmap.CompressFormat.JPEG))
        ExifInterface(file).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            setLatLong(0.0, 0.0)
            setAttribute(ExifInterface.TAG_USER_COMMENT, "synthetic metadata")
            saveAttributes()
        }
        val result = ImageNormalizer.normalize(file.readBytes())
        assertEquals(200, result.width)
        assertEquals(320, result.height)
        val exif = ExifInterface(result.image.bytes.inputStream())
        assertNull(exif.latLong)
        assertNull(exif.getAttribute(ExifInterface.TAG_USER_COMMENT))
        assertEquals(0, exif.rotationDegrees)
    }

    @Test fun `metadata removal does not require recompressing a small JPEG`() {
        val original = image(320, 200, Bitmap.CompressFormat.JPEG)
        val file = temporary.newFile("metadata.jpg")
        file.writeBytes(original)
        ExifInterface(file).apply { setLatLong(0.0, 0.0); saveAttributes() }
        val result = ImageNormalizer.normalize(file.readBytes())
        assertNull(ExifInterface(result.image.bytes.inputStream()).latLong)
        assertArrayEquals(original, result.image.bytes)
    }

    @Test fun `malformed and unsupported content is rejected`() {
        for (bytes in listOf(byteArrayOf(), "<svg/>".toByteArray(), byteArrayOf(1, 2, 3))) {
            assertTrue(runCatching { ImageNormalizer.normalize(bytes) }.isFailure)
        }
        assertFalse(runCatching { ImageNormalizer.read(ByteArray(ImageNormalizer.MAX_INPUT_BYTES + 1).inputStream()) }.isSuccess)
    }

    private fun image(width: Int, height: Int, format: Bitmap.CompressFormat): ByteArray =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).let { bitmap ->
            try {
                bitmap.eraseColor(Color.WHITE)
                bitmap.setHasAlpha(false)
                encode(bitmap, format)
            } finally { bitmap.recycle() }
        }

    private fun encode(bitmap: Bitmap, format: Bitmap.CompressFormat) = ByteArrayOutputStream().use {
        check(bitmap.compress(format, 100, it))
        it.toByteArray()
    }
}
