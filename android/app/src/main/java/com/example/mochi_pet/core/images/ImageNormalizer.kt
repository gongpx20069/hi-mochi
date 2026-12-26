package com.example.mochi_pet.core.images

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import com.example.mochi_pet.core.agent.tool.ModelImageAttachment
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import kotlin.math.min

data class NormalizedImage(val image: ModelImageAttachment, val width: Int, val height: Int)

/** Shared transport policy; callers retain ownership of authorization and storage. */
object ImageNormalizer {
    const val COMPRESSION_THRESHOLD = 1024 * 1024
    const val MAX_MODEL_BYTES = 2 * 1024 * 1024
    const val MAX_INPUT_BYTES = 20 * 1024 * 1024
    const val MAX_DIMENSION = 2048

    fun read(input: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (output.size() + count > MAX_INPUT_BYTES) throw IOException("Image exceeds the 20 MiB input limit.")
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    internal data class Decoded(val bitmap: Bitmap, val type: String, val unchanged: Boolean)

    internal fun decode(bytes: ByteArray, maxDimension: Int): Decoded {
        require(maxDimension in 1..MAX_DIMENSION)
        require(bytes.isNotEmpty() && bytes.size <= MAX_INPUT_BYTES) { "Invalid image size." }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        require(bounds.outMimeType in setOf("image/jpeg", "image/png", "image/webp") &&
            bounds.outWidth in 1..32768 && bounds.outHeight in 1..32768 &&
            bounds.outWidth.toLong() * bounds.outHeight <= 100_000_000L) { "Unsupported or invalid image." }
        val exif = ExifInterface(bytes.inputStream())
        val rotation = exif.rotationDegrees
        val flipped = exif.isFlipped
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxDimension) sample *= 2
        var bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw IOException("Image could not be decoded.")
        var decoded = false
        try {
            val scale = min(1f, maxDimension.toFloat() / maxOf(bitmap.width, bitmap.height))
            if (scale < 1f || rotation != 0 || flipped) {
                val transform = Matrix().apply {
                    if (flipped) postScale(-1f, 1f)
                    postRotate(rotation.toFloat())
                    postScale(scale, scale)
                }
                val transformed = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, transform, true)
                if (transformed !== bitmap) {
                    bitmap.recycle()
                    bitmap = transformed
                }
            }
            val unchanged = sample == 1 && scale == 1f && rotation == 0 && !flipped
            decoded = true
            return Decoded(bitmap, bounds.outMimeType, unchanged)
        } finally {
            if (!decoded) bitmap.recycle()
        }
    }

    fun normalize(bytes: ByteArray): NormalizedImage {
        val (bitmap, type, unchanged) = decode(bytes, MAX_DIMENSION)
        try {
            val cleaned = if (unchanged && type != "image/webp") stripMetadata(bytes, type) else null
            val mime: String
            val encoded: ByteArray
            if (cleaned != null && bytes.size <= COMPRESSION_THRESHOLD) {
                mime = type
                encoded = cleaned
            } else if (type == "image/png" || bitmap.hasAlpha()) {
                mime = "image/png"
                encoded = encode(bitmap, Bitmap.CompressFormat.PNG, 100).let {
                    if (cleaned != null && cleaned.size < it.size) cleaned else it
                }
            } else {
                mime = "image/jpeg"
                encoded = listOf(90, 85, 80).firstNotNullOfOrNull { quality ->
                    encode(bitmap, Bitmap.CompressFormat.JPEG, quality).takeIf { it.size <= MAX_MODEL_BYTES }
                }?.let { if (cleaned != null && cleaned.size < it.size) cleaned else it }
                    ?: throw IOException("Image is too large. Choose a smaller image.")
            }
            if (encoded.size > MAX_MODEL_BYTES) throw IOException("Image is too large. Choose a smaller image.")
            return NormalizedImage(ModelImageAttachment(mime, encoded), bitmap.width, bitmap.height)
        } finally {
            bitmap.recycle()
        }
    }

    private fun encode(bitmap: Bitmap, format: Bitmap.CompressFormat, quality: Int): ByteArray =
        ByteArrayOutputStream().use {
            check(bitmap.compress(format, quality, it)) { "Image compression failed." }
            it.toByteArray()
        }

    // Keep the compressed pixels intact when no resizing/reorientation is needed.
    private fun stripMetadata(bytes: ByteArray, mime: String): ByteArray = ByteArrayOutputStream().use { output ->
        if (mime == "image/jpeg") {
            output.write(bytes, 0, 2)
            var offset = 2
            while (offset < bytes.size) {
                require(offset + 3 < bytes.size && bytes[offset].toInt() and 255 == 255) { "Invalid JPEG." }
                val marker = bytes[offset + 1].toInt() and 255
                if (marker == 0xda || marker == 0xd9) {
                    output.write(bytes, offset, bytes.size - offset)
                    break
                }
                val length = ((bytes[offset + 2].toInt() and 255) shl 8) or (bytes[offset + 3].toInt() and 255)
                require(length >= 2 && offset + 2 + length <= bytes.size) { "Invalid JPEG segment." }
                val colorProfile = marker == 0xe2 && length >= 14 &&
                    String(bytes, offset + 4, 12, Charsets.US_ASCII) == "ICC_PROFILE\u0000"
                val colorTransform = marker == 0xee && length == 14 &&
                    String(bytes, offset + 4, 5, Charsets.US_ASCII) == "Adobe"
                if (colorProfile || colorTransform || (marker !in 0xe1..0xef && marker != 0xfe)) {
                    output.write(bytes, offset, length + 2)
                }
                offset += length + 2
            }
        } else {
            output.write(bytes, 0, 8)
            var offset = 8
            while (offset < bytes.size) {
                require(offset + 12 <= bytes.size) { "Invalid PNG." }
                var length = 0L
                repeat(4) { length = (length shl 8) or (bytes[offset + it].toLong() and 255) }
                require(length <= bytes.size - offset - 12) { "Invalid PNG chunk." }
                val type = String(bytes, offset + 4, 4, Charsets.US_ASCII)
                val count = length.toInt() + 12
                if (type in setOf("IHDR", "PLTE", "IDAT", "IEND", "tRNS", "gAMA", "cHRM", "sRGB", "iCCP", "sBIT")) {
                    output.write(bytes, offset, count)
                }
                offset += count
            }
        }
        output.toByteArray()
    }
}
