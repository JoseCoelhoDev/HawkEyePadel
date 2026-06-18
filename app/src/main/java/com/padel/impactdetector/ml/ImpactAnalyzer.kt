package com.padel.impactdetector.ml

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.util.Log
import com.padel.impactdetector.utils.ZonePreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.acos
import kotlin.math.sqrt

private const val TAG = "ImpactAnalyzer"

data class ImpactResult(
    val verdict: Verdict,
    val impactFrame: Bitmap?,
    val impactFrameIndex: Int,
    val totalFrames: Int,
    val trajectory: List<Pair<Float, Float>>
)

enum class Verdict { DENTRO, FORA, INDEFINIDO }

object ImpactAnalyzer {
    private const val TRAIL_LEN = 30
    private const val MAX_JUMP_MIN = 100f
    private const val MAX_JUMP_MULT = 3f
    private const val MAX_PREDICT_STREAK = 6
    private const val IMPACT_ANGLE_DEG = 35f
    private const val IMPACT_SPEED_MIN = 15f
    private const val IMPACT_SPEED_DROP = 0.45f
    private const val IMPACT_VY_FLIP_MIN = 1f
    private const val YOLO_EVERY_N_FRAMES = 3

    suspend fun analyze(
        context: Context,
        chunkFiles: List<File>,
        frameWidth: Int = 1280,
        frameHeight: Int = 720
    ): ImpactResult = withContext(Dispatchers.Default) {
        val floorPts = ZonePreferences.loadZone(context, "floor", ZonePreferences.defaultFloor)
        val glassPts = ZonePreferences.loadZone(context, "glass", ZonePreferences.defaultGlass)

        fun normToAbs(pts: List<Pair<Float, Float>>) =
            pts.map { (nx, ny) -> nx * frameWidth to ny * frameHeight }

        val floorAbs = normToAbs(floorPts)
        val glassAbs = normToAbs(glassPts)
        val detector = BallDetector(context)

        val allFrames = mutableListOf<Bitmap>()
        for (chunk in chunkFiles.sortedBy { it.name }) {
            allFrames.addAll(extractFrames(chunk))
            Log.d(TAG, "Loaded ${allFrames.size} frames so far from ${chunk.name}")
        }
        Log.i(TAG, "Total frames to analyze: ${allFrames.size}")

        val trail = mutableListOf<Pair<Float, Float>>()
        var lastPos: Pair<Float, Float>? = null
        var prevBitmap: Bitmap? = null
        var predictStreak = 0
        var confirmCount = 0
        var confirmZone: Verdict? = null
        var impactResult: ImpactResult? = null

        for ((idx, frame) in allFrames.withIndex()) {
            var det: Detection? = null
            var detMode = "none"
            val maxJump = getMaxJump(trail, predictStreak)

            if (idx % YOLO_EVERY_N_FRAMES == 0) {
                detector.detect(frame)?.let { yolo ->
                    if (acceptDetection(yolo.cx to yolo.cy, lastPos, maxJump, predictStreak)) {
                        det = yolo
                        detMode = "YOLO"
                    }
                }
            }

            if (det == null && prevBitmap != null) {
                BlobDetector.detectNear(prevBitmap!!, frame, lastPos, searchRadius = 80)?.let { blob ->
                    if (acceptDetection(blob.cx to blob.cy, lastPos, maxJump, predictStreak)) {
                        det = blob
                        detMode = "BLOB"
                    }
                }
            }

            if (det == null && lastPos != null && predictStreak < MAX_PREDICT_STREAK) {
                predictNextPosition(trail)?.let { pred ->
                    det = Detection(pred.first, pred.second, 8f, 0f)
                    detMode = "PREDICT"
                    predictStreak++
                }
            }

            if (detMode == "YOLO" || detMode == "BLOB") predictStreak = 0

            det?.let { detection ->
                val pos = detection.cx to detection.cy
                trail.add(pos)
                if (trail.size > TRAIL_LEN) trail.removeAt(0)
                lastPos = pos

                if (trail.size >= 3) {
                    val vxCurr = trail.last().first - trail[trail.size - 2].first
                    val vyCurr = trail.last().second - trail[trail.size - 2].second
                    val vxPrev = trail[trail.size - 2].first - trail[trail.size - 3].first
                    val vyPrev = trail[trail.size - 2].second - trail[trail.size - 3].second

                    val speedCurr = hypot(vxCurr, vyCurr)
                    val speedPrev = hypot(vxPrev, vyPrev)
                    val angle = angleBetween(vxPrev, vyPrev, vxCurr, vyCurr)

                    val triggerAngle = angle >= IMPACT_ANGLE_DEG && speedCurr >= 5f
                    val triggerSpeed = speedPrev >= IMPACT_SPEED_MIN &&
                            speedCurr > 0f &&
                            speedCurr / speedPrev <= IMPACT_SPEED_DROP
                    val triggerVyFlip = kotlin.math.abs(vyPrev) >= IMPACT_VY_FLIP_MIN &&
                            kotlin.math.abs(vyCurr) >= IMPACT_VY_FLIP_MIN &&
                            (vyPrev > 0f) != (vyCurr > 0f)

                    val trigger = triggerAngle || triggerSpeed || triggerVyFlip
                    if (trigger && detMode != "PREDICT") {
                        val impactPos = trail[trail.size - 2]
                        val verdict = when {
                            pointInQuad(impactPos, floorAbs) -> Verdict.DENTRO
                            pointInQuad(impactPos, glassAbs) -> Verdict.FORA
                            else -> Verdict.INDEFINIDO
                        }

                        if (verdict == confirmZone) confirmCount++ else {
                            confirmZone = verdict
                            confirmCount = 1
                        }

                        if (confirmCount >= 1 && verdict != Verdict.INDEFINIDO) {
                            Log.i(TAG, "Impact detected at frame $idx - $verdict via $detMode")
                            impactResult = ImpactResult(
                                verdict = verdict,
                                impactFrame = frame,
                                impactFrameIndex = idx,
                                totalFrames = allFrames.size,
                                trajectory = trail.toList()
                            )
                            return@withContext impactResult!!
                        }
                    } else if (!trigger) {
                        confirmCount = 0
                        confirmZone = null
                    }
                }
            }

            prevBitmap = frame
        }

        detector.close()
        impactResult ?: ImpactResult(
            verdict = Verdict.INDEFINIDO,
            impactFrame = allFrames.lastOrNull(),
            impactFrameIndex = allFrames.size,
            totalFrames = allFrames.size,
            trajectory = trail.toList()
        )
    }

