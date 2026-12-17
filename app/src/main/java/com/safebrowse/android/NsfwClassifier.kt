package com.safebrowse.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import org.tensorflow.lite.Interpreter
import java.io.Closeable
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.max
import kotlin.math.min

internal data class NsfwAssessment(
    val classifierScore: Float,
    val detectorConfidence: Float
)

/**
 * Second-stage Yahoo Open NSFW-derived classifier.
 *
 * It scores only the localized regions returned by the YOLO detector. Crops are
 * made in memory, resized to the original model's 224x224 input, and discarded.
 */
internal class NsfwClassifier(context: Context) : Closeable {
    companion object {
        private const val MODEL_FILE = "nsfw.tflite"
        private const val INPUT_SIZE = 224
        private const val RESIZE_SIZE = 256

        private const val BLUE_MEAN = 103.939f
        private const val GREEN_MEAN = 116.779f
        private const val RED_MEAN = 123.68f

        private const val CROP_CONTEXT_SCALE = 1.45f
        private const val MIN_CROP_SIDE = 96f
        private const val MAX_CANDIDATES = 6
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
            "Unexpected model input shape: " + inputShape.contentToString()
        }

        val outputShape = interpreter.getOutputTensor(0).shape()
        require(outputShape.contentEquals(intArrayOf(1, 2))) {
            "Unexpected model output shape: " + outputShape.contentToString()
        }
    }

    /**
     * Original full-screen fallback retained from v0.7.1.
     *
     * It classifies the same eight overlapping screen regions that users had
     * tested before the YOLO cascade was added. This is the primary detection
     * path; YOLO is an additional localized check when this pass is negative.
     */
    fun classifyScreen(frame: Bitmap): Float {
        val width = frame.width
        val height = frame.height
        if (width <= 0 || height <= 0) return 0f

        val columns = if (width >= height) 4 else 2
        val rows = if (width >= height) 2 else 4

        val baseTileWidth = (width.toFloat() / columns).toInt().coerceAtLeast(1)
        val baseTileHeight = (height.toFloat() / rows).toInt().coerceAtLeast(1)
        val tileWidth = (baseTileWidth * 1.15f).toInt().coerceAtMost(width)
        val tileHeight = (baseTileHeight * 1.15f).toInt().coerceAtMost(height)

        var highestScore = 0f
        for (row in 0 until rows) {
            for (column in 0 until columns) {
                val left = (column * baseTileWidth).coerceAtMost(width - 1)
                val top = (row * baseTileHeight).coerceAtMost(height - 1)
                val cropWidth = tileWidth.coerceAtMost(width - left)
                val cropHeight = tileHeight.coerceAtMost(height - top)

                val region = Bitmap.createBitmap(frame, left, top, cropWidth, cropHeight)
                val resized = Bitmap.createScaledBitmap(region, RESIZE_SIZE, RESIZE_SIZE, true)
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
    }

    fun classifyCandidates(
        frame: Bitmap,
        detections: List<NsfwDetection>
    ): NsfwAssessment? {
        if (detections.isEmpty()) return null

        var highestScore = 0f
        var highestDetectorConfidence = 0f

        for (detection in detections
            .sortedByDescending { it.confidence }
            .take(MAX_CANDIDATES)
        ) {
            val crop = cropAroundDetection(frame, detection) ?: continue
            val resized = Bitmap.createScaledBitmap(crop, RESIZE_SIZE, RESIZE_SIZE, true)
            if (resized !== crop) crop.recycle()

            try {
                val score = classifyBitmap(resized)
                if (score > highestScore) {
                    highestScore = score
                    highestDetectorConfidence = detection.confidence
                }
            } finally {
                resized.recycle()
            }
        }

        return NsfwAssessment(highestScore, highestDetectorConfidence)
    }

    private fun cropAroundDetection(
        frame: Bitmap,
        detection: NsfwDetection
    ): Bitmap? {
        val boxWidth = (detection.right - detection.left).coerceAtLeast(1f)
        val boxHeight = (detection.bottom - detection.top).coerceAtLeast(1f)
        val centerX = (detection.left + detection.right) / 2f
        val centerY = (detection.top + detection.bottom) / 2f
        val maximumSide = min(frame.width, frame.height).toFloat()
        val side = (max(boxWidth, boxHeight) * CROP_CONTEXT_SCALE)
            .coerceAtLeast(MIN_CROP_SIDE)
            .coerceAtMost(maximumSide)
            .toInt()
            .coerceAtLeast(1)

        val left = (centerX - side / 2f).toInt().coerceIn(0, frame.width - side)
        val top = (centerY - side / 2f).toInt().coerceIn(0, frame.height - side)

        return try {
            Bitmap.createBitmap(frame, left, top, side, side)
        } catch (_: IllegalArgumentException) {
            null
        }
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
