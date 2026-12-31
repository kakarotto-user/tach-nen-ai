package com.tachnen.app.data

import android.content.Context
import android.graphics.Bitmap
import com.google.android.gms.common.moduleinstall.InstallStatusListener
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenter
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import com.tachnen.app.core.MaskFeathering
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.Closeable
import kotlin.coroutines.resume

sealed interface ModelStatus {
    data object Checking : ModelStatus
    data class Downloading(val progressPercent: Int?) : ModelStatus
    data object Ready : ModelStatus
    data class Error(val message: String) : ModelStatus
}

/**
 * On-device background removal powered by Google ML Kit Subject Segmentation.
 * Downloads the unbundled model once via Google Play services, then runs 100% offline.
 */
class BackgroundRemover(private val context: Context) : Closeable {

    private val segmenter: SubjectSegmenter = SubjectSegmentation.getClient(
        SubjectSegmenterOptions.Builder()
            .enableForegroundConfidenceMask()
            .enableForegroundBitmap()
            .build()
    )

    private val moduleInstallClient by lazy { ModuleInstall.getClient(context) }

    /**
     * Checks whether the ML Kit Subject Segmentation module is already installed on the device.
     * If not, requests an urgent download via Google Play services and reports progress.
     */
    suspend fun ensureModelReady(onStatusChange: (ModelStatus) -> Unit): Boolean {
        onStatusChange(ModelStatus.Checking)
        return try {
            val availability = moduleInstallClient
                .areModulesAvailable(segmenter)
                .await()

            if (availability.areModulesAvailable()) {
                onStatusChange(ModelStatus.Ready)
                return true
            }

            onStatusChange(ModelStatus.Downloading(progressPercent = null))
            val installed = requestUrgentInstall(onStatusChange)
            if (installed) {
                onStatusChange(ModelStatus.Ready)
            }
            installed
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onStatusChange(
                ModelStatus.Error(
                    "Không thể tải mô hình AI tách nền. Hãy kiểm tra kết nối mạng và Google Play Services (${e.localizedMessage ?: "lỗi không xác định"})."
                )
            )
            false
        }
    }

    private suspend fun requestUrgentInstall(
        onStatusChange: (ModelStatus) -> Unit
    ): Boolean = suspendCancellableCoroutine { continuation ->
        var listenerRef: InstallStatusListener? = null

        fun finish(success: Boolean, errorMessage: String? = null) {
            listenerRef?.let { moduleInstallClient.unregisterListener(it) }
            listenerRef = null
            if (!success && errorMessage != null) {
                onStatusChange(ModelStatus.Error(errorMessage))
            }
            if (continuation.isActive) {
                continuation.resume(success)
            }
        }

        val listener = InstallStatusListener { update ->
            val progressInfo = update.progressInfo
            val percent = if (progressInfo != null && progressInfo.totalBytesToDownload > 0) {
                ((progressInfo.bytesDownloaded * 100L) / progressInfo.totalBytesToDownload)
                    .toInt()
                    .coerceIn(0, 100)
            } else {
                null
            }

            when (update.installState) {
                ModuleInstallStatusUpdate.InstallState.STATE_PENDING,
                ModuleInstallStatusUpdate.InstallState.STATE_DOWNLOADING,
                ModuleInstallStatusUpdate.InstallState.STATE_INSTALLING -> {
                    onStatusChange(ModelStatus.Downloading(percent))
                }

                ModuleInstallStatusUpdate.InstallState.STATE_COMPLETED -> {
                    finish(true)
                }

                ModuleInstallStatusUpdate.InstallState.STATE_CANCELED -> {
                    finish(false, "Quá trình tải mô hình AI đã bị hủy. Bấm thử lại để tải.")
                }

                ModuleInstallStatusUpdate.InstallState.STATE_FAILED -> {
                    finish(
                        false,
                        "Tải mô hình AI thất bại (mã ${update.errorCode}). Vui lòng kiểm tra Wi-Fi/4G và thử lại."
                    )
                }
            }
        }
        listenerRef = listener

        continuation.invokeOnCancellation {
            listenerRef?.let { moduleInstallClient.unregisterListener(it) }
            listenerRef = null
        }

        val request = ModuleInstallRequest.newBuilder()
            .addApi(segmenter)
            .setListener(listener)
            .build()

        moduleInstallClient.installModules(request)
            .addOnSuccessListener { response ->
                if (response.areModulesAlreadyInstalled()) {
                    finish(true)
                }
            }
            .addOnFailureListener { e ->
                finish(
                    false,
                    "Không thể khởi tạo tải mô hình AI: ${e.localizedMessage ?: "vui lòng thử lại"}"
                )
            }
    }

    /**
     * Removes the background of [sourceBitmap] and returns a transparent ARGB_8888 PNG-ready bitmap.
     * When [autoCrop] is true, trims excess transparent borders with safe padding.
     */
    suspend fun removeBackground(
        sourceBitmap: Bitmap,
        autoCrop: Boolean = false
    ): Bitmap = withContext(Dispatchers.Default) {
        val inputImage = InputImage.fromBitmap(sourceBitmap, 0)
        val result = segmenter.process(inputImage).await()

        val width = sourceBitmap.width
        val height = sourceBitmap.height
        val pixelCount = width * height

        val confidenceBuffer = result.foregroundConfidenceMask?.also { it.rewind() }
        val cutoutBitmap = if (confidenceBuffer != null && confidenceBuffer.remaining() >= pixelCount) {
            val mask = FloatArray(pixelCount)
            confidenceBuffer.get(mask)

            val sourcePixels = IntArray(pixelCount)
            sourceBitmap.getPixels(sourcePixels, 0, width, 0, 0, width, height)

            val maskedPixels = MaskFeathering.applyConfidenceMask(
                sourcePixels = sourcePixels,
                mask = mask
            )

            if (!MaskFeathering.hasVisibleForeground(maskedPixels)) {
                throw IllegalStateException("Không nhận diện được chủ thể rõ ràng trong ảnh này.")
            }

            if (autoCrop) {
                val bounds = MaskFeathering.findNonTransparentBounds(
                    pixels = maskedPixels,
                    width = width,
                    height = height,
                    padding = (minOf(width, height) * 0.02f).toInt().coerceIn(8, 32)
                )
                if (bounds != null && (bounds.width < width || bounds.height < height)) {
                    val croppedPixels = IntArray(bounds.width * bounds.height)
                    for (row in 0 until bounds.height) {
                        System.arraycopy(
                            maskedPixels,
                            (bounds.top + row) * width + bounds.left,
                            croppedPixels,
                            row * bounds.width,
                            bounds.width
                        )
                    }
                    createTransparentBitmap(croppedPixels, bounds.width, bounds.height)
                } else {
                    createTransparentBitmap(maskedPixels, width, height)
                }
            } else {
                createTransparentBitmap(maskedPixels, width, height)
            }
        } else {
            val fallback = result.foregroundBitmap
                ?: throw IllegalStateException("Không nhận được kết quả tách nền từ ML Kit.")
            fallback.copy(Bitmap.Config.ARGB_8888, true).apply { setHasAlpha(true) }
        }

        cutoutBitmap
    }

    private fun createTransparentBitmap(pixels: IntArray, width: Int, height: Int): Bitmap {
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            setHasAlpha(true)
            setPixels(pixels, 0, width, 0, 0, width, height)
        }
    }

    override fun close() {
        segmenter.close()
    }
}
