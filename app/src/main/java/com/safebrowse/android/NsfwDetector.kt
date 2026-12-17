package com.safebrowse.android

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import java.io.FileInputStream
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.channels.FileChannel
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal data class NsfwDetection(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val classId: Int,
    val confidence: Float
)

internal class NsfwDetector(context: Context) : AutoCloseable {
    companion object {
        private const val MODEL_FILE = "nsfw_detector.onnx"
        private const val INPUT_SIZE = 640
        private const val CLASS_COUNT = 5
        private const val OUTPUT_CHANNELS = CLASS_COUNT + 4
        private const val MAX_TILES = 4
        private const val MAX_DETECTIONS = 12
        private const val NMS_IOU_THRESHOLD = 0.45f
        private const val ANATOMICAL_CONFIDENCE = 0.20f
        private const val ACTIVITY_CONFIDENCE = 0.35f
        private const val MAKE_LOVE_CLASS = 1
    }

    private val environment = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val inputName: String
    private val outputName: String
    private val inputBuffer: FloatBuffer = java.nio.ByteBuffer
        .allocateDirect(INPUT_SIZE * INPUT_SIZE * 3 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()

    init {
        val options = OrtSession.SessionOptions()
        options.setIntraOpNumThreads(2)
        options.setInterOpNumThreads(1)

        session = try {
            context.assets.openFd(MODEL_FILE).use { asset ->
                FileInputStream(asset.fileDescriptor).use { input ->
                    val mapped = input.channel.map(
                        FileChannel.MapMode.READ_ONLY,
                        asset.startOffset,
                        asset.declaredLength
                    )
                    environment.createSession(mapped, options)
                }
            }
        } finally {
            options.close()
        }

        inputName = session.inputNames.firstOrNull()
            ?: throw IllegalStateException("The NSFW detector has no input tensor.")
        outputName = session.outputNames.firstOrNull()
            ?: throw IllegalStateException("The NSFW detector has no output tensor.")

        val inputInfo = session.inputInfo[inputName]?.info as? ai.onnxruntime.TensorInfo
            ?: throw IllegalStateException("The NSFW detector input is not a tensor.")
        require(inputInfo.shape.contentEquals(longArrayOf(1L, 3L, INPUT_SIZE.toLong(), INPUT_SIZE.toLong()))) {
            "Unexpected detector input shape: " + inputInfo.shape.contentToString()
        }
    }

    /**
     * Runs the detector on overlapping square regions of the screen.
     * Portrait phone screens are split vertically; landscape screens horizontally.
     */
    fun detect(frame: Bitmap): List<NsfwDetection> {
        val side = min(frame.width, frame.height)
        if (side <= 0) return emptyList()

        val longer = max(frame.width, frame.height)
        val tileCount = ceil(longer.toDouble() / side.toDouble())
            .toInt().coerceIn(1, MAX_TILES)
        val candidates = ArrayList<NsfwDetection>()

        for (tileIndex in 0 until tileCount) {
            val offset = if (tileCount == 1) {
                0
            } else {
                ((tileIndex.toFloat() / (tileCount - 1)) * (longer - side)).roundToInt()
            }

            val left = if (frame.width >= frame.height) offset else 0
            val top = if (frame.height > frame.width) offset else 0
            val square = Bitmap.createBitmap(frame, left, top, side, side)
            val resized = Bitmap.createScaledBitmap(square, INPUT_SIZE, INPUT_SIZE, true)
            if (resized !== square) square.recycle()

            try {
                candidates.addAll(runTile(resized, left, top, side))
            } finally {
                resized.recycle()
            }
        }

        return suppressOverlaps(candidates)
            .sortedByDescending { it.confidence }
            .take(MAX_DETECTIONS)
    }

    private fun runTile(bitmap: Bitmap, tileLeft: Int, tileTop: Int, tileSide: Int): List<NsfwDetection> {
        val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)
        bitmap.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)

        val planeSize = INPUT_SIZE * INPUT_SIZE
        inputBuffer.clear()
        for (index in pixels.indices) {
            val pixel = pixels[index]
            inputBuffer.put(index, Color.red(pixel) / 255f)
            inputBuffer.put(planeSize + index, Color.green(pixel) / 255f)
            inputBuffer.put(planeSize * 2 + index, Color.blue(pixel) / 255f)
        }
        inputBuffer.position(0)
        inputBuffer.limit(planeSize * 3)

        val inputTensor = OnnxTensor.createTensor(
            environment,
            inputBuffer,
            longArrayOf(1L, 3L, INPUT_SIZE.toLong(), INPUT_SIZE.toLong())
        )

