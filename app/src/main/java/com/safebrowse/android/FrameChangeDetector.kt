package com.safebrowse.android

import android.media.Image
import kotlin.math.abs

/**
 * Tiny in-memory luminance signature used only to choose the sampling interval.
 * It retains 16x16 brightness samples, never a screenshot or image content.
 */
internal class FrameChangeDetector {
    companion object {
        private const val GRID_SIZE = 16
        private const val SAMPLE_COUNT = GRID_SIZE * GRID_SIZE
        private const val MEAN_DIFFERENCE_THRESHOLD = 11f
        private const val CHANGED_SAMPLE_RATIO = 0.06f
    }

    private val previous = IntArray(SAMPLE_COUNT)
    private var initialized = false

    fun reset() {
        initialized = false
        previous.fill(0)
    }

    fun hasChanged(image: Image): Boolean {
        val plane = image.planes.firstOrNull() ?: return false
        val buffer = plane.buffer.duplicate()
        val width = image.width
        val height = image.height
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride

        if (pixelStride < 3 || width <= 0 || height <= 0) return false

        var differenceTotal = 0L
        var changedSamples = 0
        val current = IntArray(SAMPLE_COUNT)
        var index = 0

        for (gridY in 0 until GRID_SIZE) {
            val y = ((gridY * 2 + 1) * height / (GRID_SIZE * 2)).coerceIn(0, height - 1)
            for (gridX in 0 until GRID_SIZE) {
                val x = ((gridX * 2 + 1) * width / (GRID_SIZE * 2)).coerceIn(0, width - 1)
                val offset = y * rowStride + x * pixelStride
                if (offset + 2 >= buffer.limit()) return false

                val red = buffer.get(offset).toInt() and 0xFF
                val green = buffer.get(offset + 1).toInt() and 0xFF
                val blue = buffer.get(offset + 2).toInt() and 0xFF
                val luminance = (red * 3 + green * 6 + blue) / 10
                current[index] = luminance

                if (initialized) {
                    val difference = abs(luminance - previous[index])
                    differenceTotal += difference.toLong()
                    if (difference >= 18) changedSamples++
                }
                index++
            }
        }

        if (!initialized) {
            current.copyInto(previous)
            initialized = true
            return true
        }

        current.copyInto(previous)
        val meanDifference = differenceTotal.toFloat() / SAMPLE_COUNT
        val changedRatio = changedSamples.toFloat() / SAMPLE_COUNT
        return meanDifference >= MEAN_DIFFERENCE_THRESHOLD &&
            changedRatio >= CHANGED_SAMPLE_RATIO
    }
}
