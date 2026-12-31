package com.tachnen.app.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tachnen.app.core.BatchProgress
import com.tachnen.app.data.BackgroundRemover
import com.tachnen.app.data.GallerySaver
import com.tachnen.app.data.ImageLoader
import com.tachnen.app.data.ModelStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

enum class ItemStatus {
    PENDING,
    PROCESSING,
    DONE,
    ERROR
}

data class PhotoCutoutItem(
    val id: String = UUID.randomUUID().toString(),
    val sourceUri: Uri,
    val displayName: String? = null,
    val status: ItemStatus = ItemStatus.PENDING,
    val originalPreview: Bitmap? = null,
    val cutoutPreview: Bitmap? = null,
    val cutoutPngFile: File? = null,
    val outputWidth: Int = 0,
    val outputHeight: Int = 0,
    val isSaved: Boolean = false,
    val savedUri: Uri? = null,
    val errorMessage: String? = null
)

data class MainUiState(
    val modelStatus: ModelStatus = ModelStatus.Checking,
    val items: List<PhotoCutoutItem> = emptyList(),
    val selectedIndex: Int = 0,
    val showOriginal: Boolean = false,
    val autoCrop: Boolean = false,
    val isSaving: Boolean = false,
    val snackbarMessage: String? = null
) {
    val selectedItem: PhotoCutoutItem?
        get() = items.getOrNull(selectedIndex)

    val batchProgress: BatchProgress
        get() = BatchProgress(
            total = items.size,
            done = items.count { it.status == ItemStatus.DONE },
            processing = items.count { it.status == ItemStatus.PROCESSING },
            failed = items.count { it.status == ItemStatus.ERROR },
            saved = items.count { it.isSaved }
        )
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val backgroundRemover = BackgroundRemover(appContext)
    private val cutoutCacheDir: File = File(appContext.cacheDir, "cutouts").apply { mkdirs() }

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private var queueJob: Job? = null

    init {
        cleanStaleCache()
        checkAndDownloadModel()
    }

    fun checkAndDownloadModel() {
        viewModelScope.launch {
            val ready = backgroundRemover.ensureModelReady { status ->
                _uiState.update { it.copy(modelStatus = status) }
            }
            if (ready && _uiState.value.items.any { it.status == ItemStatus.PENDING }) {
                startProcessingQueue()
            }
        }
    }

    fun onImagesPicked(uris: List<Uri>) {
        if (uris.isEmpty()) return

        val newItems = uris.map { uri -> PhotoCutoutItem(sourceUri = uri) }
        _uiState.update { state ->
            val wasEmpty = state.items.isEmpty()
            val updated = state.items + newItems
            state.copy(
                items = updated,
                selectedIndex = if (wasEmpty) 0 else state.items.size,
                showOriginal = false
            )
        }
        startProcessingQueue()
    }

    fun selectItem(index: Int) {
        _uiState.update { state ->
            if (index in state.items.indices) {
                state.copy(selectedIndex = index, showOriginal = false)
            } else {
                state
            }
        }
    }

    fun setShowOriginal(show: Boolean) {
        _uiState.update { it.copy(showOriginal = show) }
    }

    fun setAutoCrop(enabled: Boolean) {
        if (_uiState.value.autoCrop == enabled) return
        queueJob?.cancel()
        queueJob = null
        _uiState.update { state ->
            val resetItems = state.items.map { item ->
                item.cutoutPngFile?.delete()
                item.copy(
                    status = ItemStatus.PENDING,
                    cutoutPreview = null,
                    cutoutPngFile = null,
                    outputWidth = 0,
                    outputHeight = 0,
                    isSaved = false,
                    savedUri = null,
                    errorMessage = null
                )
            }
            state.copy(
                autoCrop = enabled,
                items = resetItems,
                showOriginal = false
            )
        }
        startProcessingQueue()
    }

    fun retryItem(id: String) {
        _uiState.update { state ->
            state.copy(
                items = state.items.map { item ->
                    if (item.id == id) {
                        item.copy(status = ItemStatus.PENDING, errorMessage = null)
                    } else {
                        item
                    }
                }
            )
        }
        startProcessingQueue()
    }

    fun removeItem(id: String) {
        _uiState.update { state ->
            val target = state.items.find { it.id == id }
            target?.let { releaseItemFiles(it) }
            val remaining = state.items.filterNot { it.id == id }
            val newIndex = when {
                remaining.isEmpty() -> 0
                state.selectedIndex >= remaining.size -> remaining.lastIndex
                else -> state.selectedIndex
            }
            state.copy(
                items = remaining,
                selectedIndex = newIndex,
                showOriginal = false
            )
        }
    }

    fun clearAll() {
        queueJob?.cancel()
        queueJob = null
        _uiState.value.items.forEach { releaseItemFiles(it) }
        _uiState.update {
            it.copy(
                items = emptyList(),
                selectedIndex = 0,
                showOriginal = false,
                isSaving = false
            )
        }
    }

    fun consumeSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    fun saveSelected() {
        val current = _uiState.value.selectedItem ?: return
        val pngFile = current.cutoutPngFile
        if (current.status != ItemStatus.DONE || pngFile == null) {
            postMessage("Ảnh này chưa tách nền xong.")
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            try {
                val saved = GallerySaver.savePngFileToGallery(
                    context = appContext,
                    pngFile = pngFile,
                    sourceName = current.displayName
                )
                _uiState.update { state ->
                    state.copy(
                        isSaving = false,
                        items = state.items.map { item ->
                            if (item.id == current.id) {
                                item.copy(isSaved = true, savedUri = saved.uri)
                            } else {
                                item
                            }
                        },
                        snackbarMessage = "Đã lưu PNG vào ${saved.folderDisplayPath}"
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        snackbarMessage = "Lưu ảnh thất bại: ${e.localizedMessage ?: "lỗi không xác định"}"
                    )
                }
            }
        }
    }

    fun saveAll() {
        val doneItems = _uiState.value.items.filter {
            it.status == ItemStatus.DONE && it.cutoutPngFile != null
        }
        if (doneItems.isEmpty()) {
            postMessage("Chưa có ảnh nào tách nền xong để lưu.")
            return
        }

        val itemsToSave = doneItems.filterNot { it.isSaved }.ifEmpty { doneItems }

        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            var successCount = 0
            val savedMap = mutableMapOf<String, Uri>()

            itemsToSave.forEachIndexed { index, item ->
                val pngFile = item.cutoutPngFile ?: return@forEachIndexed
                try {
                    val saved = GallerySaver.savePngFileToGallery(
                        context = appContext,
                        pngFile = pngFile,
                        sourceName = item.displayName,
                        batchIndex = if (itemsToSave.size > 1) index else null
                    )
                    savedMap[item.id] = saved.uri
                    successCount++
                } catch (_: Exception) {
                    // Continue saving remaining images in batch
                }
            }

            _uiState.update { state ->
                val updatedItems = state.items.map { item ->
                    val savedUri = savedMap[item.id]
                    if (savedUri != null) {
                        item.copy(isSaved = true, savedUri = savedUri)
                    } else {
                        item
                    }
                }
                val summary = if (successCount == itemsToSave.size) {
                    "Đã lưu $successCount ảnh PNG vào ${GallerySaver.DISPLAY_FOLDER_PATH}"
                } else {
                    "Đã lưu $successCount/${itemsToSave.size} ảnh vào ${GallerySaver.DISPLAY_FOLDER_PATH}"
                }
                state.copy(
                    isSaving = false,
                    items = updatedItems,
                    snackbarMessage = summary
                )
            }
        }
    }

    private fun startProcessingQueue() {
        if (queueJob?.isActive == true) return

        queueJob = viewModelScope.launch {
            val isReady = _uiState.value.modelStatus == ModelStatus.Ready ||
                backgroundRemover.ensureModelReady { status ->
                    _uiState.update { it.copy(modelStatus = status) }
                }

            if (!isReady) return@launch

            while (true) {
                val nextItem = _uiState.value.items.firstOrNull { it.status == ItemStatus.PENDING }
                    ?: break

                processSingleItem(nextItem)
            }
        }
    }

    private suspend fun processSingleItem(item: PhotoCutoutItem) {
        updateItem(item.id) { it.copy(status = ItemStatus.PROCESSING, errorMessage = null) }

        var sourceBitmap: Bitmap? = null
        var fullCutout: Bitmap? = null

        try {
            val loaded = ImageLoader.loadBitmap(
                context = appContext,
                uri = item.sourceUri,
                maxSide = ImageLoader.DEFAULT_MAX_PROCESSING_SIDE
            )
            sourceBitmap = loaded.bitmap

            val originalPreview = item.originalPreview ?: createPreviewBitmap(sourceBitmap)
            updateItem(item.id) {
                it.copy(
                    displayName = loaded.displayName ?: it.displayName,
                    originalPreview = originalPreview
                )
            }

            fullCutout = backgroundRemover.removeBackground(
                sourceBitmap = sourceBitmap,
                autoCrop = _uiState.value.autoCrop
            )

            val outFile = File(cutoutCacheDir, "${item.id}.png")
            withContext(Dispatchers.IO) {
                FileOutputStream(outFile).use { stream ->
                    if (!fullCutout.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                        throw IllegalStateException("Không thể nén ảnh PNG.")
                    }
                }
            }

            val cutoutPreview = createPreviewBitmap(fullCutout)
            val width = fullCutout.width
            val height = fullCutout.height

            // Item might have been deleted while processing
            val stillExists = _uiState.value.items.any { it.id == item.id }
            if (!stillExists) {
                outFile.delete()
                cutoutPreview.recycle()
                return
            }

            updateItem(item.id) {
                it.copy(
                    status = ItemStatus.DONE,
                    cutoutPreview = cutoutPreview,
                    cutoutPngFile = outFile,
                    outputWidth = width,
                    outputHeight = height,
                    isSaved = false,
                    savedUri = null,
                    errorMessage = null
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            updateItem(item.id) {
                it.copy(
                    status = ItemStatus.ERROR,
                    errorMessage = e.localizedMessage ?: "Không thể tách nền ảnh này."
                )
            }
        } finally {
            // Recycle full-size temporary bitmaps immediately; cached PNG + smaller previews remain.
            if (sourceBitmap != null && sourceBitmap !== _uiState.value.items.find { it.id == item.id }?.originalPreview) {
                sourceBitmap.recycle()
            }
            if (fullCutout != null && fullCutout !== _uiState.value.items.find { it.id == item.id }?.cutoutPreview) {
                fullCutout.recycle()
            }
        }
    }

    private fun createPreviewBitmap(source: Bitmap): Bitmap {
        val scaled = ImageLoader.scaleDownIfNeeded(source, ImageLoader.DEFAULT_PREVIEW_MAX_SIDE)
        return if (scaled === source) {
            source.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            scaled
        }
    }

    private fun updateItem(id: String, transform: (PhotoCutoutItem) -> PhotoCutoutItem) {
        _uiState.update { state ->
            state.copy(
                items = state.items.map { item ->
                    if (item.id == id) transform(item) else item
                }
            )
        }
    }

    private fun postMessage(message: String) {
        _uiState.update { it.copy(snackbarMessage = message) }
    }

    private fun releaseItemFiles(item: PhotoCutoutItem) {
        item.cutoutPngFile?.delete()
    }

    private fun cleanStaleCache() {
        cutoutCacheDir.listFiles()?.forEach { it.delete() }
    }

    override fun onCleared() {
        super.onCleared()
        queueJob?.cancel()
        _uiState.value.items.forEach { releaseItemFiles(it) }
        cleanStaleCache()
        backgroundRemover.close()
    }
}
