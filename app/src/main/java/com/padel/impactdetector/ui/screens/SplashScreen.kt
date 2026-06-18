package com.padel.impactdetector.ui.screens

import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.padel.impactdetector.R
import com.padel.impactdetector.ui.theme.*
import kotlinx.coroutines.delay

@Composable
fun SplashScreen(onDone: () -> Unit) {

    LaunchedEffect(Unit) { delay(2600); onDone() }

    val logoScale by animateFloatAsState(
        targetValue = 1f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 150f),
        label = "logo"
    )

    Box(
        modifier = Modifier.fillMaxSize().background(HawkBg),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(32.dp)) {

            // Logo card
            Box(
                modifier = Modifier
                    .size(180.dp)
                    .scale(logoScale)
                    .background(Color.Black, androidx.compose.foundation.shape.RoundedCornerShape(28.dp)),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(id = R.drawable.hawkeye),
                    contentDescription = "Hawk Eye Logo",
                    modifier = Modifier.size(160.dp)
                )
            }

            // Loading dots
            LoadingDots()
        }
    }
}

@Composable
private fun LoadingDots() {
    var phase by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) { delay(400); phase = (phase + 1) % 4 }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(3) { i ->
            Box(modifier = Modifier
                .size(8.dp)
                .background(if (phase > i) HawkYellow else HawkBorder, CircleShape)
            )
        }
    }
}
