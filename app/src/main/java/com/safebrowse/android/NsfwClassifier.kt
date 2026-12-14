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
 * The model expects a 224x224 image converted to BGR float values and
 * mean-subtracted using the VGG constants used by the upstream Android port.
 * Model output is [safe, nsfw].
 *
 * Only the current Image is read. No image or frame is written to storage.
 */
internal class NsfwClassifier(context: Context) : Closeable {

    companion object {
        private const val MODEL_FILE = "nsfw.tflite"
        private const val INPUT_SIZE = 224
        private const val RESIZE_SIZE = 256
        private const val CHANNELS = 3

        private const val BLUE_MEAN = 103.939f
        private const val GREEN_MEAN = 116.779f
        private const val RED_MEAN = 123.68f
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
        require(inputShape.contentEquals(intArrayOf(1, INPUT_SIZE, INPUT_SIZE, CHANNELS))) {
            "Unexpected model input shape: ${inputShape.contentToString()}"
        }

        val outputShape = interpreter.getOutputTensor(0).shape()
        require(outputShape.contentEquals(intArrayOf(1, 2))) {
            "Unexpected model output shape: ${outputShape.contentToString()}"
        }
    }

    fun classify(image: Image): Float {
        val input = imageToModelInput(image)
        val output = Array(1) { FloatArray(2) }

        interpreter.run(input, output)

        // This model's second output is the NSFW probability.
        val score = output[0][1]
        return if (score.isFinite()) score.coerceIn(0f, 1f) else 0f
    }

    private fun imageToModelInput(image: Image): ByteBuffer {
        require(image.planes.isNotEmpty()) { "Captured frame has no image plane." }

        val width = image.width
        val height = image.height
        val plane = image.planes[0]
        val source = plane.buffer.duplicate()
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride

        require(pixelStride >= 4) { "Unsupported capture pixel stride: $pixelStride" }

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

        val fullBitmap = Bitmap.createBitmap(
            pixels,
            0,
            width,
            width,
            height,
            Bitmap.Config.ARGB_8888
        )
        val resized = Bitmap.createScaledBitmap(fullBitmap, RESIZE_SIZE, RESIZE_SIZE, true)
        if (resized !== fullBitmap) {
            fullBitmap.recycle()
        }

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
        resized.recycle()

        val input = ByteBuffer.allocateDirect(
            INPUT_SIZE * INPUT_SIZE * CHANNELS * 4
        ).order(ByteOrder.nativeOrder())

        for (color in crop) {
            // The reference model's input order is BGR, with VGG mean subtraction.
            input.putFloat(Color.blue(color) - BLUE_MEAN)
            input.putFloat(Color.green(color) - GREEN_MEAN)
            input.putFloat(Color.red(color) - RED_MEAN)
        }
        input.rewind()
        return input
    }

    override fun close() {
        interpreter.close()
    }
}
