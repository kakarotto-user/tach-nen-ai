package com.tachnen.app.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure Kotlin image-processing, batching, and filename helpers.
 * Kept free of Android framework classes so they can be verified directly on the JVM.
 */
data class CropRect(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int
)

object MaskFeathering {

    /**
     * Applies an ML Kit foreground confidence mask (values in [0f, 1f]) onto ARGB pixels
     * using smooth Hermite feathering so hair and subject edges look clean and anti-aliased.
     * Fully transparent pixels are zeroed (0x00000000) to avoid dark/light fringe artifacts.
     */
    fun applyConfidenceMask(
        sourcePixels: IntArray,
        mask: FloatArray,
        lowThreshold: Float = 0.22f,
        highThreshold: Float = 0.75f
    ): IntArray {
        require(sourcePixels.size == mask.size) {
            "sourcePixels (${sourcePixels.size}) and mask (${mask.size}) must have the same length"
        }
        require(highThreshold > lowThreshold) {
            "highThreshold ($highThreshold) must be greater than lowThreshold ($lowThreshold)"
        }

        val out = IntArray(sourcePixels.size)
        val range = highThreshold - lowThreshold

        for (i in sourcePixels.indices) {
            val confidence = mask[i]
            if (confidence <= lowThreshold) {
                out[i] = 0
                continue
            }

            val pixel = sourcePixels[i]
            val srcAlpha = (pixel ushr 24) and 0xFF
            if (srcAlpha == 0) {
                out[i] = 0
                continue
            }

            val factor = if (confidence >= highThreshold) {
                1f
            } else {
                val t = ((confidence - lowThreshold) / range).coerceIn(0f, 1f)
                t * t * (3f - 2f * t)
            }

            val finalAlpha = (srcAlpha * factor).roundToInt().coerceIn(0, 255)
            out[i] = if (finalAlpha == 0) {
                0
            } else {
                (finalAlpha shl 24) or (pixel and 0x00FFFFFF)
            }
        }
        return out
    }

    /**
     * Finds the tightest bounding box enclosing all pixels whose alpha >= [alphaThreshold],
     * expanded by [padding] pixels and clamped inside [width] x [height].
     * Returns null if every pixel is transparent.
     */
    fun findNonTransparentBounds(
        pixels: IntArray,
        width: Int,
        height: Int,
        alphaThreshold: Int = 10,
        padding: Int = 12
    ): CropRect? {
        require(width > 0 && height > 0) { "Invalid image dimensions: ${width}x$height" }
        require(pixels.size == width * height) {
            "pixels (${pixels.size}) must match width * height (${width * height})"
        }

        var minX = width
        var minY = height
        var maxX = -1
        var maxY = -1

        for (y in 0 until height) {
            val rowOffset = y * width
            for (x in 0 until width) {
                val alpha = (pixels[rowOffset + x] ushr 24) and 0xFF
                if (alpha >= alphaThreshold) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }

        if (maxX < minX || maxY < minY) {
            return null
        }

        val left = max(0, minX - padding)
        val top = max(0, minY - padding)
        val right = min(width - 1, maxX + padding)
        val bottom = min(height - 1, maxY + padding)

        return CropRect(
            left = left,
            top = top,
            width = right - left + 1,
            height = bottom - top + 1
        )
    }

    /**
     * Checks whether the masked output actually retains visible foreground pixels.
     */
    fun hasVisibleForeground(pixels: IntArray, minVisiblePixels: Int = 16): Boolean {
        var count = 0
        for (pixel in pixels) {
            if (((pixel ushr 24) and 0xFF) > 20) {
                count++
                if (count >= minVisiblePixels) return true
            }
        }
        return false
    }
}

object SampleSizeCalculator {

    /**
     * Computes a power-of-two BitmapFactory inSampleSize so very large photos are decoded
     * safely without exhausting device memory while staying at or above [maxSide].
     */
    fun calculateInSampleSize(srcWidth: Int, srcHeight: Int, maxSide: Int): Int {
        require(srcWidth > 0 && srcHeight > 0 && maxSide > 0) {
            "Dimensions and maxSide must be positive"
        }
        var inSampleSize = 1
        val longestSide = max(srcWidth, srcHeight)
        while ((longestSide / (inSampleSize * 2)) >= maxSide) {
            inSampleSize *= 2
        }
        return inSampleSize
    }

    /**
     * Computes aspect-ratio-preserving target dimensions capped at [maxSide] on the longest edge.
     */
    fun calculateTargetSize(srcWidth: Int, srcHeight: Int, maxSide: Int): Pair<Int, Int> {
        require(srcWidth > 0 && srcHeight > 0 && maxSide > 0) {
            "Dimensions and maxSide must be positive"
        }
        val longestSide = max(srcWidth, srcHeight)
        if (longestSide <= maxSide) {
            return srcWidth to srcHeight
        }
        val scale = maxSide.toFloat() / longestSide.toFloat()
        val targetWidth = max(1, (srcWidth * scale).roundToInt())
        val targetHeight = max(1, (srcHeight * scale).roundToInt())
        return targetWidth to targetHeight
    }
}

object OutputFileNaming {

    private val unsafeCharsRegex = Regex("[^A-Za-z0-9_-]+")

    /**
     * Produces a safe, gallery-friendly PNG filename such as:
     * `cau_thu_tach_nen_20261231_155300.png` or `tach_nen_20261231_155300_02.png`.
     */
    fun buildPngFileName(
        sourceName: String?,
        timestamp: String,
        batchIndex: Int? = null
    ): String {
        val base = sourceName
            ?.substringBeforeLast('.')
            ?.trim()
            ?.replace(unsafeCharsRegex, "_")
            ?.trim('_')
            ?.take(32)
            .orEmpty()

        val indexSuffix = batchIndex?.let { "_%02d".format(it + 1) }.orEmpty()
        return if (base.isNotEmpty()) {
            "${base}_tach_nen_${timestamp}${indexSuffix}.png"
        } else {
            "tach_nen_${timestamp}${indexSuffix}.png"
        }
    }
}

data class BatchProgress(
    val total: Int,
    val done: Int,
    val processing: Int,
    val failed: Int,
    val saved: Int
) {
    val processedCount: Int get() = done + failed
    val isRunning: Boolean get() = processing > 0 || (total > 0 && processedCount < total)
    val unsavedDoneCount: Int get() = max(0, done - saved)
    val progressFraction: Float
        get() = if (total <= 0) 0f else (processedCount.toFloat() / total.toFloat()).coerceIn(0f, 1f)
}
