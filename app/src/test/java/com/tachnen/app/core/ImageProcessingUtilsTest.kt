package com.tachnen.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageProcessingUtilsTest {

    @Test
    fun applyConfidenceMask_clearsBackgroundAndPreservesForeground() {
        val redOpaque = 0xFFFF0000.toInt()
        val greenOpaque = 0xFF00FF00.toInt()
        val blueOpaque = 0xFF0000FF.toInt()

        val pixels = intArrayOf(redOpaque, greenOpaque, blueOpaque)
        val mask = floatArrayOf(0.05f, 0.50f, 0.95f)

        val result = MaskFeathering.applyConfidenceMask(
            sourcePixels = pixels,
            mask = mask,
            lowThreshold = 0.20f,
            highThreshold = 0.80f
        )

        // Low confidence becomes strictly 0x00000000 (transparent, no RGB fringe)
        assertEquals(0, result[0])

        // Mid confidence becomes smoothly feathered semi-transparent green
        val midAlpha = (result[1] ushr 24) and 0xFF
        assertTrue("Expected semi-transparent alpha, got $midAlpha", midAlpha in 100..155)
        assertEquals(0x00FF00, result[1] and 0x00FFFFFF)

        // High confidence preserves full opacity and original RGB
        assertEquals(blueOpaque, result[2])
    }

    @Test
    fun findNonTransparentBounds_computesTightPaddedRect() {
        val width = 10
        val height = 10
        val pixels = IntArray(width * height) // all transparent
        pixels[3 * width + 4] = 0xFFFFFFFF.toInt()
        pixels[6 * width + 7] = 0xFFFFFFFF.toInt()

        val bounds = MaskFeathering.findNonTransparentBounds(
            pixels = pixels,
            width = width,
            height = height,
            alphaThreshold = 10,
            padding = 1
        )

        assertNotNull(bounds)
        assertEquals(CropRect(left = 3, top = 2, width = 6, height = 6), bounds)
    }

    @Test
    fun findNonTransparentBounds_returnsNullForFullyTransparentImage() {
        val pixels = IntArray(16)
        assertNull(MaskFeathering.findNonTransparentBounds(pixels, 4, 4))
    }

    @Test
    fun hasVisibleForeground_detectsEmptyVsSubject() {
        val empty = IntArray(64)
        assertFalse(MaskFeathering.hasVisibleForeground(empty, minVisiblePixels = 8))

        val subject = IntArray(64) { i -> if (i < 10) 0xFF112233.toInt() else 0 }
        assertTrue(MaskFeathering.hasVisibleForeground(subject, minVisiblePixels = 8))
    }

    @Test
    fun sampleSizeCalculator_scalesDownLargeCameraPhotosSafely() {
        assertEquals(1, SampleSizeCalculator.calculateInSampleSize(1200, 900, 2048))
        assertEquals(2, SampleSizeCalculator.calculateInSampleSize(4096, 3072, 2048))
        assertEquals(4, SampleSizeCalculator.calculateInSampleSize(8192, 6144, 2048))

        assertEquals(2048 to 1536, SampleSizeCalculator.calculateTargetSize(4096, 3072, 2048))
        assertEquals(1000 to 800, SampleSizeCalculator.calculateTargetSize(1000, 800, 2048))
    }

    @Test
    fun outputFileNaming_buildsCleanSafePngNames() {
        assertEquals(
            "cau_thu_barca_tach_nen_20261231_155300.png",
            OutputFileNaming.buildPngFileName("cau thu barca.jpg", "20261231_155300")
        )
        assertEquals(
            "tach_nen_20261231_155300_03.png",
            OutputFileNaming.buildPngFileName(null, "20261231_155300", batchIndex = 2)
        )
    }

    @Test
    fun batchProgress_computesStatsCorrectly() {
        val progress = BatchProgress(total = 5, done = 3, processing = 1, failed = 1, saved = 2)
        assertEquals(4, progress.processedCount)
        assertTrue(progress.isRunning)
        assertEquals(1, progress.unsavedDoneCount)
        assertEquals(0.8f, progress.progressFraction, 0.001f)
    }
}