        try {
            session.run(mapOf(inputName to inputTensor)).use { result ->
                val tensor = result.get(outputName) as? OnnxTensor
                    ?: return emptyList()
                return decodeOutput(tensor, tileLeft, tileTop, tileSide)
            }
        } finally {
            inputTensor.close()
        }
    }

    private fun decodeOutput(
        tensor: OnnxTensor,
        tileLeft: Int,
        tileTop: Int,
        tileSide: Int
    ): List<NsfwDetection> {
        val batch = (tensor.value as? Array<*>)?.firstOrNull() as? Array<*>
            ?: return emptyList()
        if (batch.isEmpty()) return emptyList()

        val rows = Array(batch.size) { index ->
            batch[index] as? FloatArray ?: return emptyList()
        }

        val channelFirst = rows.size == OUTPUT_CHANNELS && rows[0].size > OUTPUT_CHANNELS
        val candidateCount = if (channelFirst) rows[0].size else rows.size
        val results = ArrayList<NsfwDetection>()

        for (candidate in 0 until candidateCount) {
            val centerX: Float
            val centerY: Float
            val boxWidth: Float
            val boxHeight: Float
            val scores = FloatArray(CLASS_COUNT)

            if (channelFirst) {
                centerX = rows[0][candidate]
                centerY = rows[1][candidate]
                boxWidth = rows[2][candidate]
                boxHeight = rows[3][candidate]
                for (classId in 0 until CLASS_COUNT) {
                    scores[classId] = rows[4 + classId][candidate]
                }
            } else {
                val row = rows[candidate]
                if (row.size != OUTPUT_CHANNELS) continue
                centerX = row[0]
                centerY = row[1]
                boxWidth = row[2]
                boxHeight = row[3]
                for (classId in 0 until CLASS_COUNT) {
                    scores[classId] = row[4 + classId]
                }
            }

            var bestClass = 0
            var bestScore = 0f
            for (classId in scores.indices) {
                if (scores[classId] > bestScore) {
                    bestScore = scores[classId]
                    bestClass = classId
                }
            }

            val confidenceFloor = if (bestClass == MAKE_LOVE_CLASS) {
                ACTIVITY_CONFIDENCE
            } else {
                ANATOMICAL_CONFIDENCE
            }
            if (!bestScore.isFinite() || bestScore < confidenceFloor) continue

            // YOLO outputs xywh in input pixels; support normalized exports as well.
            val coordinateScale = if (
                max(max(centerX, centerY), max(boxWidth, boxHeight)) <= 1.5f
            ) INPUT_SIZE.toFloat() else 1f

            val left = ((centerX - boxWidth / 2f) * coordinateScale)
                .coerceIn(0f, INPUT_SIZE.toFloat())
            val top = ((centerY - boxHeight / 2f) * coordinateScale)
                .coerceIn(0f, INPUT_SIZE.toFloat())
            val right = ((centerX + boxWidth / 2f) * coordinateScale)
                .coerceIn(0f, INPUT_SIZE.toFloat())
            val bottom = ((centerY + boxHeight / 2f) * coordinateScale)
                .coerceIn(0f, INPUT_SIZE.toFloat())

            if (right <= left || bottom <= top) continue

            val scaleToScreen = tileSide.toFloat() / INPUT_SIZE
            results.add(
                NsfwDetection(
                    left = tileLeft + left * scaleToScreen,
                    top = tileTop + top * scaleToScreen,
                    right = tileLeft + right * scaleToScreen,
                    bottom = tileTop + bottom * scaleToScreen,
                    classId = bestClass,
                    confidence = bestScore.coerceIn(0f, 1f)
                )
            )
        }

        return results
    }

    private fun suppressOverlaps(input: List<NsfwDetection>): List<NsfwDetection> {
        val kept = ArrayList<NsfwDetection>()
        for (candidate in input.sortedByDescending { it.confidence }) {
            val overlaps = kept.any { existing ->
                existing.classId == candidate.classId &&
                    intersectionOverUnion(existing, candidate) >= NMS_IOU_THRESHOLD
            }
            if (!overlaps) kept.add(candidate)
        }
        return kept
    }

    private fun intersectionOverUnion(first: NsfwDetection, second: NsfwDetection): Float {
        val left = max(first.left, second.left)
        val top = max(first.top, second.top)
        val right = min(first.right, second.right)
        val bottom = min(first.bottom, second.bottom)
        val intersection = max(0f, right - left) * max(0f, bottom - top)
        val firstArea = max(0f, first.right - first.left) * max(0f, first.bottom - first.top)
        val secondArea = max(0f, second.right - second.left) * max(0f, second.bottom - second.top)
        val union = firstArea + secondArea - intersection
        return if (union > 0f) intersection / union else 0f
    }

    override fun close() {
        session.close()
    }
}
