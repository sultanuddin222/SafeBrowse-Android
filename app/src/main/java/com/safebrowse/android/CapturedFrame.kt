package com.safebrowse.android

import android.graphics.Bitmap
import android.media.Image

/**
 * Converts the current MediaProjection frame to an in-memory bitmap.
 * The bitmap is owned by the caller and must be recycled after inference.
 * No frame is written to disk or sent over the network.
 */
internal object CapturedFrame {
    fun toBitmap(image: Image): Bitmap {
        require(image.planes.isNotEmpty()) { "Captured frame has no image plane." }

        val width = image.width
        val height = image.height
        val plane = image.planes[0]
        val source = plane.buffer.duplicate()
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride

        require(pixelStride >= 4) {
            "Unsupported capture pixel stride: " + pixelStride
        }

        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            val rowOffset = y * rowStride
            val targetOffset = y * width
            for (x in 0 until width) {
                val offset = rowOffset + x * pixelStride
                require(offset + 3 < source.limit()) {
                    "Captured frame buffer ended unexpectedly."
                }
                val red = source.get(offset).toInt() and 0xFF
                val green = source.get(offset + 1).toInt() and 0xFF
                val blue = source.get(offset + 2).toInt() and 0xFF
                val alpha = source.get(offset + 3).toInt() and 0xFF
                pixels[targetOffset + x] =
                    (alpha shl 24) or (red shl 16) or (green shl 8) or blue
            }
        }

        return Bitmap.createBitmap(
            pixels, 0, width, width, height, Bitmap.Config.ARGB_8888
        )
    }
}
