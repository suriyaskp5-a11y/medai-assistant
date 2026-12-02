package com.medai.assistant.data.local

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Everything image-related that must stay on the phone:
 *  - temp files for the camera / crop steps
 *  - EXIF-aware decoding (fixes sideways camera photos)
 *  - permanent private copies of images that belong to saved chats
 */
@Singleton
class ImageProcessor @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val tmpDir get() = File(context.cacheDir, "camera").apply { mkdirs() }
    private val savedDir get() = File(context.filesDir, "chat_images").apply { mkdirs() }

    /** Empty temp file + content:// URI for the system camera to write into. */
    fun createCameraTarget(): Uri {
        val file = File(tmpDir, "capture_${System.currentTimeMillis()}.jpg")
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    /** file:// URI where uCrop writes its cropped result. */
    fun createCropTarget(): Uri =
        Uri.fromFile(File(tmpDir, "crop_${System.currentTimeMillis()}.jpg"))

    /** (API < 28 only) Reads the EXIF orientation and returns the rotation/flip needed to display upright. */
    private fun exifMatrix(uri: Uri): Matrix {
        val matrix = Matrix()
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val orientation = ExifInterface(input).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
                when (orientation) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
                    ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
                    ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
                    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
                    ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
                    ExifInterface.ORIENTATION_TRANSPOSE -> {
                        matrix.postRotate(90f); matrix.postScale(-1f, 1f)
                    }
                    ExifInterface.ORIENTATION_TRANSVERSE -> {
                        matrix.postRotate(270f); matrix.postScale(-1f, 1f)
                    }
                }
            }
        } catch (_: Exception) {
            // No / unreadable EXIF -> treat as upright
        }
        return matrix
    }

    /**
     * Decode [uri] upright (EXIF-corrected) with its longest side <= [maxSide].
     * Returns null if the image cannot be decoded (corrupt file, out of memory, ...).
     *
     * The full-size bitmap is never allocated: the decoder is asked for a reduced size up front
     * (ImageDecoder.setTargetSampleSize on API 28+, BitmapFactory inSampleSize below that), so a
     * 48 MP photo costs a few MB instead of ~190 MB. The caller owns the returned bitmap.
     */
    suspend fun decodeUpright(uri: Uri, maxSide: Int = 1280): Bitmap? = withContext(Dispatchers.IO) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) decodeWithImageDecoder(uri, maxSide)
            else decodeWithBitmapFactory(uri, maxSide)
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null   // low-end phone: fail gracefully instead of crashing the app
        }
    }

    /** API 28+: ImageDecoder applies EXIF orientation itself and decodes straight to a small size. */
    @RequiresApi(Build.VERSION_CODES.P)
    private fun decodeWithImageDecoder(uri: Uri, maxSide: Int): Bitmap {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            // Software bitmap: hardware bitmaps cannot be compress()ed or read by ML Kit.
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = maxOf(info.size.width, info.size.height)
            // Sample size is orientation-independent; result lands in [maxSide, 2*maxSide).
            decoder.setTargetSampleSize((longest / maxSide).coerceAtLeast(1))
        }
        return scaleDownTo(decoded, maxSide)
    }

    /** API 26-27: bounds pass -> inSampleSize decode -> one matrix pass for EXIF + exact scale. */
    private fun decodeWithBitmapFactory(uri: Uri, maxSide: Int): Bitmap? {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (longest / (sample * 2) >= maxSide) sample *= 2

        val raw = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null

        val matrix = exifMatrix(uri)
        val scale = maxSide.toFloat() / maxOf(raw.width, raw.height)
        if (scale < 1f) matrix.postScale(scale, scale)
        if (matrix.isIdentity) return raw

        val result = try {
            Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
        } catch (e: Throwable) {
            raw.recycle()      // do not leak the decoded bitmap if the transform fails (e.g. OOM)
            throw e
        }
        if (result !== raw) raw.recycle()
        return result
    }

    /** Exact down-scale to [maxSide]; recycles the input when a new bitmap is produced. */
    private fun scaleDownTo(bitmap: Bitmap, maxSide: Int): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= maxSide) return bitmap
        val scale = maxSide.toFloat() / longest
        val scaled = try {
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1),
                true
            )
        } catch (e: Throwable) {
            bitmap.recycle()
            throw e
        }
        if (scaled !== bitmap) bitmap.recycle()
        return scaled
    }

    /** Upright, down-scaled JPEG bytes ready for OCR / upload to the AI. */
    suspend fun toUprightJpeg(uri: Uri, maxSide: Int = 1280, quality: Int = 85): ByteArray? =
        withContext(Dispatchers.IO) {
            val bitmap = decodeUpright(uri, maxSide) ?: return@withContext null
            try {
                ByteArrayOutputStream().use { out ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
                    out.toByteArray()
                }
            } finally {
                bitmap.recycle()   // always release native pixel memory, even if compress throws
            }
        }

    /**
     * Stores an upright, compressed copy in private app storage so the picture stays
     * visible in history forever (camera / gallery URIs are temporary). Returns its path.
     */
    suspend fun saveToPrivateStorage(uri: Uri): String? = withContext(Dispatchers.IO) {
        val bytes = toUprightJpeg(uri, maxSide = 1600, quality = 88) ?: return@withContext null
        val file = File(savedDir, "img_${UUID.randomUUID()}.jpg")
        file.writeBytes(bytes)
        file.absolutePath
    }

    fun deleteImages(paths: List<String>) {
        paths.forEach { runCatching { File(it).delete() } }
    }

    /** Remove temp camera/crop files. */
    fun clearTemp() {
        tmpDir.listFiles()?.forEach { runCatching { it.delete() } }
    }
}
