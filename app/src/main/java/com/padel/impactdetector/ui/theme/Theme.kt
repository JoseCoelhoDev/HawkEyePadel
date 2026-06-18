package com.padel.impactdetector.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// ── Hawk Eye Padel — paleta ────────────────────────────────────
val HawkGreen   = Color(0xFFAADC1D)   // verde neon principal
val HawkBlue    = Color(0xFF2563EB)   // azul botão primário
val HawkRed     = Color(0xFFE63946)   // botão VERDICT
val HawkYellow  = Color(0xFFF5C542)   // spinner / acento
val HawkBg      = Color(0xFF0A0E1A)   // fundo escuro
val HawkSurface = Color(0xFF111827)   // superfícies
val HawkCard    = Color(0xFF1A2235)   // cards
val HawkBorder  = Color(0xFF1E2D42)   // bordas
val HawkMuted   = Color(0xFF6B7A99)   // texto secundário
val HawkWhite   = Color(0xFFF0F4FF)   // texto principal
val HawkGlass   = Color(0xFFF0A500)   // label Glass Wall
val HawkFloor   = Color(0xFF22C55E)   // label Court Floor

private val DarkColors = darkColorScheme(
    primary      = HawkBlue,
    secondary    = HawkGreen,
    tertiary     = HawkYellow,
    background   = HawkBg,
    surface      = HawkSurface,
    onPrimary    = Color.White,
    onSecondary  = Color.Black,
    onBackground = HawkWhite,
    onSurface    = HawkWhite,
    error        = HawkRed,
)

@Composable
fun HawkEyeTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = DarkColors, content = content)
}
