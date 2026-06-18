package com.padel.impactdetector.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.padel.impactdetector.ui.theme.*

@Composable
fun HawkEyeLogoComposable(size: Dp = 160.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.then(Modifier.then(Modifier.requiredSize(size)))) {
        val w = this.size.width
        val h = this.size.height
        val cx = w / 2f; val cy = h * 0.45f

        // Eye outline
        drawOval(HawkGreen, topLeft = Offset(cx - w*0.32f, cy - h*0.20f),
            size = Size(w*0.64f, h*0.40f), style = Stroke(width = w*0.022f))

        // Iris
        drawCircle(HawkGreen.copy(alpha = 0.9f), w*0.112f, Offset(cx, cy))
        drawCircle(Color.Black, w*0.068f, Offset(cx, cy))
        drawCircle(HawkGreen, w*0.031f, Offset(cx, cy))
        drawCircle(Color.White.copy(alpha = 0.6f), w*0.016f, Offset(cx + w*0.038f, cy - h*0.032f))

        // Beak
        val beakPath = Path().apply {
            moveTo(cx + w*0.32f, cy - h*0.075f)
            lineTo(cx + w*0.46f, cy)
            lineTo(cx + w*0.32f, cy + h*0.038f)
            close()
        }
        drawPath(beakPath, HawkWhite.copy(alpha = 0.9f))

        // Wing sweep
        val wingPath = Path().apply {
            moveTo(cx - w*0.32f, cy)
            quadraticBezierTo(cx - w*0.46f, cy - h*0.14f, cx - w*0.38f, cy - h*0.23f)
            quadraticBezierTo(cx - w*0.20f, cy - h*0.15f, cx - w*0.18f, cy - h*0.075f)
            close()
        }
        drawPath(wingPath, HawkGreen.copy(alpha = 0.6f))

        // HAWK EYE text (drawn as lines/shapes — real text via drawIntoCanvas)
        drawIntoCanvas { canvas ->
            val paint = android.graphics.Paint().apply {
                color = android.graphics.Color.parseColor("#F0F4FF")
                textSize = w * 0.10f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                letterSpacing = 0.2f
                textAlign = android.graphics.Paint.Align.CENTER
                isAntiAlias = true
            }
            canvas.nativeCanvas.drawText("HAWK EYE", cx, h * 0.76f, paint)
            paint.apply {
                color = android.graphics.Color.parseColor("#AADC1D")
                textSize = w * 0.057f
                letterSpacing = 0.35f
            }
            canvas.nativeCanvas.drawText("— PADEL —", cx, h * 0.86f, paint)
        }
    }
}
