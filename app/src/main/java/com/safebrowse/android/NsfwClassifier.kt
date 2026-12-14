package com.safebrowse.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.Image
import org.tensorflow.lite.Interpreter
import java.io.Closeable
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * Yahoo Open NSFW-derived two-class TFLite classifier.
 *
 * A complete phone screenshot is a poor input for an image classifier: the
 * actual post/photo can become tiny after resizing the full screen. We split
 * the display into overlapping, near-square regions and use the highest
 * NSFW score from those regions.
 *
 * The model expects 224x224 BGR float values with the original VGG means.
 * Only the current Image is read; frames are never saved or uploaded.
 */
internal class NsfwClassifier(context: Context) : Closeable {

    companion object {
        private const val MODEL_FILE = "nsfw.tflite"
        private const val INPUT_SIZE = 224
        private const val RESIZE_SIZE = 256

        private const val BLUE_MEAN = 103.939f
        private const val GREEN_MEAN = 116.779f
        private const val RED_MEAN = 123.68f

        private const val GRID_OVERLAP = 1.15f
    }

    private val interpreter: Interpreter

    init {
        val mappedModel = context.assets.openFd(MODEL_FILE).use { asset ->
            FileInputStream(asset.fileDescriptor).use { input ->
                input.channel.map(
                    FileChannel.MapMode.READ_ONLY,
                    asset.startOffset,
                    asset.declaredLength
                )
            }
        }

        interpreter = Interpreter(
            mappedModel,
            Interpreter.Options().setNumThreads(2)
        )

        val inputShape = interpreter.getInputTensor(0).shape()
        require(inputShape.contentEquals(intArrayOf(1, INPUT_SIZE, INPUT_SIZE, 3))) {
            "Unexpected model input shape: ${inputShape.contentToString()}"
        }

        val outputShape = interpreter.getOutputTensor(0).shape()
        require(outputShape.contentEquals(intArrayOf(1, 2))) {
            "Unexpected model output shape: ${outputShape.contentToString()}"
        }
    }

    /**
     * Classifies eight overlapping regions of the captured display.
     * Returns the highest NSFW score among them.
     */
    fun classify(image: Image): Float {
        require(image.planes.isNotEmpty()) { "Captured frame has no image plane." }

        val frame = imageToBitmap(image)
        try {
            val width = frame.width
            val height = frame.height

            // Keep the scanning regions close to square on both portrait and
            // landscape displays, rather than stretching the whole screen.
            val columns = if (width >= height) 4 else 2
            val rows = if (width >= height) 2 else 4

            val baseTileWidth = (width.toFloat() / columns).toInt().coerceAtLeast(1)
            val baseTileHeight = (height.toFloat() / rows).toInt().coerceAtLeast(1)
            val tileWidth = (baseTileWidth * GRID_OVERLAP).toInt().coerceAtMost(width)
            val tileHeight = (baseTileHeight * GRID_OVERLAP).toInt().coerceAtMost(height)

            var highestScore = 0f
            for (row in 0 until rows) {
                for (column in 0 until columns) {
                    val left = (column * baseTileWidth).coerceAtMost(width - 1)
                    val top = (row * baseTileHeight).coerceAtMost(height - 1)
                    val cropWidth = tileWidth.coerceAtMost(width - left)
                    val cropHeight = tileHeight.coerceAtMost(height - top)

                    val region = Bitmap.createBitmap(
                        frame, left, top, cropWidth, cropHeight
                    )
                    val resized = Bitmap.createScaledBitmap(
                        region, RESIZE_SIZE, RESIZE_SIZE, true
                    )
                    if (resized !== region) region.recycle()

                    try {
                        val score = classifyBitmap(resized)
                        if (score > highestScore) highestScore = score
                    } finally {
                        resized.recycle()
                    }
                }
            }
            return highestScore
        } finally {
            frame.recycle()
        }
    }

    private fun imageToBitmap(image: Image): Bitmap {
        val width = image.width
        val height = image.height
        val plane = image.planes[0]
        val source = plane.buffer.duplicate()
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride

        require(pixelStride >= 4) {
            "Unsupported capture pixel stride: $pixelStride"
        }

        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            val rowOffset = y * rowStride
            val targetOffset = y * width
            for (x in 0 until width) {
                val offset = rowOffset + x * pixelStride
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

    private fun classifyBitmap(resized: Bitmap): Float {
        val crop = IntArray(INPUT_SIZE * INPUT_SIZE)
        val cropOffset = (RESIZE_SIZE - INPUT_SIZE) / 2
        resized.getPixels(
            crop,
            0,
            INPUT_SIZE,
            cropOffset,
            cropOffset,
            INPUT_SIZE,
            INPUT_SIZE
        )

        val input = ByteBuffer.allocateDirect(
            INPUT_SIZE * INPUT_SIZE * 3 * 4
        ).order(ByteOrder.nativeOrder())

        for (color in crop) {
            input.putFloat(Color.blue(color) - BLUE_MEAN)
            input.putFloat(Color.green(color) - GREEN_MEAN)
            input.putFloat(Color.red(color) - RED_MEAN)
        }
        input.rewind()

        val output = Array(1) { FloatArray(2) }
        interpreter.run(input, output)

        val score = output[0][1]
        return if (score.isFinite()) score.coerceIn(0f, 1f) else 0f
    }

    override fun close() {
        interpreter.close()
    }
}
