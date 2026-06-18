package com.padel.impactdetector.ui.screens

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.foundation.Canvas
import androidx.compose.ui.platform.LocalContext
import com.padel.impactdetector.ml.AnalysisState
import com.padel.impactdetector.ml.ImpactAnalyzer
import com.padel.impactdetector.ml.ImpactResult
import com.padel.impactdetector.ml.Verdict
import com.padel.impactdetector.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

@Composable
fun AnalyzingScreen(onDone: () -> Unit) {
    val context = LocalContext.current
    var progress by remember { mutableStateOf(0f) }
    var stepIdx  by remember { mutableStateOf(0) }
    val steps = listOf(
        "Detecting ball position...",
        "Calculating trajectory...",
        "Determining impact zone...",
        "Finalizing verdict..."
    )

    LaunchedEffect(Unit) {
        var done = false
        val progressJob = launch {
            while (!done) {
                delay(250)
                progress = (progress + 2.5f).coerceAtMost(92f)
                stepIdx = (progress / 25f).toInt().coerceAtMost(steps.size - 1)
            }
        }

        progress = 8f
        stepIdx = 0
        val chunkDir = File(context.filesDir, "padel_chunks/chunks")
        val chunks = chunkDir.listFiles { f -> f.extension.equals("mp4", ignoreCase = true) }
            ?.sortedBy { it.name }
            ?: emptyList()
        progress = 20f
        stepIdx = 1

        AnalysisState.latestResult = runCatching {
            if (chunks.isNotEmpty()) {
                withTimeoutOrNull(30_000L) {
                    ImpactAnalyzer.analyze(context, chunks)
                } ?: ImpactResult(Verdict.INDEFINIDO, null, 0, 0, emptyList())
            } else {
                ImpactResult(Verdict.INDEFINIDO, null, 0, 0, emptyList())
            }
        }.getOrElse {
            android.util.Log.e("AnalyzingScreen", "Analysis failed", it)
            ImpactResult(Verdict.INDEFINIDO, null, 0, 0, emptyList())
        }
        done = true
        progressJob.cancel()
        progress = 100f
        stepIdx = steps.size - 1
        delay(250)
        onDone()
    }

    val rotation by rememberInfiniteTransition(label = "spin")
        .animateFloat(0f, 360f, infiniteRepeatable(tween(1200, easing = LinearEasing)), label = "rot")

    Box(modifier = Modifier.fillMaxSize().background(HawkBg), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(0.dp)) {

            // Custom spinner
            Canvas(modifier = Modifier.size(64.dp).rotate(rotation)) {
                val r = size.minDimension / 2f - 4f
                drawCircle(HawkBorder, r, style = Stroke(width = 4f))
                drawArc(
                    color = HawkYellow,
                    startAngle = 0f, sweepAngle = 80f,
                    useCenter = false,
                    style = Stroke(width = 4f, cap = StrokeCap.Round)
                )
            }

            Spacer(Modifier.height(28.dp))
            Text("Analyzing...", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = HawkWhite)
            Spacer(Modifier.height(6.dp))
            Text("Processing ball trajectory", fontSize = 13.sp, color = HawkMuted)
            Spacer(Modifier.height(28.dp))

            // Progress bar
            Box(modifier = Modifier.width(260.dp).height(6.dp).background(HawkBorder, androidx.compose.foundation.shape.RoundedCornerShape(3.dp))) {
                Box(modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(progress / 100f)
                    .background(
                        Brush.horizontalGradient(listOf(HawkYellow, HawkGreen)),
                        androidx.compose.foundation.shape.RoundedCornerShape(3.dp)
                    )
                )
            }

            Spacer(Modifier.height(12.dp))
            Text(steps[stepIdx], fontSize = 12.sp, color = HawkMuted)
        }
    }
}
