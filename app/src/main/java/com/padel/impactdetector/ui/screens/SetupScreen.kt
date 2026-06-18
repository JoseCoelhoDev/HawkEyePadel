package com.padel.impactdetector.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import com.padel.impactdetector.camera.CameraHelper
import com.padel.impactdetector.ui.theme.*
import com.padel.impactdetector.utils.ZonePreferences
import kotlinx.coroutines.launch

@Composable
fun SetupScreen(onStart: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var hasPerm by remember { mutableStateOf(false) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasPerm = it }
    LaunchedEffect(Unit) { permLauncher.launch(Manifest.permission.CAMERA) }

    var floorPts by remember { mutableStateOf(ZonePreferences.defaultFloor.toMutableList()) }
    var glassPts by remember { mutableStateOf(ZonePreferences.defaultGlass.toMutableList()) }
    LaunchedEffect(Unit) {
        floorPts = ZonePreferences.loadZone(context, "floor", ZonePreferences.defaultFloor).toMutableList()
        glassPts = ZonePreferences.loadZone(context, "glass", ZonePreferences.defaultGlass).toMutableList()
    }
    DisposableEffect(Unit) {
        onDispose { CameraHelper.stopPreview() }
    }

    Column(modifier = Modifier.fillMaxSize().background(HawkBg).navigationBarsPadding()) {

        // ── Header ──────────────────────────────────────────
        Row(
            modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Setup", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = HawkWhite)
            Box(
                modifier = Modifier.size(36.dp).background(HawkCard, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text("⚙", fontSize = 16.sp)
            }
        }

        // ── Camera preview ──────────────────────────────────
        BoxWithConstraints(modifier = Modifier.fillMaxWidth().weight(1f)) {
            val w = constraints.maxWidth.toFloat()
            val h = constraints.maxHeight.toFloat()

            if (hasPerm) {
                AndroidView(
                    factory = { ctx -> PreviewView(ctx).also { CameraHelper.startPreview(ctx, lifecycleOwner, it) } },
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(Modifier.fillMaxSize().background(HawkCard), contentAlignment = Alignment.Center) {
                    Text("Câmara necessária", color = HawkMuted)
                }
            }

            // Grid overlay
            Canvas(modifier = Modifier.fillMaxSize()) {
                val gridColor = Color(0xFF4B9EFF).copy(alpha = 0.3f)
                for (i in 1..3) {
                    drawLine(gridColor, Offset(w * i / 4, 0f), Offset(w * i / 4, h), strokeWidth = 1f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
                    drawLine(gridColor, Offset(0f, h * i / 4), Offset(w, h * i / 4), strokeWidth = 1f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
                }
                // Corner brackets
                val bl = 20f; val bt = 2.5f
                listOf(Offset(16f,16f), Offset(w-16f,16f), Offset(16f,h-16f), Offset(w-16f,h-16f))
                    .forEachIndexed { idx, o ->
                        val sx = if (idx % 2 == 0) 1f else -1f
                        val sy = if (idx < 2) 1f else -1f
                        drawLine(gridColor, o, Offset(o.x + sx*bl, o.y), strokeWidth = bt)
                        drawLine(gridColor, o, Offset(o.x, o.y + sy*bl), strokeWidth = bt)
                    }
            }

            // Draggable zone guides
            Canvas(modifier = Modifier.fillMaxSize().pointerInput(Unit) {
                detectDragGestures { change, drag ->
                    change.consume()
                    val nx = change.position.x / w; val ny = change.position.y / h
                    val all = floorPts.mapIndexed { i, p -> Triple("floor", i, p) } +
                              glassPts.mapIndexed { i, p -> Triple("glass", i, p) }
                    val nearest = all.minByOrNull { (_,_,p) -> (p.first-nx).let{it*it} + (p.second-ny).let{it*it} }
                    nearest?.let { (zone, idx, _) ->
                        val nx2 = (nx + drag.x/w).coerceIn(0f,1f)
                        val ny2 = (ny + drag.y/h).coerceIn(0f,1f)
                        if (zone == "floor") floorPts = floorPts.toMutableList().also { it[idx] = nx2 to ny2 }
                        else glassPts = glassPts.toMutableList().also { it[idx] = nx2 to ny2 }
                    }
                }
            }) {
                drawZoneGuide(floorPts, w, h, HawkFloor, "Court Floor")
                drawZoneGuide(glassPts, w, h, HawkGlass, "Glass Wall")
            }
        }

        // ── Instructions panel ──────────────────────────────
        Column(
            modifier = Modifier.fillMaxWidth().background(HawkSurface).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Posicionar Câmara", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = HawkWhite)
            listOf(
                "Posicione a câmara de forma a enquadrar o vidro e o chão",
                "Ajuste as áreas a verde e a laranja para que coincidam com o chão e o vidro do campo",
                "Prima \"Iniciar Captura\" para começar a gravação"
            ).forEach { hint ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("•", color = HawkBlue, fontSize = 14.sp)
                    Text(hint, fontSize = 13.sp, color = HawkMuted, lineHeight = 18.sp)
                }
            }
            Button(
                onClick = {
                    scope.launch {
                        ZonePreferences.saveZone(context, "floor", floorPts)
                        ZonePreferences.saveZone(context, "glass", glassPts)
                        onStart()
                    }
                },
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = HawkBlue)
            ) {
                Text("Iniciar Captura", fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

private fun DrawScope.drawZoneGuide(
    pts: List<Pair<Float,Float>>, w: Float, h: Float, color: Color, label: String
) {
    if (pts.size < 4) return
    val offsets = pts.map { (nx,ny) -> Offset(nx*w, ny*h) }
    val path = Path().apply {
        moveTo(offsets[0].x, offsets[0].y)
        offsets.drop(1).forEach { lineTo(it.x, it.y) }
        close()
    }
    drawPath(path, color.copy(alpha = 0.15f))
    drawPath(path, color, style = Stroke(width = 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 4f))))
    offsets.forEach { o ->
        drawCircle(color, 10f, o)
        drawCircle(Color.White, 4f, o)
    }
}
