package com.sociallens.ai.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.media.ExifInterface
import android.net.Uri
import android.util.Size
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

class UnreadableImageException : IOException()

/**
 * Turns any picked image into a small upright JPEG before it leaves the phone. This saves data and
 * battery, bounds RAM use, and drops EXIF metadata such as the GPS position.
 */
class ImagePreparer(private val context: Context, private val io: CoroutineDispatcher) {

    suspend fun prepare(source: Uri, target: File, maxEdge: Int = MAX_EDGE): Unit = withContext(io) {
        val bitmap = decode(source, maxEdge)
        try {
            target.parentFile?.mkdirs()
            target.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        } finally {
            bitmap.recycle()
        }
    }

    private fun decode(source: Uri, maxEdge: Int): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open(source) { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw UnreadableImageException()

        // Decode at a reduced resolution; a 50 MP photo never sits in memory at full size.
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(Size(bounds.outWidth, bounds.outHeight), maxEdge)
        }
        val sampled = open(source) { BitmapFactory.decodeStream(it, null, options) }
            ?: throw UnreadableImageException()

        val scale = minOf(1f, maxEdge.toFloat() / max(sampled.width, sampled.height))
        val matrix = Matrix().apply {
            postScale(scale, scale)
            postConcat(orientation(source))
        }
        val area = matrix.mapRect(sampled.width, sampled.height)
        val result = Bitmap.createBitmap(area.width, area.height, Bitmap.Config.ARGB_8888)
        Canvas(result).apply {
            drawColor(Color.WHITE) // JPEG has no transparency.
            concat(matrix.apply { postTranslate(area.shiftX, area.shiftY) })
            drawBitmap(sampled, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        }
        sampled.recycle()
        return result
    }

    private fun <T> open(source: Uri, read: (InputStream) -> T): T = try {
        // Do not merge these lines: [read] may legitimately return null.
        val stream = context.contentResolver.openInputStream(source)
            ?: throw UnreadableImageException()
        stream.use(read)
    } catch (_: SecurityException) {
        throw UnreadableImageException()
    }

    private fun orientation(source: Uri): Matrix {
        val value = try {
            open(source) {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)
            }
        } catch (_: IOException) {
            1 // No EXIF block: the image is already upright.
        }
        return Matrix().apply {
            when (value) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> postScale(-1f, 1f)
                ExifInterface.ORIENTATION_ROTATE_180 -> postRotate(180f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> postScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> { postRotate(90f); postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_90 -> postRotate(90f)
                ExifInterface.ORIENTATION_TRANSVERSE -> { postRotate(270f); postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_270 -> postRotate(270f)
            }
        }
    }

    private class Area(val width: Int, val height: Int, val shiftX: Float, val shiftY: Float)

    private fun Matrix.mapRect(width: Int, height: Int): Area {
        val rect = RectF(0f, 0f, width.toFloat(), height.toFloat())
        mapRect(rect)
        return Area(
            rect.width().roundToInt().coerceAtLeast(1),
            rect.height().roundToInt().coerceAtLeast(1),
            -rect.left,
            -rect.top,
        )
    }

    companion object {
        /** More than the hash (32 px) and CLIP (224 px) need, and enough for a clear stored copy. */
        const val MAX_EDGE = 1600

        /** Largest power of two that keeps the long edge at or above [maxEdge]. */
        internal fun sampleSize(size: Size, maxEdge: Int): Int {
            var sample = 1
            while (max(size.width, size.height) / (sample * 2) >= maxEdge) sample *= 2
            return sample
        }
    }
}
