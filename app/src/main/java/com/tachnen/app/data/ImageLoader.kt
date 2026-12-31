package com.tachnen.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.provider.OpenableColumns
import androidx.exifinterface.media.ExifInterface
import com.tachnen.app.core.SampleSizeCalculator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

data class LoadedImage(
    val bitmap: Bitmap,
    val displayName: String?
)

/**
 * Safely decodes gallery URIs into properly EXIF-rotated ARGB_8888 bitmaps without OOM.
 */
object ImageLoader {

    const val DEFAULT_MAX_PROCESSING_SIDE = 2048
    const val DEFAULT_PREVIEW_MAX_SIDE = 1080

    suspend fun loadBitmap(
        context: Context,
        uri: Uri,
        maxSide: Int = DEFAULT_MAX_PROCESSING_SIDE
    ): LoadedImage = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val displayName = queryDisplayName(context, uri)

        val boundsOptions = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOptions)
        } ?: throw IOException("Không thể mở ảnh từ thư viện.")

        val srcWidth = boundsOptions.outWidth
        val srcHeight = boundsOptions.outHeight
        if (srcWidth <= 0 || srcHeight <= 0) {
            throw IOException("Định dạng ảnh không hợp lệ hoặc tệp bị lỗi.")
        }

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = SampleSizeCalculator.calculateInSampleSize(srcWidth, srcHeight, maxSide)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }

        val decoded = resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOptions)
        } ?: throw IOException("Không thể giải mã ảnh.")

        val oriented = applyExifOrientation(context, uri, decoded)
        if (oriented !== decoded) {
            decoded.recycle()
        }

        val finalBitmap = scaleDownIfNeeded(oriented, maxSide)
        if (finalBitmap !== oriented) {
            oriented.recycle()
        }

        val argbBitmap = if (finalBitmap.config != Bitmap.Config.ARGB_8888) {
            val copy = finalBitmap.copy(Bitmap.Config.ARGB_8888, false)
            finalBitmap.recycle()
            copy
        } else {
            finalBitmap
        }

        LoadedImage(bitmap = argbBitmap, displayName = displayName)
    }

    fun scaleDownIfNeeded(source: Bitmap, maxSide: Int): Bitmap {
        val (targetW, targetH) = SampleSizeCalculator.calculateTargetSize(
            srcWidth = source.width,
            srcHeight = source.height,
            maxSide = maxSide
        )
        if (targetW == source.width && targetH == source.height) {
            return source
        }
        return Bitmap.createScaledBitmap(source, targetW, targetH, true)
    }

    private fun applyExifOrientation(context: Context, uri: Uri, bitmap: Bitmap): Bitmap {
        val orientation = try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }

        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
    }
}
