package com.padel.impactdetector.ui.screens

import androidx.camera.view.PreviewView
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import com.padel.impactdetector.camera.CameraHelper
import com.padel.impactdetector.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun RecordingScreen(onVerdict: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var elapsed by remember { mutableStateOf(0) }
    var dotVisible by remember { mutableStateOf(true) }
    var pressing by remember { mutableStateOf(false) }

    val scope = rememberCoroutineScope()

    var chunkCount by remember { mutableStateOf(0) }

    LaunchedEffect(Unit) {
        val outputDir = File(context.filesDir, "padel_chunks")
        // CameraHelper.startRollingRecord(context, lifecycleOwner, previewView, outputDir)
    }

    LaunchedEffect(Unit) {
        while (true) { delay(1000); elapsed++ }
    }
    LaunchedEffect(Unit) {
        while (true) { delay(800); dotVisible = !dotVisible }
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(2000)
            val dir = File(context.filesDir, "padel_chunks/chunks")
            chunkCount = dir.listFiles { f -> f.extension == "mp4" }?.size ?: 0
        }
    }

    DisposableEffect(Unit) { onDispose { CameraHelper.stopAll() } }

    val btnScale by animateFloatAsState(
        targetValue = if (pressing) 0.92f else 1f,
        animationSpec = spring(dampingRatio = 0.5f),
        label = "btn"
    )

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {

        val owner = lifecycleOwner

        AndroidView(
            factory = { ctx ->
                android.view.TextureView(ctx).also { tv ->
                    tv.surfaceTextureListener = object : android.view.TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(st: android.graphics.SurfaceTexture, w: Int, h: Int) {
                            if (androidx.core.content.ContextCompat.checkSelfPermission(
                                    ctx, android.Manifest.permission.CAMERA
                                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                            ) {
                                CameraHelper.startRollingRecord(ctx, owner, st, File(ctx.filesDir, "padel_chunks"))
                            }
                        }
                        override fun onSurfaceTextureSizeChanged(st: android.graphics.SurfaceTexture, w: Int, h: Int) {}
                        override fun onSurfaceTextureDestroyed(st: android.graphics.SurfaceTexture) = true
                        override fun onSurfaceTextureUpdated(st: android.graphics.SurfaceTexture) {}
                    }
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        // Top gradient + controls
        Box(
            modifier = Modifier.fillMaxWidth().height(140.dp)
                .background(Brush.verticalGradient(listOf(Color(0xCC000000), Color.Transparent)))
                .align(Alignment.TopStart)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onBack) {
                    Text("‹ Back", color = HawkWhite, fontSize = 14.sp)
                }
                // REC badge
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color(0xAA000000),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(modifier = Modifier.size(8.dp).background(
                            if (dotVisible) HawkRed else HawkRed.copy(alpha = 0.3f),
                            CircleShape
                        ))
                        Text(
                            text = "REC  ${String.format("%02d:%02d", elapsed/60, elapsed%60)}",
                            fontSize = 13.sp, fontWeight = FontWeight.Bold, color = HawkWhite
                        )
                        if (chunkCount > 0) {
                            Text("· $chunkCount chunks", fontSize = 11.sp, color = HawkGreen)
                        }
                    }
                }
            }
        }

        // Bottom gradient + VERDICT button
        Column(
            modifier = Modifier.fillMaxWidth().align(Alignment.BottomCenter)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000))))
                .padding(bottom = 48.dp, top = 60.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text("Clicar quando existir disputa!", fontSize = 12.sp, color = HawkWhite.copy(alpha = 0.5f))

            Box(
                modifier = Modifier
                    .size(88.dp).scale(btnScale)
                    .background(HawkRed, CircleShape)
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onPress = {
                                pressing = true
                                tryAwaitRelease()
                                pressing = false
                                scope.launch {
                                    CameraHelper.freezeAndGetChunks()
                                    val outputFile = File(context.filesDir, "padel_replay.mp4")
                                    withContext(Dispatchers.IO) {
                                        CameraHelper.mergeChunksToFile(outputFile)
                                    }
                                    onVerdict()
                                }
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                Text("VEREDITO", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.5.sp, color = Color.White)
            }
        }
    }
}
