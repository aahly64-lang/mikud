package com.avi.mikud.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.TextStyle

private val Indigo = Color(0xFF4F5BD5)
private val IndigoDark = Color(0xFFB8C0FF)
private val Teal = Color(0xFF13A89E)

private val LightColors = lightColorScheme(
    primary = Indigo, onPrimary = Color.White,
    primaryContainer = Color(0xFFE0E3FF), onPrimaryContainer = Color(0xFF0B1366),
    secondary = Teal, onSecondary = Color.White,
    secondaryContainer = Color(0xFFC8F2EC), onSecondaryContainer = Color(0xFF00201D),
    tertiary = Color(0xFFB4447A),
    background = Color(0xFFFAFAFE), surface = Color(0xFFFAFAFE),
    surfaceVariant = Color(0xFFE4E3F0), surfaceContainer = Color(0xFFF0EFF7),
    error = Color(0xFFBA1A1A),
)

private val DarkColors = darkColorScheme(
    primary = IndigoDark, onPrimary = Color(0xFF15207A),
    primaryContainer = Color(0xFF333FA8), onPrimaryContainer = Color(0xFFE0E3FF),
    secondary = Color(0xFF6FD8CC), onSecondary = Color(0xFF003732),
    secondaryContainer = Color(0xFF005049), onSecondaryContainer = Color(0xFFC8F2EC),
    tertiary = Color(0xFFFFAFD3),
    background = Color(0xFF111218), surface = Color(0xFF111218),
    surfaceVariant = Color(0xFF2D2E38), surfaceContainer = Color(0xFF1C1D25),
)

private val AppTypography = Typography().let { t ->
    t.copy(
        displaySmall = t.displaySmall.copy(fontWeight = FontWeight.SemiBold),
        headlineMedium = t.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
        headlineSmall = t.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium),
    )
}

private val AppShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
)

/** theme: 0 = system, 1 = light, 2 = dark */
@Composable
fun MikudTheme(theme: Int = 0, dynamic: Boolean = true, content: @Composable () -> Unit) {
    val dark = when (theme) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
    val ctx = LocalContext.current
    val colors = when {
        dynamic && Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> DarkColors
        else -> LightColors
    }
    MaterialTheme(colorScheme = colors, typography = AppTypography, shapes = AppShapes, content = content)
}

/** Colors offered for profiles. */
val ProfileColors: List<Long> = listOf(
    0xFF4F5BD5, 0xFF13A89E, 0xFFE0662F, 0xFFB4447A, 0xFF3B8DD9, 0xFF7B52C9, 0xFF2E9D4F, 0xFFC9A227, 0xFF5E6B7A, 0xFFD64545,
)
