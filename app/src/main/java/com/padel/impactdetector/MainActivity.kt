package com.padel.impactdetector

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.padel.impactdetector.ui.screens.*
import com.padel.impactdetector.ui.theme.HawkEyeTheme

sealed class Screen(val route: String) {
    object Splash    : Screen("splash")
    object Setup     : Screen("setup")
    object Recording : Screen("recording")
    object Analyzing : Screen("analyzing")
    object Result    : Screen("result")
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            HawkEyeTheme { HawkEyeNavGraph() }
        }
    }
}

@Composable
fun HawkEyeNavGraph() {
    val nav = rememberNavController()
    NavHost(nav, startDestination = Screen.Splash.route) {
        composable(Screen.Splash.route)    { SplashScreen    { nav.navigate(Screen.Setup.route) { popUpTo(0) } } }
        composable(Screen.Setup.route)     { SetupScreen     { nav.navigate(Screen.Recording.route) } }
        composable(Screen.Recording.route) { RecordingScreen(
            onVerdict = { nav.navigate(Screen.Analyzing.route) },
            onBack    = { nav.popBackStack() }
        ) }
        composable(Screen.Analyzing.route) { AnalyzingScreen { nav.navigate(Screen.Result.route) { popUpTo(Screen.Recording.route) { inclusive = true } } } }
        composable(Screen.Result.route)    { ResultScreen(
            onNewAnalysis = { nav.navigate(Screen.Recording.route) { popUpTo(Screen.Result.route) { inclusive = true } } },
            onSetup       = { nav.navigate(Screen.Setup.route)     { popUpTo(0) } }
        ) }
    }
}
