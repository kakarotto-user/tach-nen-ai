package com.tachnen.app.data

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.tachnen.app.core.OutputFileNaming
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SavedImageResult(
    val uri: Uri,
    val fileName: String,
    val folderDisplayPath: String
)

/**
 * Saves lossless transparent PNG files directly into the phone Gallery under Pictures/TachNen.
 * Uses scoped MediaStore on Android 10+ (zero storage permissions needed) and legacy public
 * Pictures directory + MediaScanner on Android 8-9.
 */
object GallerySaver {

    const val GALLERY_SUBFOLDER = "TachNen"
    const val DISPLAY_FOLDER_PATH = "Pictures/$GALLERY_SUBFOLDER"

    suspend fun savePngFileToGallery(
        context: Context,
        pngFile: File,
        sourceName: String?,
        batchIndex: Int? = null
    ): SavedImageResult = withContext(Dispatchers.IO) {
        if (!pngFile.exists()) {
            throw IOException("Tệp ảnh đã tách không còn tồn tại trong bộ nhớ đệm.")
        }

        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val outputFileName = OutputFileNaming.buildPngFileName(
            sourceName = sourceName,
            timestamp = timestamp,
            batchIndex = batchIndex
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveWithMediaStore(context, pngFile, outputFileName)
        } else {
            saveToLegacyPictures(context, pngFile, outputFileName)
        }
    }

    private fun saveWithMediaStore(
        context: Context,
        pngFile: File,
        outputFileName: String
    ): SavedImageResult {
        val resolver = context.contentResolver
        val contentValues = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, outputFileName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(
                MediaStore.Images.Media.RELATIVE_PATH,
                "${Environment.DIRECTORY_PICTURES}/$GALLERY_SUBFOLDER"
            )
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }

        val imageUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)
            ?: throw IOException("Không thể tạo ảnh mới trong Thư viện.")

        try {
            resolver.openOutputStream(imageUri)?.use { outputStream ->
                FileInputStream(pngFile).use { inputStream ->
                    inputStream.copyTo(outputStream)
                }
            } ?: throw IOException("Không thể ghi dữ liệu PNG vào Thư viện.")

            val publishValues = ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING, 0)
            }
            resolver.update(imageUri, publishValues, null, null)

            return SavedImageResult(
                uri = imageUri,
                fileName = outputFileName,
                folderDisplayPath = DISPLAY_FOLDER_PATH
            )
        } catch (e: Exception) {
            resolver.delete(imageUri, null, null)
            throw e
        }
    }

    @Suppress("DEPRECATION")
    private fun saveToLegacyPictures(
        context: Context,
        pngFile: File,
        outputFileName: String
    ): SavedImageResult {
        val picturesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
        val outputDir = File(picturesDir, GALLERY_SUBFOLDER)
        if (!outputDir.exists() && !outputDir.mkdirs()) {
            throw IOException("Không thể tạo thư mục Pictures/$GALLERY_SUBFOLDER.")
        }

        val targetFile = File(outputDir, outputFileName)
        FileInputStream(pngFile).use { input ->
            FileOutputStream(targetFile).use { output ->
                input.copyTo(output)
            }
        }

        MediaScannerConnection.scanFile(
            context,
            arrayOf(targetFile.absolutePath),
            arrayOf("image/png"),
            null
        )

        return SavedImageResult(
            uri = Uri.fromFile(targetFile),
            fileName = outputFileName,
            folderDisplayPath = DISPLAY_FOLDER_PATH
        )
    }
}
