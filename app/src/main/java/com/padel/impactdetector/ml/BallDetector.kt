package com.padel.impactdetector.ml

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.util.Log
import org.opencv.android.Utils
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

private const val TAG         = "BallDetector"
private const val MODEL_FILE  = "hawk_eye_nano_v3_float32.tflite"
private const val INPUT_SIZE  = 640
private const val CONF_THRESH = 0.15f
private const val BALL_CLASS  = 0

data class Detection(val cx: Float, val cy: Float, val radius: Float, val conf: Float)

class BallDetector(context: Context) {

    private val interpreter: Interpreter

    init {
        val options = Interpreter.Options().apply {
            numThreads = 4
        }
        Log.i(TAG, "Using TensorFlow Lite CPU interpreter")
        interpreter = Interpreter(loadModelFile(context), options)
    }

    private fun loadModelFile(context: Context): ByteBuffer {
        val assetFd    = context.assets.openFd(MODEL_FILE)
        val inputStream = FileInputStream(assetFd.fileDescriptor)
        return inputStream.channel.map(
            FileChannel.MapMode.READ_ONLY,
            assetFd.startOffset,
            assetFd.declaredLength
        )
    }

    /**
     * Detecta a bola numa Bitmap. Devolve a detecção com maior confiança,
     * ou null se não encontrar nada acima do threshold.
     */
    fun detect(bitmap: Bitmap): Detection? {
        val resized   = Bitmap.createScaledBitmap(bitmap, INPUT_SIZE, INPUT_SIZE, true)
        val inputBuf  = bitmapToBuffer(resized)

        val shape = interpreter.getOutputTensor(0).shape()
        val dim1 = shape.getOrNull(1) ?: 5
        val dim2 = shape.getOrNull(2) ?: 8400
        val output = Array(1) { Array(dim1) { FloatArray(dim2) } }
        interpreter.run(inputBuf, output)

        val scaleX = bitmap.width.toFloat()  / INPUT_SIZE
        val scaleY = bitmap.height.toFloat() / INPUT_SIZE

        var best: Detection? = null

        val transposed = dim1 > dim2
        val boxes = if (transposed) dim1 else dim2
        val channels = if (transposed) dim2 else dim1

        fun value(box: Int, channel: Int): Float =
            if (transposed) output[0][box][channel] else output[0][channel][box]

        for (i in 0 until boxes) {
            val classConf = if (channels > 4 + BALL_CLASS) value(i, 4 + BALL_CLASS) else 0f
            if (classConf < CONF_THRESH) continue

            val cx = value(i, 0) * scaleX
            val cy = value(i, 1) * scaleY
            val w  = value(i, 2) * scaleX
            val h  = value(i, 3) * scaleY
            val r  = maxOf(w, h) / 2f

            if (best == null || classConf > best.conf) {
                best = Detection(cx, cy, r, classConf)
            }
        }

        return best
    }

    // ── Bitmap → ByteBuffer normalizado [0,1] ────────────────
    private fun bitmapToBuffer(bitmap: Bitmap): ByteBuffer {
        val buf = ByteBuffer.allocateDirect(1 * INPUT_SIZE * INPUT_SIZE * 3 * 4)
        buf.order(ByteOrder.nativeOrder())
        val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)
        bitmap.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
        for (pixel in pixels) {
            buf.putFloat(((pixel shr 16) and 0xFF) / 255f)  // R
            buf.putFloat(((pixel shr  8) and 0xFF) / 255f)  // G
            buf.putFloat(( pixel         and 0xFF) / 255f)  // B
        }
        buf.rewind()
        return buf
    }

    fun close() = interpreter.close()
}

// ── Frame Differencing (OpenCV) ───────────────────────────────

object BlobDetector {

    /**
     * Encontra o maior blob de movimento perto de `hint` (px absolutas).
     * Devolve Detection ou null.
     */
    fun detectNear(
        prevBitmap: Bitmap,
        currBitmap: Bitmap,
        hint: Pair<Float, Float>?,
        searchRadius: Int = 120
    ): Detection? {
        val prevMat = bitmapToGray(prevBitmap)
        val currMat = bitmapToGray(currBitmap)

        val diff = Mat()
        Core.absdiff(prevMat, currMat, diff)

        val thresh = Mat()
        Imgproc.threshold(diff, thresh, 25.0, 255.0, Imgproc.THRESH_BINARY)

        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(5.0, 5.0))
        Imgproc.morphologyEx(thresh, thresh, Imgproc.MORPH_CLOSE, kernel)
        Imgproc.morphologyEx(thresh, thresh, Imgproc.MORPH_OPEN,  kernel)

        // Máscara circular ao redor do hint
        if (hint != null) {
            val mask = Mat.zeros(thresh.size(), thresh.type())
            Imgproc.circle(mask, Point(hint.first.toDouble(), hint.second.toDouble()),
                searchRadius, Scalar(255.0), -1)
            Core.bitwise_and(thresh, mask, thresh)
        }

        val contours = mutableListOf<MatOfPoint>()
        Imgproc.findContours(thresh, contours, Mat(), Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE)

        var best: Detection? = null
        var bestArea = 30.0

        for (c in contours) {
            val area = Imgproc.contourArea(c)
            if (area > bestArea) {
                val circle = FloatArray(3)
                val c2f    = MatOfPoint2f(*c.toArray())
                Imgproc.minEnclosingCircle(c2f, Point(), circle)
                val moments = Imgproc.moments(c)
                val cx = (moments.m10 / moments.m00).toFloat()
                val cy = (moments.m01 / moments.m00).toFloat()
                bestArea = area
                best = Detection(cx, cy, maxOf(circle[2], 5f), (area / 1000.0).coerceIn(0.0, 1.0).toFloat())
            }
        }

        prevMat.release(); currMat.release(); diff.release(); thresh.release()
        return best
    }

    private fun bitmapToGray(bmp: Bitmap): Mat {
        val mat  = Mat()
        val rgba = Mat()
        Utils.bitmapToMat(bmp, rgba)
        Imgproc.cvtColor(rgba, mat, Imgproc.COLOR_RGBA2GRAY)
        rgba.release()
        return mat
    }
}
