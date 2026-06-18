package com.padel.impactdetector.ui.screens

import android.widget.Toast
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.padel.impactdetector.ml.AnalysisState
import com.padel.impactdetector.ml.Verdict
import com.padel.impactdetector.ui.theme.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.content.ContentValues
import android.provider.MediaStore
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.*


// ── Hardcoded result for now ───────────────────────────────────
private data class HardcodedResult(
    val verdict: String = "IN",
    val confidence: Int = 87,
    val impactFrame: String = "Frame 247",
    val time: String = "3.42s",
    val ballPosition: String = "Inside service box"
)

@Composable
fun ResultScreen(onNewAnalysis: () -> Unit, onSetup: () -> Unit) {
    val analysis = AnalysisState.latestResult
    val result = remember(analysis) {
        val verdictText = when (analysis?.verdict) {
            Verdict.DENTRO -> "IN"
            Verdict.FORA -> "OUT"
            Verdict.INDEFINIDO, null -> "?"
        }
        HardcodedResult(
            verdict = verdictText,
            confidence = if (analysis?.verdict == Verdict.INDEFINIDO || analysis == null) {
                0
            } else {
                (55 + analysis.trajectory.size * 2).coerceIn(55, 96)
            },
            impactFrame = analysis?.let { "Frame ${it.impactFrameIndex}/${it.totalFrames}" } ?: "No analysis",
            time = analysis?.let { "%.2fs".format(Locale.US, it.impactFrameIndex / 120f) } ?: "-",
            ballPosition = when (analysis?.verdict) {
                Verdict.DENTRO -> "Court floor"
                Verdict.FORA -> "Glass / out zone"
                Verdict.INDEFINIDO, null -> "Impact not detected"
            }
        )
    }
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(100); visible = true }

    val context = LocalContext.current
    val scope   = rememberCoroutineScope()
    var saveState by remember { mutableStateOf<String?>(null) }

    val checkScale by animateFloatAsState(
        targetValue = if (visible) 1f else 0.3f,
        animationSpec = spring(dampingRatio = 0.5f, stiffness = 200f),
        label = "check"
    )

    Column(
        modifier = Modifier.fillMaxSize().background(HawkBg)
            .verticalScroll(rememberScrollState())
    ) {
        // Header
        Text(
            "Analysis Result",
            modifier = Modifier.statusBarsPadding().padding(horizontal = 20.dp, vertical = 20.dp),
            fontSize = 22.sp, fontWeight = FontWeight.Bold, color = HawkWhite
        )

        // Impact frame card
        Box(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(200.dp)
                .background(HawkCard, RoundedCornerShape(16.dp)),
            contentAlignment = Alignment.Center
        ) {
            // Blurred court placeholder
            Box(modifier = Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(Color(0xFF607080), Color(0xFF384890))),
                RoundedCornerShape(16.dp)
            ))
            // Impact Frame badge
            Box(modifier = Modifier.align(Alignment.TopStart).padding(12.dp)
                .background(Color(0xAA000000), RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text("Impact Frame", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = HawkWhite)
            }
            // Verdict overlay
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(modifier = Modifier.size(56.dp).scale(checkScale)
                    .background(HawkFloor, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text("✓", fontSize = 26.sp, fontWeight = FontWeight.Black, color = Color.Black)
                }
                Text(
                    result.verdict,
                    fontSize = 40.sp, fontWeight = FontWeight.Black,
                    color = HawkFloor,
                    modifier = Modifier.scale(if (visible) 1f else 0.7f)
                )
                Text("Confidence: ", fontSize = 13.sp, color = HawkWhite.copy(0.7f)).also {
                    // inline styled text
                }
                Row {
                    Text("Confidence: ", fontSize = 13.sp, color = HawkWhite.copy(0.7f))
                    Text("${result.confidence}%", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = HawkWhite)
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        // Stats
        Column(modifier = Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatCard("Impact Frame", result.impactFrame, Modifier.weight(1f))
                StatCard("Time", result.time, Modifier.weight(1f))
            }
            StatCard("Ball Position", result.ballPosition, Modifier.fillMaxWidth())

            // Save Replay
            OutlinedButton(
                onClick = {
                    if (saveState != "saving") {
                        saveState = "saving"
                        scope.launch {
                            val source = File(context.filesDir, "padel_replay.mp4")
                            if (!source.exists()) {
                                saveState = "error"
                                Toast.makeText(context, "Replay não encontrado", Toast.LENGTH_SHORT).show()
                                return@launch
                            }
                            withContext(Dispatchers.IO) {
                                val name = "HawkEye_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.mp4"
                                val values = ContentValues().apply {
                                    put(MediaStore.Video.Media.DISPLAY_NAME, name)
                                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                                    put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/HawkEyePadel")
                                }
                                val uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                                uri?.let { context.contentResolver.openOutputStream(it)?.use { out -> source.inputStream().copyTo(out) } }
                            }
                            saveState = "done"
                            Toast.makeText(context, "✅ Guardado em Movies/HawkEyePadel", Toast.LENGTH_LONG).show()
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(12.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, HawkBorder)
            ) {
                Text(
                    when (saveState) {
                        "saving" -> "A guardar…"
                        "done"   -> "✅ Guardado na Galeria"
                        else     -> "💾  Guardar Replay"
                    },
                    fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = HawkWhite
                )
            }

            // Bottom actions
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onNewAnalysis,
                    modifier = Modifier.weight(1f).height(48.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = HawkBlue)
                ) {
                    Text("📷 New Analysis", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onSetup,
                    modifier = Modifier.weight(1f).height(48.dp),
                    shape = RoundedCornerShape(12.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, HawkBorder)
                ) {
                    Text("↺ Setup", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = HawkWhite)
                }
            }
        }
        Spacer(Modifier.height(32.dp))
    }
}

@Composable
private fun StatCard(label: String, value: String, modifier: Modifier = Modifier) {
    Box(modifier = modifier.background(HawkCard, RoundedCornerShape(12.dp)).padding(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, fontSize = 11.sp, color = HawkMuted)
            Text(value,  fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = HawkWhite)
        }
    }
}
