package com.tachnen.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.ceil

/**
 * Renders the standard white/light-gray transparency checkerboard behind PNG cutouts.
 */
@Composable
fun CheckerboardBackground(
    modifier: Modifier = Modifier,
    tileSize: Dp = 14.dp,
    lightColor: Color = Color(0xFFFFFFFF),
    darkColor: Color = Color(0xFFE2E8F0)
) {
    Canvas(modifier = modifier) {
        val tilePx = tileSize.toPx().coerceAtLeast(4f)
        val cols = ceil(size.width / tilePx).toInt()
        val rows = ceil(size.height / tilePx).toInt()

        drawRect(color = lightColor)

        for (row in 0 until rows) {
            for (col in 0 until cols) {
                if ((row + col) % 2 == 1) {
                    val left = col * tilePx
                    val top = row * tilePx
                    val rectWidth = (size.width - left).coerceAtMost(tilePx)
                    val rectHeight = (size.height - top).coerceAtMost(tilePx)
                    drawRect(
                        color = darkColor,
                        topLeft = Offset(left, top),
                        size = Size(rectWidth, rectHeight)
                    )
                }
            }
        }
    }
}