    private fun extractFrames(file: File, maxFrames: Int = 90): List<Bitmap> {
        val retriever = MediaMetadataRetriever()
        val frames = mutableListOf<Bitmap>()
        try {
            retriever.setDataSource(file.absolutePath)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: return frames
            val frameRate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)
                ?.toFloatOrNull() ?: 120f
            val expectedFrames = ((durationMs / 1000f) * frameRate).toInt().coerceAtLeast(1)
            val count = minOf(expectedFrames, maxFrames)
            val stepUs = (durationMs * 1000L / count).coerceAtLeast(1L)
            var time = 0L
            while (time <= durationMs * 1000L) {
                retriever.getFrameAtTime(time, MediaMetadataRetriever.OPTION_CLOSEST)?.let { frames.add(it) }
                time += stepUs
            }
        } catch (e: Exception) {
            Log.e(TAG, "Frame extraction error: ${e.message}")
        } finally {
            retriever.release()
        }
        return frames
    }

    private fun acceptDetection(
        pos: Pair<Float, Float>,
        lastPos: Pair<Float, Float>?,
        maxJump: Float,
        predictStreak: Int
    ): Boolean {
        if (lastPos == null) return true
        val jump = hypot(pos.first - lastPos.first, pos.second - lastPos.second)
        return jump <= maxJump || predictStreak >= MAX_PREDICT_STREAK
    }

    private fun getMaxJump(trail: List<Pair<Float, Float>>, predictStreak: Int): Float {
        if (trail.size < 2) return 150f
        val recent = trail.takeLast(3)
        var maxSpeed = 0f
        for (i in 1 until recent.size) {
            val speed = hypot(recent[i].first - recent[i - 1].first, recent[i].second - recent[i - 1].second)
            if (speed > maxSpeed) maxSpeed = speed
        }
        return maxOf(MAX_JUMP_MIN, maxSpeed * MAX_JUMP_MULT) * (1f + predictStreak * 0.8f)
    }

    private fun predictNextPosition(trail: List<Pair<Float, Float>>, lookback: Int = 4): Pair<Float, Float>? {
        if (trail.size < 2) return null
        val n = minOf(lookback, trail.size - 1)
        val last = trail.last()
        val prev = trail[trail.size - 1 - n]
        val vx = (last.first - prev.first) / n
        val vy = (last.second - prev.second) / n
        return last.first + vx to last.second + vy
    }

    private fun angleBetween(vx1: Float, vy1: Float, vx2: Float, vy2: Float): Float {
        val mag1 = hypot(vx1, vy1)
        val mag2 = hypot(vx2, vy2)
        if (mag1 < 1e-6f || mag2 < 1e-6f) return 0f
        val cos = ((vx1 * vx2 + vy1 * vy2) / (mag1 * mag2)).coerceIn(-1f, 1f)
        return Math.toDegrees(acos(cos).toDouble()).toFloat()
    }

    private fun hypot(dx: Float, dy: Float): Float = sqrt(dx * dx + dy * dy)

    private fun pointInQuad(pt: Pair<Float, Float>, quad: List<Pair<Float, Float>>): Boolean {
        if (quad.size < 3) return false
        val x = pt.first
        val y = pt.second
        var inside = false
        var j = quad.size - 1
        for (i in quad.indices) {
            val xi = quad[i].first
            val yi = quad[i].second
            val xj = quad[j].first
            val yj = quad[j].second
            val intersects = (yi > y) != (yj > y) &&
                    x < (xj - xi) * (y - yi) / (yj - yi) + xi
            if (intersects) inside = !inside
            j = i
        }
        return inside
    }
}
